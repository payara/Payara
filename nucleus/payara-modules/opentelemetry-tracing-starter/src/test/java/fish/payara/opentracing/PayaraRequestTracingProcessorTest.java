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

package fish.payara.opentracing;

import fish.payara.notification.requesttracing.EventType;
import fish.payara.notification.requesttracing.RequestTraceSpan;
import fish.payara.nucleus.requesttracing.RequestTracingService;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PayaraRequestTracingProcessorTest {

    private Tracer tracer(RequestTracingService rt) {
        return SdkTracerProvider.builder()
                .addSpanProcessor(new PayaraRequestTracingProcessor(rt))
                .build().get("test");
    }

    private Tracer tracer(RequestTracingService rt, Sampler sampler) {
        return SdkTracerProvider.builder()
                .setSampler(sampler)
                .addSpanProcessor(new PayaraRequestTracingProcessor(rt))
                .build().get("test");
    }

    /**
     * A provider unrelated to the bridge. It needs a span processor: since OpenTelemetry 1.68 a provider without one
     * returns invalid (non-recording) spans, which would not act as a parent at all.
     */
    private static SdkTracerProvider foreignProvider() {
        return SdkTracerProvider.builder().addSpanProcessor(new SpanProcessor() {
            @Override
            public void onStart(Context parentContext, ReadWriteSpan span) {
            }

            @Override
            public boolean isStartRequired() {
                return true;
            }

            @Override
            public void onEnd(ReadableSpan span) {
            }

            @Override
            public boolean isEndRequired() {
                return true;
            }
        }).build();
    }

    /**
     * A mock that also behaves like the thread-bound trace store: startTrace opens a trace on the calling thread,
     * discardTrace drops it, and tracing its first span ends it.
     */
    private RequestTracingService enabledService() {
        RequestTracingService rt = mock(RequestTracingService.class);
        ThreadLocal<RequestTraceSpan> open = new ThreadLocal<>();
        when(rt.isRequestTracingEnabled()).thenReturn(true);
        when(rt.startTrace(any(RequestTraceSpan.class))).thenAnswer(inv -> {
            open.set(inv.getArgument(0));
            return inv.getArgument(0);
        });
        doAnswer(inv -> {
            open.remove();
            return null;
        }).when(rt).discardTrace();
        doAnswer(inv -> {
            if (inv.getArgument(0) == open.get()) {
                open.remove();
            }
            return null;
        }).when(rt).traceSpan(any(RequestTraceSpan.class), anyLong());
        when(rt.isTraceInProgress()).thenAnswer(inv -> open.get() != null);
        when(rt.getStartingTraceID()).thenAnswer(inv -> open.get().getId());
        return rt;
    }

    @Test
    public void localRootSpanStartsAndEndsTrace() {
        RequestTracingService rt = enabledService();
        Span root = tracer(rt).spanBuilder("GET").startSpan();
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).startTrace(startCaptor.capture());
        RequestTraceSpan capturedRoot = startCaptor.getValue();
        root.end();
        ArgumentCaptor<RequestTraceSpan> endCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(endCaptor.capture(), anyLong());
        assertEquals("Same root span should be passed to traceSpan", capturedRoot, endCaptor.getValue());
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
    }

    @Test
    public void childSpanIsTracedNotStarted() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("GET").startSpan();
        try (Scope s = root.makeCurrent()) {
            Span child = t.spanBuilder("child").startSpan();
            child.end();
        }
        root.end();
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
        ArgumentCaptor<RequestTraceSpan> traceSpanCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(2)).traceSpan(traceSpanCaptor.capture(), anyLong());
        // Verify that one of the traced spans is the child
        boolean childFound = traceSpanCaptor.getAllValues().stream()
                .anyMatch(span -> "child".equals(span.getEventName()));
        assertEquals("Child span should be traced", true, childFound);
        // RequestTrace treats TRACE_START and PROPAGATED_TRACE as "replace the whole trace", so a child must be a plain event.
        RequestTraceSpan child = traceSpanCaptor.getAllValues().stream()
                .filter(span -> "child".equals(span.getEventName())).findFirst().get();
        assertEquals("Child must be a REQUEST_EVENT, otherwise it wipes the trace it belongs to",
                EventType.REQUEST_EVENT, child.getEventType());
    }

    @Test
    public void remoteParentSpanStartsPropagatedTrace() {
        RequestTracingService rt = enabledService();
        // Build a remote parent context
        SpanContext remoteCtx = SpanContext.createFromRemoteParent(
                "12345678901234567890123456789012",
                "1234567890123456",
                TraceFlags.getSampled(),
                TraceState.getDefault());
        Span root = tracer(rt).spanBuilder("remote-child")
                .setParent(Context.root().with(Span.wrap(remoteCtx)))
                .startSpan();
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).startTrace(startCaptor.capture());
        RequestTraceSpan capturedSpan = startCaptor.getValue();
        assertEquals("Remote parent span should be PROPAGATED_TRACE", EventType.PROPAGATED_TRACE, capturedSpan.getEventType());
        root.end();
        verify(rt).traceSpan(same(capturedSpan), anyLong());
    }

    @Test
    public void unsampledSpanCausesNoServiceCalls() {
        RequestTracingService rt = mock(RequestTracingService.class);
        Span root = tracer(rt, Sampler.alwaysOff()).spanBuilder("unsampled").startSpan();
        root.end();
        verify(rt, never()).startTrace(any(RequestTraceSpan.class));
        verify(rt, never()).traceSpan(any(RequestTraceSpan.class), anyLong());
        verify(rt, never()).discardTrace();
    }

    @Test
    public void nestedSpanWithoutScopeStartsANewTrace() {
        // Regression for the async root bug: a span without an open scope does not count as nested
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        // Start root on the test thread
        Span root1 = t.spanBuilder("root1").startSpan();
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));

        // Scope is opened and immediately closed (simulating dispatch finishing)
        try (Scope s = root1.makeCurrent()) {
            // Scope is now closed
        }

        // Start a second root WITHOUT opening a scope first
        // Even though root1 is in-progress, without the scope, this starts a new trace
        Span root2 = t.spanBuilder("root2").startSpan();

        // Verify startTrace was called twice (once for root1, once for root2)
        // because root2 has no open scope and does not count as nested
        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));

        // Verify discardTrace was called twice (before each root)
        verify(rt, times(2)).discardTrace();

        root2.end();
        root1.end();
    }

    @Test
    public void rootEndedOnAnotherThreadIsReportedOnThatThread() throws Exception {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);

        // Record threads of startTrace calls (the stub returns its argument, like the real service)
        java.util.List<Thread> startThreads = new java.util.ArrayList<>();
        when(rt.startTrace(any(RequestTraceSpan.class))).thenAnswer(inv -> {
            startThreads.add(Thread.currentThread());
            return inv.getArgument(0);
        });

        // Start root on test thread
        Span root = t.spanBuilder("async-root").startSpan();
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(1)).startTrace(startCaptor.capture());
        RequestTraceSpan rootSpan = startCaptor.getValue();
        assertEquals("First startTrace should be from test thread", Thread.currentThread(), startThreads.get(0));

        // End root on a different thread
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit((Runnable) root::end).get();
        } finally {
            executor.shutdown();
        }

        // Verify startTrace was called exactly twice
        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));
        assertEquals("Two startTrace calls recorded", 2, startThreads.size());
        assertNotEquals("startTrace calls from different threads", startThreads.get(0), startThreads.get(1));

        // The root is reported from a copy: the original may already be published by whoever ended that trace.
        ArgumentCaptor<RequestTraceSpan> reported = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(reported.capture(), anyLong());
        assertNotSame("cross-thread report must not mutate the started span", rootSpan, reported.getValue());
        assertEquals("async-root", reported.getValue().getEventName());
        assertEquals(rootSpan.getTraceId(), reported.getValue().getTraceId());
    }

    @Test
    public void rootDeclinedByRequestTracingIsNotSampledAgainAtItsEnd() {
        RequestTracingService rt = enabledService();
        // Request Tracing declines the trace (sample rate, or admin listener with applications-only)
        when(rt.startTrace(any(RequestTraceSpan.class))).thenReturn(null);
        Tracer t = tracer(rt);

        Span root = t.spanBuilder("declined-root").startSpan();
        try (Scope s = root.makeCurrent()) {
            // a SERVER child is still nested in the (declined) root, not a new root
            t.spanBuilder("child").setSpanKind(SpanKind.SERVER).startSpan().end();
        }
        root.end();

        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
        verify(rt, never()).traceSpan(argThat(span -> "declined-root".equals(span.getEventName())), anyLong());
    }

    @Test
    public void rootRenamedBeforeItEndsIsReportedUnderItsFinalName() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("GET").setSpanKind(SpanKind.SERVER).startSpan();
        root.updateName("GET /app/route");
        root.end();

        ArgumentCaptor<RequestTraceSpan> reported = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(reported.capture(), anyLong());
        assertEquals("GET /app/route", reported.getValue().getEventName());
    }

    @Test
    public void rootEndingOnItsStartThreadAfterItsTraceWasEndedIsStillReported() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("async-root").startSpan();
        // The legacy HTTP root (ContainerMapper) ends the thread's trace when the request goes async.
        rt.discardTrace();

        // The async completion later runs on the same pooled thread.
        root.end();

        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));
        ArgumentCaptor<RequestTraceSpan> reported = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(reported.capture(), anyLong());
        assertEquals("async-root", reported.getValue().getEventName());
    }

    @Test
    public void rootEndingInsideAnotherRequestsTraceDoesNotReplaceIt() throws Exception {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        // Root A starts on another thread and is still in flight.
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Span rootA;
        try {
            rootA = executor.submit(() -> t.spanBuilder("root-a").startSpan()).get();
        } finally {
            executor.shutdown();
        }
        // Request B is being served on this thread.
        Span rootB = t.spanBuilder("root-b").startSpan();
        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));

        // A's async completion runs here, inside B.
        rootA.end();

        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));
        verify(rt, times(2)).discardTrace();
        verify(rt, never()).traceSpan(any(RequestTraceSpan.class), anyLong());
        assertTrue("B's trace must still be open", rt.isTraceInProgress());

        rootB.end();
        ArgumentCaptor<RequestTraceSpan> reported = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(reported.capture(), anyLong());
        assertEquals("root-b", reported.getValue().getEventName());
    }


    @Test
    public void disabledServiceDoesNothing() {
        RequestTracingService rt = mock(RequestTracingService.class);
        when(rt.isRequestTracingEnabled()).thenReturn(false);
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("disabled-root").startSpan();
        Span child = t.spanBuilder("disabled-child").setParent(Context.root().with(root)).startSpan();
        child.end();
        root.end();
        verify(rt, never()).startTrace(any(RequestTraceSpan.class));
        verify(rt, never()).traceSpan(any(RequestTraceSpan.class), anyLong());
        verify(rt, never()).discardTrace();
    }

    @Test
    public void enabledAtEndOnlyStillReportsSpan() {
        RequestTracingService rt = mock(RequestTracingService.class);
        // Return false first, then true for subsequent calls
        when(rt.isRequestTracingEnabled()).thenReturn(false, true, true, true, true);
        when(rt.isTraceInProgress()).thenReturn(true);
        when(rt.startTrace(any(RequestTraceSpan.class))).thenAnswer(inv -> inv.getArgument(0));
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("toggle-root").startSpan();
        root.end();
        // Verify traceSpan is called with a plain event span (created when root == null); TRACE_START/PROPAGATED_TRACE would wipe the trace
        ArgumentCaptor<RequestTraceSpan> traceSpanCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(traceSpanCaptor.capture(), anyLong());
        RequestTraceSpan reportedSpan = traceSpanCaptor.getValue();
        assertEquals("Should create a REQUEST_EVENT span when root == null",
                EventType.REQUEST_EVENT, reportedSpan.getEventType());
        assertEquals("Span name should match the original span", "toggle-root", reportedSpan.getEventName());
    }

    @Test
    public void serverSpanWithStaleLocalParentStartsLegacyTrace() {
        RequestTracingService rt = enabledService();
        // Create a parent span with a different tracer (not tracked in rt's processor)
        SdkTracerProvider foreignProvider = foreignProvider();
        Tracer foreignTracer = foreignProvider.get("foreign");
        Span foreignParent = foreignTracer.spanBuilder("foreign-root").startSpan();
        assertTrue("foreign parent must be a valid span, otherwise the test is vacuous",
                foreignParent.getSpanContext().isValid());

        // Create a SERVER span with the foreign parent (stale local context)
        Tracer mainTracer = tracer(rt);
        Context parentCtx = Context.root().with(foreignParent);
        Span serverSpan = mainTracer.spanBuilder("GET").setSpanKind(SpanKind.SERVER)
                .setParent(parentCtx).startSpan();

        // Verify startTrace was called once with TRACE_START (not PROPAGATED_TRACE)
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).startTrace(startCaptor.capture());
        RequestTraceSpan capturedSpan = startCaptor.getValue();
        assertEquals("Stale local parent should start a TRACE_START", EventType.TRACE_START, capturedSpan.getEventType());

        // End the span and verify traceSpan is called with the same span
        serverSpan.end();
        ArgumentCaptor<RequestTraceSpan> endCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt).traceSpan(endCaptor.capture(), anyLong());
        assertEquals("traceSpan should be called with the captured span", capturedSpan, endCaptor.getValue());

        foreignParent.end();
        foreignProvider.close();
    }

    @Test
    public void nestedServerSpanInTrackedTraceIsAChildNotARoot() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);

        // Start a local root (tracked in rootInProgressSpans)
        Span root = t.spanBuilder("GET").setSpanKind(SpanKind.SERVER).startSpan();
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(1)).startTrace(startCaptor.capture());

        // Start a SERVER child span of the root inside the scope
        try (Scope s = root.makeCurrent()) {
            Span serverChild = t.spanBuilder("nested-server").setSpanKind(SpanKind.SERVER).startSpan();

            // Verify startTrace was called only once overall (not twice)
            verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
            // Verify discardTrace was called exactly once (for the root, not the child)
            verify(rt, times(1)).discardTrace();

            // End the child span
            serverChild.end();
        }
        root.end();
        ArgumentCaptor<RequestTraceSpan> traceSpanCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(2)).traceSpan(traceSpanCaptor.capture(), anyLong());
    }

    @Test
    public void internalSpanWithLocalParentIsNotARoot() {
        RequestTracingService rt = enabledService();
        // Create a parent span with a different tracer (not tracked in rt's processor)
        SdkTracerProvider foreignProvider = foreignProvider();
        Tracer foreignTracer = foreignProvider.get("foreign");
        Span foreignParent = foreignTracer.spanBuilder("foreign-root").startSpan();
        assertTrue("foreign parent must be a valid span, otherwise the test is vacuous",
                foreignParent.getSpanContext().isValid());

        // Create a NON-server span (e.g., INTERNAL) with the foreign parent
        Tracer mainTracer = tracer(rt);
        Context parentCtx = Context.root().with(foreignParent);
        Span internalSpan = mainTracer.spanBuilder("internal-op").setSpanKind(SpanKind.INTERNAL)
                .setParent(parentCtx).startSpan();

        // Verify startTrace was never called
        verify(rt, never()).startTrace(any(RequestTraceSpan.class));

        internalSpan.end();
        foreignParent.end();
        foreignProvider.close();
    }

    @Test
    public void nestedRemoteParentSpanOnSameThreadDoesNotWipeTheOuterTrace() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);

        // Start a local root R on this thread
        Span root = t.spanBuilder("GET").startSpan();
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(1)).startTrace(startCaptor.capture());
        RequestTraceSpan rootSpan = startCaptor.getValue();

        // Inside the root's scope, start a span whose parent is a sampled remote span context
        try (Scope s = root.makeCurrent()) {
            SpanContext remoteCtx = SpanContext.createFromRemoteParent(
                    "12345678901234567890123456789abc",
                    "1234567890abcdef",
                    TraceFlags.getSampled(),
                    TraceState.getDefault());
            Span nestedRemote = t.spanBuilder("remote-nested")
                    .setParent(Context.root().with(Span.wrap(remoteCtx)))
                    .startSpan();

            // Verify startTrace and discardTrace each called exactly once (not twice)
            verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
            verify(rt, times(1)).discardTrace();

            // End the nested span
            nestedRemote.end();
        }
        root.end();

        // Verify traceSpan called twice (once for root, once for nested)
        ArgumentCaptor<RequestTraceSpan> traceSpanCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(2)).traceSpan(traceSpanCaptor.capture(), anyLong());
    }

    @Test
    public void localRootNestedInTrackedRootOnSameThreadIsAChild() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);

        // Start a tracked root on this thread
        Span root = t.spanBuilder("outer-root").startSpan();
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));

        // Inside the root's scope, start a span with no parent (local root-like)
        try (Scope s = root.makeCurrent()) {
            Span nestedLocal = t.spanBuilder("nested-local").setNoParent().startSpan();

            // Verify startTrace and discardTrace each called exactly once (not twice)
            verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
            verify(rt, times(1)).discardTrace();

            // End the nested span
            nestedLocal.end();
        }
        root.end();

        // Verify traceSpan called twice
        verify(rt, times(2)).traceSpan(any(RequestTraceSpan.class), anyLong());
    }

    @Test
    public void afterTheRootEndsANewRootOnTheSameThreadStartsANewTrace() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);

        // Start first root
        Span root1 = t.spanBuilder("root1").startSpan();
        ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(1)).startTrace(startCaptor.capture());
        RequestTraceSpan root1Span = startCaptor.getValue();

        // End the first root
        root1.end();
        verify(rt, times(1)).traceSpan(same(root1Span), anyLong());

        // Start a second root on the same thread
        Span root2 = t.spanBuilder("root2").startSpan();

        // Verify startTrace and discardTrace each called twice
        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));
        verify(rt, times(2)).discardTrace();

        // End the second root
        root2.end();

        // Verify traceSpan called twice (once for each root)
        ArgumentCaptor<RequestTraceSpan> traceSpanCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(2)).traceSpan(traceSpanCaptor.capture(), anyLong());
    }

    @Test
    public void rootStillInFlightOnAnotherThreadDoesNotBlockNewRequestsOnTheStartThread() throws Exception {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);

        // Start root R on the test thread
        Span root = t.spanBuilder("root-main").startSpan();
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));

        // Open a scope and close it (simulating the dispatch finishing)
        try (Scope s = root.makeCurrent()) {
            // Scope is now closed, but root is still in-progress
        }

        // Start a second root on the same thread without opening a scope for the first root
        Span root2 = t.spanBuilder("root-main-2").startSpan();

        // Verify startTrace was called twice (once for root, once for root2)
        // because root2 has no open scope and does not count as nested
        verify(rt, times(2)).startTrace(any(RequestTraceSpan.class));

        // Verify discardTrace was called twice
        verify(rt, times(2)).discardTrace();

        root2.end();

        // Now end root on a different thread (async scenario)
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit((Runnable) root::end).get();
        } finally {
            executor.shutdown();
        }

        // root is reported from the other thread as a root-only trace
        verify(rt, times(3)).startTrace(any(RequestTraceSpan.class));
        ArgumentCaptor<RequestTraceSpan> reported = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, times(2)).traceSpan(reported.capture(), anyLong());
        assertEquals("root-main", reported.getAllValues().get(1).getEventName());
    }

    @Test
    public void spanNestedUnderAnUnrelatedStaleScopeStartsATrace() {
        RequestTracingService rt = enabledService();
        // Create a parent span from a different tracer (not tracked in rt's processor)
        SdkTracerProvider foreignProvider = foreignProvider();
        Tracer foreignTracer = foreignProvider.get("foreign");
        Span foreignParent = foreignTracer.spanBuilder("foreign-root").startSpan();
        assertTrue("foreign parent must be a valid span, otherwise the test is vacuous",
                foreignParent.getSpanContext().isValid());

        // Open the foreign parent's scope (stale local context on this thread)
        try (Scope foreignScope = foreignParent.makeCurrent()) {
            // Create a SERVER span with the foreign parent inside the stale scope
            Tracer mainTracer = tracer(rt);
            Span serverSpan = mainTracer.spanBuilder("GET").setSpanKind(SpanKind.SERVER).startSpan();

            // Verify startTrace was called once with TRACE_START (stale local parent, rule 3)
            ArgumentCaptor<RequestTraceSpan> startCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
            verify(rt).startTrace(startCaptor.capture());
            RequestTraceSpan capturedSpan = startCaptor.getValue();
            assertEquals("Stale local parent should start a TRACE_START", EventType.TRACE_START, capturedSpan.getEventType());

            serverSpan.end();

            // Verify traceSpan was called
            ArgumentCaptor<RequestTraceSpan> endCaptor = ArgumentCaptor.forClass(RequestTraceSpan.class);
            verify(rt).traceSpan(endCaptor.capture(), anyLong());
        }

        foreignParent.end();
        foreignProvider.close();
    }

    @Test
    public void spanEndingOutsideAnyTraceIsNotConvertedOrReported() {
        RequestTracingService rt = mock(RequestTracingService.class);
        when(rt.isRequestTracingEnabled()).thenReturn(false, true, true, true, true);
        when(rt.isTraceInProgress()).thenReturn(false);
        Tracer t = tracer(rt);
        t.spanBuilder("started-before-enabling").startSpan().end();

        verify(rt, never()).traceSpan(any(RequestTraceSpan.class), anyLong());
        verify(rt, never()).startTrace(any(RequestTraceSpan.class));
    }

    @Test
    public void spanEndedInsideAnotherTracesIsNotConvertedForADroppedRoot() throws Exception {
        // a root whose trace is not the one open on the ending thread is dropped; nothing is reported for it
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("root").startSpan();
        when(rt.isTraceInProgress()).thenReturn(true);
        when(rt.getStartingTraceID()).thenReturn(java.util.UUID.randomUUID());
        root.end();

        verify(rt, never()).traceSpan(any(RequestTraceSpan.class), anyLong());
    }

    @Test
    public void sameMillisecondSpanNeverGetsANegativeEndTime() {
        RequestTracingService rt = enabledService();
        when(rt.isTraceInProgress()).thenReturn(true);
        Tracer t = tracer(rt);
        Span child = t.spanBuilder("fast").startSpan();
        child.end();

        ArgumentCaptor<Long> millis = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<RequestTraceSpan> reported = ArgumentCaptor.forClass(RequestTraceSpan.class);
        verify(rt, atLeastOnce()).traceSpan(reported.capture(), millis.capture());
        RequestTraceSpan span = reported.getValue();
        long endNanos = millis.getValue() * 1_000_000L;
        long startNanos = span.getStartInstant().getEpochSecond() * 1_000_000_000L + span.getStartInstant().getNano();
        assertTrue("the end time Request Tracing receives is not before the start", endNanos >= startNanos);
    }

    @Test
    public void serverSpanWithTrackedLocalParentAndNoOpenScopeIsAChild() {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        Span root = t.spanBuilder("GET").setSpanKind(SpanKind.SERVER).startSpan();
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));

        // no scope is open on this thread: only the tracked-root rule can tell the child belongs to the trace
        Span child = t.spanBuilder("nested-server").setSpanKind(SpanKind.SERVER)
                .setParent(Context.root().with(root)).startSpan();

        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
        verify(rt, times(1)).discardTrace();
        child.end();
        root.end();
    }

    @Test
    public void spanStartedOnAnotherThreadInsideAPropagatedScopeOfATrackedRootIsAChild() throws Exception {
        RequestTracingService rt = enabledService();
        Tracer t = tracer(rt);
        Span rootOnThisThread = t.spanBuilder("root").startSpan();
        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));

        // a context propagated to a worker thread: the span there belongs to the trace of the open scope
        Thread worker = new Thread(() -> {
            try (Scope s = Context.root().with(rootOnThisThread).makeCurrent()) {
                t.spanBuilder("on-worker").setNoParent().startSpan().end();
            }
        });
        worker.start();
        worker.join(10_000);

        verify(rt, times(1)).startTrace(any(RequestTraceSpan.class));
        rootOnThisThread.end();
    }
}
