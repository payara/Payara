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

import com.ibm.jbatch.container.exception.BatchContainerServiceException;
import com.ibm.jbatch.container.jobinstance.RuntimeJobExecution;
import com.ibm.jbatch.container.context.impl.JobContextImpl;
import com.ibm.jbatch.container.util.BatchParallelWorkUnit;
import com.ibm.jbatch.container.util.BatchWorkUnit;
import com.ibm.jbatch.spi.BatchSPIManager;
import com.ibm.jbatch.spi.services.ParallelTaskResult;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import fish.payara.opentracing.InstrumentationAttributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import jakarta.batch.runtime.BatchStatus;
import jakarta.batch.runtime.JobInstance;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.glassfish.internal.api.Globals;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class OtelBatchThreadPoolServiceTest {

    private static volatile ExecutorService pool;

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private OpenTelemetryService otel;
    private TelemetryContext telemetry;
    private OtelBatchThreadPoolService service;
    private JobContextImpl jobContext;
    private RuntimeJobExecution execution;

    @BeforeClass
    public static void registerProvider() {
        BatchSPIManager.getInstance().registerExecutorServiceProvider(() -> pool);
    }

    @AfterClass
    public static void clearProvider() {
        BatchSPIManager.getInstance().registerExecutorServiceProvider(null);
    }

    @Before
    public void setUp() throws Exception {
        pool = Executors.newSingleThreadExecutor();
        exporter = InMemorySpanExporter.create();
        provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        Tracer tracer = provider.get("test");
        otel = mock(OpenTelemetryService.class);
        telemetry = mock(TelemetryContext.class);
        when(telemetry.tracer()).thenReturn(tracer);
        when(otel.getCurrentContext()).thenReturn(telemetry);
        service = new OtelBatchThreadPoolService();
        setOtel(otel);

        execution = mock(RuntimeJobExecution.class);
        jobContext = mock(JobContextImpl.class);
        JobInstance instance = mock(JobInstance.class);
        when(instance.getJobName()).thenReturn("nightly");
        when(execution.getJobInstance()).thenReturn(instance);
        when(execution.getExecutionId()).thenReturn(7L);
        when(execution.getJobContext()).thenReturn(jobContext);
        when(jobContext.getBatchStatus()).thenReturn(BatchStatus.COMPLETED);
    }

    @After
    public void tearDown() throws Exception {
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);
        provider.close();
    }

    @Test
    public void telemetrySwitchedOffBetweenSubmitAndRunDoesNotTraceTheJob() throws Exception {
        // the job may start long after it was submitted: the worker thread must re-check, not trust the submit-time answer
        when(otel.getCurrentContext()).thenReturn(telemetry, (TelemetryContext) null);
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(topLevel(ran), null);
        drain();
        assertEquals("the work still runs", 0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void absentTelemetryServiceRunsTheWorkWithoutASpanAndWithoutFailing() throws Exception {
        // OpenTelemetryService is optional: with none registered the job must simply run
        setOtel(null);
        var previousHabitat = Globals.getDefaultHabitat();
        Globals.setDefaultHabitat(null);
        try {
            CountDownLatch ran = new CountDownLatch(1);
            service.executeTask(topLevel(ran), null);
            drain();
            assertEquals(0, ran.getCount());
            assertTrue(exporter.getFinishedSpanItems().isEmpty());
        } finally {
            Globals.setDefaultHabitat(previousHabitat);
        }
    }

    @Test
    public void workUnitWithoutAJobInstanceStillRunsUntraced() throws Exception {
        // a telemetry problem must never keep a job from starting
        when(execution.getJobInstance()).thenReturn(null);
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(topLevel(ran), null);
        drain();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void workUnitWithoutAJobNameStillRunsUntraced() throws Exception {
        when(execution.getJobInstance().getJobName()).thenReturn(null);
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(topLevel(ran), null);
        drain();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void workUnitWithoutAJobContextIsTracedWithoutAStatus() throws Exception {
        // RuntimeJobExecution.getBatchStatus() would throw a NullPointerException here
        when(execution.getJobContext()).thenReturn(null);
        when(execution.getBatchStatus()).thenThrow(new NullPointerException("jobContext is null"));
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(topLevel(ran), null);
        drain();
        assertEquals(0, ran.getCount());
        SpanData d = exporter.getFinishedSpanItems().get(0);
        assertEquals("batch job nightly", d.getName());
        assertNull(d.getAttributes().get(InstrumentationAttributes.BATCH_STATUS));
        assertTrue("the lookup must not fail the job", d.getEvents().isEmpty());
        assertEquals(StatusCode.UNSET, d.getStatus().getStatusCode());
    }

    @Test
    public void workUnitWithoutAnExecutionStillRunsUntraced() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        BatchWorkUnit unit = stubbed(mock(BatchWorkUnit.class), ran);
        when(unit.getJobExecutionImpl()).thenReturn(null);
        service.executeTask(unit, null);
        drain();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    private void setOtel(OpenTelemetryService s) {
        service.otelService = s;
    }

    /** Waits for all submitted work to finish (single thread pool). */
    private void drain() throws Exception {
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    private BatchWorkUnit topLevel(CountDownLatch ran) {
        return stubbed(mock(BatchWorkUnit.class), ran);
    }

    // The real constructor initialises the batch services manager (JNDI), so use mocks whose run() really runs.
    private <T extends BatchWorkUnit> T stubbed(T unit, CountDownLatch ran) {
        doAnswer(i -> { ran.countDown(); return null; }).when(unit).run();
        when(unit.getJobExecutionImpl()).thenReturn(execution);
        return unit;
    }

    @Test
    public void executeTaskWrapsATopLevelBatchWorkUnitInASpan() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(topLevel(ran), null);
        drain();
        assertEquals(0, ran.getCount());
        assertEquals(1, exporter.getFinishedSpanItems().size());
        SpanData d = exporter.getFinishedSpanItems().get(0);
        assertEquals("batch job nightly", d.getName());
        assertEquals(Long.valueOf(7L), d.getAttributes().get(InstrumentationAttributes.BATCH_JOB_EXECUTION_ID));
    }

    @Test
    public void executeTaskWithAnOrdinaryRunnableIsNotTraced() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(ran::countDown, null);
        drain();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void executeTaskWithABatchParallelWorkUnitIsNotTraced() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(stubbed(mock(BatchParallelWorkUnit.class), ran), null);
        drain();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void executeParallelTaskIsNotTracedAndWaitForResultCompletes() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        service.executeParallelTask(topLevel(ran), null).waitForResult();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void disabledTelemetryRunsWorkWithoutASpan() throws Exception {
        when(otel.getCurrentContext()).thenReturn(null);
        CountDownLatch ran = new CountDownLatch(1);
        service.executeTask(topLevel(ran), null);
        drain();
        assertEquals(0, ran.getCount());
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void submitterContextIsCapturedOnTheCallerThread() throws Exception {
        Span ambient = provider.get("test").spanBuilder("ambient").startSpan();
        try (Scope ignored = ambient.makeCurrent()) {
            service.executeTask(topLevel(new CountDownLatch(1)), null);
        } finally {
            ambient.end();
        }
        drain();
        SpanData job = exporter.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("batch job nightly")).findFirst().get();
        assertEquals(1, job.getLinks().size());
        assertEquals(ambient.getSpanContext().getSpanId(), job.getLinks().get(0).getSpanContext().getSpanId());
        assertEquals(ambient.getSpanContext().getTraceId(), job.getLinks().get(0).getSpanContext().getTraceId());
    }

    @Test
    public void waitForResultDoesNotPropagateAFailedPartition() throws Exception {
        // matches the JBatch default: a failed partition/flow is recorded in its own work unit, not thrown from here
        ParallelTaskResult result = service.executeParallelTask(() -> { throw new RuntimeException("x"); }, null);
        result.waitForResult();
    }

    @Test
    public void waitForResultWrapsInterruptionWithTheDefaultMessage() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        ParallelTaskResult result = service.executeParallelTask(() -> {
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, null);
        Thread.currentThread().interrupt();
        try {
            result.waitForResult();
            fail("expected BatchContainerServiceException");
        } catch (BatchContainerServiceException e) {
            assertEquals("Parallel thread was interrupted while waiting for result.", e.getMessage());
            assertTrue(e.getCause() instanceof InterruptedException);
        } finally {
            Thread.interrupted();
            release.countDown();
        }
    }

    @Test
    public void waitForResultWrapsCancellationWithTheDefaultMessage() throws Exception {
        pool.shutdownNow();
        FutureTask<Object> cancelled = new FutureTask<>(() -> null);
        cancelled.cancel(true);
        ExecutorService executor = mock(ExecutorService.class);
        when(executor.submit(any(Runnable.class))).thenAnswer(i -> cancelled);
        pool = executor;
        try {
            service.executeParallelTask(() -> { }, null).waitForResult();
            fail("expected BatchContainerServiceException");
        } catch (BatchContainerServiceException e) {
            assertEquals("Parallel thread was canceled before completion.", e.getMessage());
            assertTrue(e.getCause() instanceof CancellationException);
        }
    }

    @Test
    public void shutdownInterruptsRunningWorkLikeShutdownNow() throws Exception {
        // shutdown() would let a running task finish, only shutdownNow() interrupts it
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        pool.execute(() -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                interrupted.countDown();
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));

        service.shutdown();

        assertTrue("shutdown() interrupts the running work", interrupted.await(5, TimeUnit.SECONDS));
    }

    @Test
    public void theExecutorIsLookedUpOnEveryCall() throws Exception {
        // matches the JBatch default: the provider is asked each time, not once
        ExecutorService original = pool;
        ExecutorService other = Executors.newSingleThreadExecutor(r -> new Thread(r, "other-pool"));
        try {
            AtomicReference<String> first = new AtomicReference<>();
            AtomicReference<String> second = new AtomicReference<>();
            CountDownLatch firstDone = new CountDownLatch(1);
            service.executeTask(() -> {
                first.set(Thread.currentThread().getName());
                firstDone.countDown();
            }, null);
            assertTrue(firstDone.await(5, TimeUnit.SECONDS));

            pool = other;
            CountDownLatch secondDone = new CountDownLatch(1);
            service.executeTask(() -> {
                second.set(Thread.currentThread().getName());
                secondDone.countDown();
            }, null);
            assertTrue(secondDone.await(5, TimeUnit.SECONDS));

            assertNotEquals(first.get(), second.get());
            assertEquals("other-pool", second.get());
        } finally {
            other.shutdownNow();
            original.shutdownNow();
        }
    }
}
