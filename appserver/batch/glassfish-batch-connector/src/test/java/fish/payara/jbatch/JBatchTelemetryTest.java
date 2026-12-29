/*
 *
 *  DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *  Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *  The contents of this file are subject to the terms of either the GNU
 *  General Public License Version 2 only ("GPL") or the Common Development
 *  and Distribution License("CDDL") (collectively, the "License").  You
 *  may not use this file except in compliance with the License.  You can
 *  obtain a copy of the License at
 *  https://github.com/payara/Payara/blob/main/LICENSE.txt
 *  See the License for the specific
 *  language governing permissions and limitations under the License.
 *
 *  When distributing the software, include this License Header Notice in each
 *  file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *  GPL Classpath Exception:
 *  The Payara Foundation designates this particular file as subject to the "Classpath"
 *  exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *  file that accompanied this code.
 *
 *  Modifications:
 *  If applicable, add the following below the License Header, with the fields
 *  enclosed by brackets [] replaced with your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed under only the CDDL or
 *  only the GPL Version 2, indicate your decision by adding "[Contributor]
 *  elects to include this software in this distribution under the [CDDL or GPL
 *  Version 2] license."  If you don't indicate a single choice of license, a
 *  recipient has the option to distribute your version of this file under
 *  either the CDDL, the GPL Version 2 or to extend the choice of license to
 *  its licensees as provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */

package fish.payara.jbatch;

import fish.payara.opentracing.InstrumentationAttributes;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.baggage.Baggage;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class JBatchTelemetryTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private Tracer tracer;

    private static class StubExecution implements JBatchTelemetry.Execution {
        volatile String status;
        final AtomicBoolean workRan = new AtomicBoolean();
        boolean nameReadAfterWork, executionIdReadAfterWork, statusReadAfterWork;

        @Override public String jobName() { nameReadAfterWork |= workRan.get(); return "nightly"; }
        @Override public long executionId() { executionIdReadAfterWork |= workRan.get(); return 7L; }
        @Override public String batchStatus() { statusReadAfterWork = workRan.get(); return status; }
    }

    @Before
    public void setUp() {
        exporter = InMemorySpanExporter.create();
        provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        tracer = provider.get("test");
    }

    @After
    public void tearDown() {
        provider.close();
    }

    private SpanData onlySpan() {
        assertEquals(1, exporter.getFinishedSpanItems().size());
        return exporter.getFinishedSpanItems().get(0);
    }

    private static <T> T attr(SpanData d, AttributeKey<T> k) {
        return d.getAttributes().get(k);
    }

    private SpanData runWithStatus(String status) {
        StubExecution e = new StubExecution();
        JBatchTelemetry.run(tracer, SpanContext.getInvalid(), e, () -> e.status = status);
        return onlySpan();
    }

    @Test
    public void spanHasNameKindAttributesAndNoParent() {
        SpanData d = runWithStatus("COMPLETED");
        assertEquals("batch job nightly", d.getName());
        assertEquals(SpanKind.INTERNAL, d.getKind());
        assertEquals("nightly", attr(d, InstrumentationAttributes.BATCH_JOB_NAME));
        assertEquals(Long.valueOf(7L), attr(d, InstrumentationAttributes.BATCH_JOB_EXECUTION_ID));
        assertEquals("completed", attr(d, InstrumentationAttributes.BATCH_STATUS));
        assertFalse(d.getParentSpanContext().isValid());
        assertEquals(StatusCode.UNSET, d.getStatus().getStatusCode());
    }

    @Test
    public void entryPointIgnoresAmbientSpan() {
        Span ambient = tracer.spanBuilder("ambient").startSpan();
        try (Scope ignored = ambient.makeCurrent()) {
            JBatchTelemetry.run(tracer, SpanContext.getInvalid(), new StubExecution(), () -> { });
        } finally {
            ambient.end();
        }
        SpanData job = exporter.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("batch job nightly")).findFirst().get();
        assertFalse(job.getParentSpanContext().isValid());
        assertNotEquals(ambient.getSpanContext().getTraceId(), job.getTraceId());
    }

    @Test
    public void nothingOfTheSubmitterIsCurrentWhileTheJobSpanStarts() {
        // the Request Tracing bridge decides from the ambient scope whether a span is a root: a submitter span left
        // current by the managed executor would make it drop the job's trace
        AtomicReference<Boolean> ambientValidAtStart = new AtomicReference<>();
        SdkTracerProvider probing = SdkTracerProvider.builder()
                .addSpanProcessor(new SpanProcessor() {
                    @Override public void onStart(Context parent, ReadWriteSpan span) {
                        if ("batch job nightly".equals(span.getName())) {
                            ambientValidAtStart.set(Span.current().getSpanContext().isValid());
                        }
                    }
                    @Override public boolean isStartRequired() { return true; }
                    @Override public void onEnd(ReadableSpan span) { }
                    @Override public boolean isEndRequired() { return false; }
                }).build();
        Span ambient = probing.get("test").spanBuilder("submitter").startSpan();
        try (Scope ignored = ambient.makeCurrent()) {
            JBatchTelemetry.run(probing.get("test"), ambient.getSpanContext(), new StubExecution(), () -> { });
        } finally {
            ambient.end();
            probing.close();
        }
        assertEquals("the job span starts with no ambient span", Boolean.FALSE, ambientValidAtStart.get());
    }

    @Test
    public void unsampledJobDoesNotReadTheStatus() {
        SdkTracerProvider off = SdkTracerProvider.builder().setSampler(Sampler.alwaysOff()).build();
        StubExecution e = new StubExecution() {
            @Override public String batchStatus() {
                throw new AssertionError("the status of an unsampled job is not needed");
            }
        };
        try {
            JBatchTelemetry.run(off.get("test"), SpanContext.getInvalid(), e, () -> { });
        } finally {
            off.close();
        }
    }

    @Test
    public void jobDoesNotInheritTheSubmittersBaggage() {
        AtomicReference<Boolean> baggageInJob = new AtomicReference<>();
        try (Scope ignored = Baggage.builder().put("tenant", "acme").build().storeInContext(Context.current()).makeCurrent()) {
            JBatchTelemetry.run(tracer, SpanContext.getInvalid(), new StubExecution(),
                    () -> baggageInJob.set(Baggage.current().getEntryValue("tenant") != null));
        }
        assertEquals("an entry point does not inherit the request's baggage", Boolean.FALSE, baggageInJob.get());
    }

    @Test
    public void validSubmitterBecomesALinkNotAParent() {
        Span submitter = tracer.spanBuilder("submitter").startSpan();
        JBatchTelemetry.run(tracer, submitter.getSpanContext(), new StubExecution(), () -> { });
        submitter.end();
        SpanData job = exporter.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("batch job nightly")).findFirst().get();
        assertEquals(1, job.getLinks().size());
        assertEquals(submitter.getSpanContext().getTraceId(), job.getLinks().get(0).getSpanContext().getTraceId());
        assertEquals(submitter.getSpanContext().getSpanId(), job.getLinks().get(0).getSpanContext().getSpanId());
        assertFalse(job.getParentSpanContext().isValid());
    }

    @Test
    public void invalidSubmitterAddsNoLink() {
        JBatchTelemetry.run(tracer, SpanContext.getInvalid(), new StubExecution(), () -> { });
        assertEquals(0, onlySpan().getLinks().size());
    }

    @Test
    public void jobSpanIsCurrentWhileTheWorkRuns() {
        AtomicReference<String> seen = new AtomicReference<>();
        JBatchTelemetry.run(tracer, SpanContext.getInvalid(), new StubExecution(),
                () -> seen.set(Span.current().getSpanContext().getSpanId()));
        assertEquals(onlySpan().getSpanId(), seen.get());
        assertFalse(Span.current().getSpanContext().isValid());
    }

    @Test
    public void failedStatusSetsErrorStatusWithDescription() {
        SpanData d = runWithStatus("FAILED");
        assertEquals(StatusCode.ERROR, d.getStatus().getStatusCode());
        assertEquals("batch job failed", d.getStatus().getDescription());
        assertEquals("failed", attr(d, InstrumentationAttributes.BATCH_STATUS));
        assertTrue(d.getEvents().isEmpty());
    }

    @Test
    public void completedStatusLeavesStatusUnset() {
        assertEquals(StatusCode.UNSET, runWithStatus("COMPLETED").getStatus().getStatusCode());
    }

    @Test
    public void stoppedStatusLeavesStatusUnset() {
        SpanData d = runWithStatus("STOPPED");
        assertEquals(StatusCode.UNSET, d.getStatus().getStatusCode());
        assertEquals("stopped", attr(d, InstrumentationAttributes.BATCH_STATUS));
    }

    @Test
    public void unknownStatusOmitsStatusAttribute() {
        SpanData d = runWithStatus(null);
        assertNull(attr(d, InstrumentationAttributes.BATCH_STATUS));
        assertEquals(StatusCode.UNSET, d.getStatus().getStatusCode());
    }

    @Test
    public void statusIsReadAfterTheWorkRan() {
        StubExecution e = new StubExecution();
        JBatchTelemetry.run(tracer, SpanContext.getInvalid(), e, () -> e.workRan.set(true));
        assertTrue(e.statusReadAfterWork);
    }

    @Test
    public void throwingWorkRecordsExceptionSetsErrorRethrowsSameInstance() {
        IllegalStateException boom = new IllegalStateException("boom");
        try {
            JBatchTelemetry.run(tracer, SpanContext.getInvalid(), new StubExecution(), () -> { throw boom; });
            fail("expected exception");
        } catch (IllegalStateException e) {
            assertSame(boom, e);
        }
        SpanData d = onlySpan();
        assertEquals(1, d.getEvents().size());
        assertEquals("exception", d.getEvents().get(0).getName());
        assertEquals(IllegalStateException.class.getName(),
                d.getEvents().get(0).getAttributes().get(AttributeKey.stringKey("exception.type")));
        assertEquals("boom", d.getEvents().get(0).getAttributes().get(AttributeKey.stringKey("exception.message")));
        assertEquals(StatusCode.ERROR, d.getStatus().getStatusCode());
        assertFalse(Span.current().getSpanContext().isValid());
    }

    @Test
    public void throwingWorkIsReportedAsErrorAndItsStatusIsNotReadSoItCannotMaskTheFailure() {
        StubExecution e = new StubExecution() {
            @Override public String batchStatus() {
                throw new IllegalStateException("status lookup must not run after a failed job");
            }
        };
        IllegalStateException boom = new IllegalStateException("boom");
        try {
            JBatchTelemetry.run(tracer, SpanContext.getInvalid(), e, () -> { throw boom; });
            fail("expected exception");
        } catch (IllegalStateException expected) {
            assertSame("the job's own exception, not one from the status lookup", boom, expected);
        }
        SpanData d = onlySpan();
        assertEquals(StatusCode.ERROR, d.getStatus().getStatusCode());
        assertNull(attr(d, InstrumentationAttributes.BATCH_STATUS));
    }

    @Test
    public void failingStatusLookupAfterNormalCompletionDoesNotTurnTheJobIntoAnError() {
        StubExecution e = new StubExecution() {
            @Override public String batchStatus() {
                throw new IllegalStateException("status lookup failed");
            }
        };
        AtomicBoolean ran = new AtomicBoolean();

        JBatchTelemetry.run(tracer, SpanContext.getInvalid(), e, () -> ran.set(true)); // must not throw

        assertTrue(ran.get());
        SpanData d = onlySpan();
        assertEquals(StatusCode.UNSET, d.getStatus().getStatusCode());
        assertTrue("the lookup failure is not recorded on the span", d.getEvents().isEmpty());
        assertNull(attr(d, InstrumentationAttributes.BATCH_STATUS));
    }

    @Test
    public void jobNameAndIdsAreReadBeforeTheWorkRuns() {
        StubExecution e = new StubExecution();
        JBatchTelemetry.run(tracer, SpanContext.getInvalid(), e, () -> e.workRan.set(true));
        assertTrue(e.workRan.get());
        assertFalse(e.nameReadAfterWork);
        assertFalse(e.executionIdReadAfterWork);
    }
}
