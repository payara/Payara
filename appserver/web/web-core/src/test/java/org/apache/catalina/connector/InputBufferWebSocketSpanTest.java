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
 *  its licensees are provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */

package org.apache.catalina.connector;

import fish.payara.nucleus.healthcheck.stuck.StuckThreadsStore;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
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
import jakarta.servlet.ReadListener;
import org.apache.catalina.ContainerEvent;
import org.apache.catalina.Loader;
import org.glassfish.tyrus.servlet.TyrusHttpUpgradeHandler;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The span of one WebSocket {@code onDataAvailable} callback. {@code InputBuffer} is driven through
 * {@code setReadListener}: with data available the callback runs synchronously on the calling thread.
 */
public class InputBufferWebSocketSpanTest {
    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private Tracer tracer;
    private final List<String> events = new ArrayList<>();

    private OpenTelemetryService otel;
    private StuckThreadsStore stuckThreads;
    private org.apache.catalina.Context context;
    private TyrusHttpUpgradeHandler listener;
    private InputBuffer buffer;

    @Before
    public void setUp() {
        exporter = InMemorySpanExporter.create();
        provider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .addSpanProcessor(new SpanProcessor() {
                    @Override public void onStart(Context parent, ReadWriteSpan span) { events.add("span-start"); }
                    @Override public boolean isStartRequired() { return true; }
                    @Override public void onEnd(ReadableSpan span) { events.add("span-end"); }
                    @Override public boolean isEndRequired() { return true; }
                }).build();
        tracer = provider.get("test");

        TelemetryContext telemetry = mock(TelemetryContext.class);
        when(telemetry.tracer()).thenReturn(tracer);
        otel = mock(OpenTelemetryService.class);
        when(otel.getCurrentContext()).thenReturn(telemetry);
        stuckThreads = mock(StuckThreadsStore.class);

        context = mock(org.apache.catalina.Context.class);
        Loader loader = mock(Loader.class);
        when(loader.getClassLoader()).thenReturn(getClass().getClassLoader());
        when(context.getLoader()).thenReturn(loader);
        doAnswer(i -> {
            String type = i.getArgument(0);
            if (ContainerEvent.BEFORE_READ_LISTENER_ON_DATA_AVAILABLE.equals(type)) {
                events.add("before-event");
            } else if (ContainerEvent.AFTER_READ_LISTENER_ON_DATA_AVAILABLE.equals(type)) {
                events.add("after-event");
            }
            return null;
        }).when(context).fireContainerEvent(any(String.class), any());

        listener = mock(TyrusHttpUpgradeHandler.class);
    }

    @After
    public void tearDown() {
        provider.close();
    }

    /** Delivers one onDataAvailable callback to the listener. */
    private void deliver(ReadListener readListener) {
        buffer = new InputBuffer(8192);
        buffer.otel = otel;
        buffer.stuckThreadsStore = stuckThreads;

        org.glassfish.grizzly.http.io.InputBuffer grizzlyInput = mock(org.glassfish.grizzly.http.io.InputBuffer.class);
        when(grizzlyInput.available()).thenReturn(1);
        org.glassfish.grizzly.http.server.Request grizzlyRequest = mock(org.glassfish.grizzly.http.server.Request.class);
        when(grizzlyRequest.getInputBuffer()).thenReturn(grizzlyInput);
        org.apache.catalina.connector.Request request = mock(org.apache.catalina.connector.Request.class);
        when(request.isUpgrade()).thenReturn(true);
        when(request.getContext()).thenReturn(context);

        buffer.setRequest(grizzlyRequest);
        buffer.setRequest(request);
        buffer.setReadListener(readListener);
    }

    private SpanData onlySpan() {
        assertEquals(1, exporter.getFinishedSpanItems().size());
        return exporter.getFinishedSpanItems().get(0);
    }

    @Test
    public void aCallbackIsOneInternalSpanWithoutParentAndCurrentWhileItRuns() throws Exception {
        AtomicReference<String> currentSpanId = new AtomicReference<>();
        doAnswer(i -> {
            currentSpanId.set(Span.current().getSpanContext().getSpanId());
            return null;
        }).when(listener).onDataAvailable();

        deliver(listener);

        SpanData span = onlySpan();
        assertEquals("WebSocket receive", span.getName());
        assertEquals(SpanKind.INTERNAL, span.getKind());
        assertFalse("an entry point: no parent", span.getParentSpanContext().isValid());
        assertTrue("no attributes: nothing adds any here", span.getAttributes().isEmpty());
        assertEquals("the span is current in the callback", span.getSpanId(), currentSpanId.get());
        assertEquals(StatusCode.UNSET, span.getStatus().getStatusCode());
        assertFalse("the scope is closed afterwards", Span.current().getSpanContext().isValid());
    }

    @Test
    public void anAmbientSpanOnThePooledThreadIsNotTheParent() throws Exception {
        Span stale = tracer.spanBuilder("stale").startSpan();
        try (Scope ignored = stale.makeCurrent()) {
            deliver(listener);
        } finally {
            stale.end();
        }

        SpanData span = exporter.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("WebSocket receive")).findFirst().orElseThrow();
        assertFalse(span.getParentSpanContext().isValid());
        assertNotEquals(stale.getSpanContext().getTraceId(), span.getTraceId());
    }

    @Test
    public void spanStartsAfterTheBeforeEventAndEndsBeforeTheAfterEvent() throws Exception {
        doAnswer(i -> {
            events.add("callback");
            return null;
        }).when(listener).onDataAvailable();

        deliver(listener);

        assertEquals(List.of("before-event", "span-start", "callback", "span-end", "after-event"), events);
    }

    @Test
    public void aFailureIsRecordedOnTheSpanAndOnErrorRunsAfterTheScopeClosed() throws Exception {
        IllegalStateException boom = new IllegalStateException("boom");
        doThrow(boom).when(listener).onDataAvailable();
        AtomicReference<Boolean> currentSpanInOnError = new AtomicReference<>();
        AtomicReference<Throwable> received = new AtomicReference<>();
        AtomicReference<Integer> finishedWhenOnErrorRuns = new AtomicReference<>();
        doAnswer(i -> {
            received.set(i.getArgument(0));
            currentSpanInOnError.set(Span.current().getSpanContext().isValid());
            finishedWhenOnErrorRuns.set(exporter.getFinishedSpanItems().size());
            return null;
        }).when(listener).onError(any());

        deliver(listener);

        assertSame("the existing error path still gets the exception", boom, received.get());
        assertEquals("onError runs after the scope closed", Boolean.FALSE, currentSpanInOnError.get());
        assertEquals("the span has ended by then, onError is not part of it", Integer.valueOf(1), finishedWhenOnErrorRuns.get());
        SpanData span = onlySpan();
        assertEquals(StatusCode.ERROR, span.getStatus().getStatusCode());
        assertEquals(1, span.getEvents().size());
        assertEquals("exception", span.getEvents().get(0).getName());
        assertEquals(IllegalStateException.class.getName(),
                span.getEvents().get(0).getAttributes().get(AttributeKey.stringKey("exception.type")));
        assertEquals("boom", span.getEvents().get(0).getAttributes().get(AttributeKey.stringKey("exception.message")));
    }

    @Test
    public void noSpanWhenOpenTelemetryIsOffForTheApplication() throws Exception {
        when(otel.getCurrentContext()).thenReturn(null);

        deliver(listener);

        verify(listener).onDataAvailable();
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void noSpanWhenThereIsNoOpenTelemetryService() throws Exception {
        otel = null;

        deliver(listener);

        verify(listener).onDataAvailable();
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void aListenerThatIsNotTyrusGetsNoSpanAndNoStuckThreadRegistration() throws Exception {
        ReadListener plain = mock(ReadListener.class);

        deliver(plain);

        verify(plain).onDataAvailable();
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
        verify(stuckThreads, never()).registerThread(any(Long.class));
    }

    @Test
    public void theStuckThreadIsRegisteredAndDeregisteredAroundACallback() throws Exception {
        deliver(listener);

        long id = Thread.currentThread().getId();
        verify(stuckThreads).registerThread(id);
        verify(stuckThreads).deregisterThread(id);
    }

    @Test
    public void aMissingStuckThreadStoreIsTolerated() throws Exception {
        stuckThreads = null;

        deliver(listener);

        verify(listener).onDataAvailable();
        assertNotNull(onlySpan());
    }

    @Test
    public void aFailureWhenTheSpanEndsGoesThroughOnErrorAndTheCleanupStillRuns() throws Exception {
        IllegalStateException failure = new IllegalStateException("end failed");
        SdkTracerProvider failing = SdkTracerProvider.builder().addSpanProcessor(new SpanProcessor() {
            @Override public void onStart(Context parent, ReadWriteSpan span) { }
            @Override public boolean isStartRequired() { return false; }
            @Override public void onEnd(ReadableSpan span) { throw failure; }
            @Override public boolean isEndRequired() { return true; }
        }).build();
        try {
            TelemetryContext telemetry = mock(TelemetryContext.class);
            when(telemetry.tracer()).thenReturn(failing.get("test"));
            when(otel.getCurrentContext()).thenReturn(telemetry);

            deliver(listener);

            verify(listener).onDataAvailable();
            verify(listener).onError(failure);
            verify(stuckThreads).deregisterThread(Thread.currentThread().getId());
            assertTrue("the after event still fires", events.contains("after-event"));
        } finally {
            failing.close();
        }
    }

    @Test
    public void aFailingBeforeEventIsNotAStuckThreadAndStillEndsThroughOnError() throws Exception {
        IllegalStateException failure = new IllegalStateException("before failed");
        doAnswer(i -> {
            if (ContainerEvent.BEFORE_READ_LISTENER_ON_DATA_AVAILABLE.equals(i.getArgument(0))) {
                throw failure;
            }
            events.add("after-event");
            return null;
        }).when(context).fireContainerEvent(any(String.class), any());

        deliver(listener);

        verify(listener, never()).onDataAvailable();
        verify(listener).onError(failure);
        verify(stuckThreads, never()).registerThread(any(Long.class));
        verify(stuckThreads, never()).deregisterThread(any(Long.class));
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void aTelemetryFailureEndsTheConnectionThroughOnErrorAndStillCleansUp() throws Exception {
        // not swallowed: it takes the same path as any other failure of the callback
        IllegalStateException failure = new IllegalStateException("telemetry broke");
        when(otel.getCurrentContext()).thenThrow(failure);

        deliver(listener);

        verify(listener, never()).onDataAvailable();
        verify(listener).onError(failure);
        long id = Thread.currentThread().getId();
        verify(stuckThreads).deregisterThread(id);
        assertTrue("the after event still fires", events.contains("after-event"));
    }
}
