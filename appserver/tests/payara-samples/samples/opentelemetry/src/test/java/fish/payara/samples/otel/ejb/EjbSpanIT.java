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
 *  enclosed by brackets [] replaced by your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed by only the CDDL or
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
package fish.payara.samples.otel.ejb;

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.trace.data.SpanData;
import jakarta.inject.Inject;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * One INTERNAL span per container-managed transaction or timer callback, and nothing for calls
 * that start no transaction.
 */
@RunWith(Arquillian.class)
public class EjbSpanIT extends AbstractSpanNameTest {

    public static class EjbConfig extends Conf {
        public EjbConfig() {
            super(Map.of());
        }
    }

    @Inject
    TxBean tx;

    @Inject
    RemoveBean removeBean;

    @Inject
    Tracer tracer;

    @Inject
    TimerNoTxBean timerNoTx;

    @Inject
    TimerTxBean timerTx;

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), EjbConfig.class)
                .addClasses(TxBean.class, TimerNoTxBean.class, TimerTxBean.class, SampleInterceptor.class, RemoveBean.class);
    }

    @Before
    public void setup() {
        exporter.reset();
    }

    private static List<SpanData> named(List<SpanData> spans, String name) {
        return spans.stream().filter(s -> s.getName().equals(name)).toList();
    }

    private static SpanData only(List<SpanData> spans, String name) {
        List<SpanData> found = named(spans, name);
        assertThat(found).describedAs("spans named " + name + " in " + spans).hasSize(1);
        return found.get(0);
    }

    @Test
    public void requiredGetsSpan() {
        tx.required();
        List<SpanData> spans = exporter.getSpans();
        assertThat(spans).hasSize(1);
        SpanData span = only(spans, "TxBean.required");
        assertThat(span.getKind()).isEqualTo(SpanKind.INTERNAL);
        assertThat(span.getAttributes().get(AttributeKey.stringKey("code.function.name")))
                .isEqualTo(TxBean.class.getName() + ".required");
        assertThat(span.getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
    }

    @Test
    public void requiresNewGetsSpan() {
        tx.requiresNew();
        assertThat(only(exporter.getSpans(), "TxBean.requiresNew").getKind()).isEqualTo(SpanKind.INTERNAL);
    }

    @Test
    public void notSupportedGetsNoSpan() {
        tx.notSupported();
        assertThat(exporter.getSpans()).isEmpty();
    }

    @Test
    public void joiningCallerTransactionGetsNoSpan() {
        tx.outerJoin();
        List<SpanData> spans = exporter.getSpans();
        assertThat(spans).hasSize(1);
        only(spans, "TxBean.outerJoin");
        assertThat(named(spans, "TxBean.required")).isEmpty();
    }

    @Test
    public void nestedNewTransactionIsChildSpan() {
        tx.outerNew();
        List<SpanData> spans = exporter.getSpans();
        assertThat(spans).hasSize(2);
        SpanData outer = only(spans, "TxBean.outerNew");
        SpanData inner = only(spans, "TxBean.requiresNew");
        assertThat(inner.getParentSpanContext().getSpanId()).isEqualTo(outer.getSpanContext().getSpanId());
    }

    @Test
    public void failingCallRecordsExceptionAndError() {
        assertThatThrownBy(() -> tx.fail()).isInstanceOf(RuntimeException.class);
        SpanData span = only(exporter.getSpans(), "TxBean.fail");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        // the exception the bean threw, not the EJBException the container wraps around it
        assertThat(span.getEvents()).anySatisfy(e -> {
            assertThat(e.getName()).isEqualTo("exception");
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.type")))
                    .isEqualTo(IllegalStateException.class.getName());
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.message"))).isEqualTo("boom");
        });
    }

    /**
     * The span ends after the call returns its result, so wait for it instead of asserting right away.
     * Reading the exporter empties it, so what each read returns is collected.
     */
    private List<SpanData> awaitSpans(String name) throws InterruptedException {
        List<SpanData> all = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            all.addAll(exporter.getSpans());
            if (!named(all, name).isEmpty()) {
                break;
            }
            Thread.sleep(100);
        }
        return all;
    }

    @Test
    public void asynchronousCallGetsOneSpanOnTheAsyncThread() throws Exception {
        String asyncThread = tx.async().get(30, TimeUnit.SECONDS);
        assertThat(asyncThread).isNotEqualTo(Thread.currentThread().getName());
        List<SpanData> spans = awaitSpans("TxBean.async");
        assertThat(spans).hasSize(1);
        SpanData span = only(spans, "TxBean.async");
        assertThat(span.getKind()).isEqualTo(SpanKind.INTERNAL);
        assertThat(span.getAttributes().get(AttributeKey.stringKey("code.function.name")))
                .isEqualTo(TxBean.class.getName() + ".async");
        assertThat(span.getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
    }

    @Test
    public void failingAsynchronousCallRecordsExceptionAndError() throws Exception {
        assertThatThrownBy(() -> tx.asyncFail().get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        List<SpanData> spans = awaitSpans("TxBean.asyncFail");
        assertThat(spans).hasSize(1);
        SpanData span = only(spans, "TxBean.asyncFail");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(span.getEvents()).anySatisfy(e -> {
            assertThat(e.getName()).isEqualTo("exception");
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.type")))
                    .isEqualTo(IllegalStateException.class.getName());
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.message"))).isEqualTo("async boom");
        });
    }

    @Test
    public void asynchronousCallIsAChildOfTheCallersSpan() throws Exception {
        Span caller = tracer.spanBuilder("caller").startSpan();
        try (Scope ignored = caller.makeCurrent()) {
            tx.async().get(30, TimeUnit.SECONDS);
        } finally {
            caller.end();
        }
        SpanData async = only(awaitSpans("TxBean.async"), "TxBean.async");
        assertThat(async.getTraceId()).isEqualTo(caller.getSpanContext().getTraceId());
        assertThat(async.getParentSpanContext().getSpanId()).isEqualTo(caller.getSpanContext().getSpanId());
    }

    @Test
    public void interceptedCallGetsExactlyOneSpan() {
        tx.intercepted();
        List<SpanData> spans = exporter.getSpans();
        assertThat(spans).hasSize(1);
        only(spans, "TxBean.intercepted");
    }

    @Test
    public void removeMethodWhosePreDestroyStartsATransactionGetsOneSpan() {
        removeBean.done();
        List<SpanData> spans = exporter.getSpans();
        assertThat(spans).describedAs("the @PreDestroy transaction is not a call of its own").hasSize(1);
        only(spans, "RemoveBean.done");
    }

    @Test
    public void failedCommitIsInsideTheSpan() {
        TxBean.afterCompletionSpanId = null;
        assertThatThrownBy(() -> tx.commitFails()).isInstanceOf(RuntimeException.class);
        SpanData span = only(exporter.getSpans(), "TxBean.commitFails");
        // the commit (afterCompletion) ran while this very span was current and not yet ended
        assertThat(TxBean.afterCompletionSpanId).isEqualTo(span.getSpanContext().getSpanId());
        assertThat(TxBean.afterCompletionRecording).isTrue();
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
    }

    @Test
    public void timerCallbackWithoutTransactionGetsOneRootSpan() throws Exception {
        timerNoTx.schedule();
        assertThat(timerNoTx.awaitFired()).isTrue();
        List<SpanData> spans = exporter.getSpans();
        SpanData span = only(spans, "TimerNoTxBean.timeout");
        assertThat(spans).hasSize(1);
        assertThat(span.getParentSpanContext().isValid()).isFalse();
        assertThat(span.getKind()).isEqualTo(SpanKind.INTERNAL);
        assertThat(span.getAttributes().get(AttributeKey.booleanKey("payara.ejb.timer.automatic"))).isFalse();
        assertThat(span.getAttributes().get(AttributeKey.stringKey("payara.ejb.timer.schedule"))).isNull();
        assertThat(named(spans, "executeEjbTimerTask")).isEmpty();
        assertThat(span.getAttributes().asMap().keySet())
                .allSatisfy(k -> assertThat(k.getKey().toLowerCase()).doesNotContain("timerid", "timer.id"));
    }

    @Test
    public void timerCallbackWithContainerTransactionGetsExactlyOneSpan() throws Exception {
        timerTx.schedule();
        assertThat(timerTx.awaitFired()).isTrue();
        List<SpanData> spans = exporter.getSpans();
        assertThat(spans).hasSize(1);
        assertThat(only(spans, "TimerTxBean.timeout").getParentSpanContext().isValid()).isFalse();
    }
}
