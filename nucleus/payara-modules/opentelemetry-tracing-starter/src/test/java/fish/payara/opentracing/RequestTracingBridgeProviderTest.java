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

import fish.payara.notification.requesttracing.RequestTraceSpan;
import fish.payara.nucleus.requesttracing.RequestTracingService;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizer;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.glassfish.hk2.api.IterableProvider;
import org.glassfish.hk2.api.ServiceHandle;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class RequestTracingBridgeProviderTest {

    @Test
    public void noProcessorRegisteredWhenRequestTracingIsNotInstalled() {
        RequestTracingBridgeProvider provider = new RequestTracingBridgeProvider();

        // getHandle() returns null when request tracing module is not installed
        IterableProvider<RequestTracingService> iterableProvider = mock(IterableProvider.class);
        when(iterableProvider.getHandle()).thenReturn(null);

        provider.requestTracingServiceHandle = iterableProvider;

        AutoConfigurationCustomizer mockCustomizer = mock(AutoConfigurationCustomizer.class);
        provider.customize(mockCustomizer);

        // Verify addTracerProviderCustomizer was never called
        verify(mockCustomizer, never()).addTracerProviderCustomizer(any());
    }

    @Test
    public void processorRegisteredAndRequiredWhileServiceIsInactive() {
        RequestTracingBridgeProvider provider = new RequestTracingBridgeProvider();

        ServiceHandle<RequestTracingService> handle = mock(ServiceHandle.class);
        RequestTracingService requestTracingService = mock(RequestTracingService.class);
        IterableProvider<RequestTracingService> iterableProvider = mock(IterableProvider.class);
        when(iterableProvider.getHandle()).thenReturn(handle);
        when(handle.isActive()).thenReturn(false);
        when(handle.getService()).thenReturn(requestTracingService);

        provider.requestTracingServiceHandle = iterableProvider;

        AutoConfigurationCustomizer mockCustomizer = mock(AutoConfigurationCustomizer.class);
        provider.customize(mockCustomizer);

        // Verify addTracerProviderCustomizer was called once
        verify(mockCustomizer).addTracerProviderCustomizer(any());

        // Build tracer with the lazy processor while service is inactive
        RequestTracingBridgeProvider.LazyRequestTracingProcessor lazyProc =
            new RequestTracingBridgeProvider.LazyRequestTracingProcessor(handle);

        Tracer tracer = SdkTracerProvider.builder()
                .addSpanProcessor(lazyProc)
                .build().get("test");

        // Start and end a span while inactive
        Span root = tracer.spanBuilder("test-span").startSpan();
        Span child = tracer.spanBuilder("child").setParent(Context.root().with(root)).startSpan();
        child.end();
        root.end();

        // Verify the RT service was never called
        verifyNoInteractions(requestTracingService);
        verify(handle, never()).getService();

        // Verify isStartRequired() and isEndRequired() return true
        assertEquals("isStartRequired should return true", true, lazyProc.isStartRequired());
        assertEquals("isEndRequired should return true", true, lazyProc.isEndRequired());
    }

    @Test
    public void delegateCreatedOnceAfterActivation() throws Exception {
        int N = 8;
        RequestTracingBridgeProvider provider = new RequestTracingBridgeProvider();

        ServiceHandle<RequestTracingService> handle = mock(ServiceHandle.class);
        RequestTracingService requestTracingService = mock(RequestTracingService.class);
        IterableProvider<RequestTracingService> iterableProvider = mock(IterableProvider.class);
        when(iterableProvider.getHandle()).thenReturn(handle);
        when(requestTracingService.isRequestTracingEnabled()).thenReturn(true);
        when(requestTracingService.startTrace(any(RequestTraceSpan.class))).thenAnswer(inv -> inv.getArgument(0));

        CountDownLatch inWindow = new CountDownLatch(N);
        when(handle.isActive()).thenAnswer(inv -> {
            inWindow.countDown();
            inWindow.await(200, TimeUnit.MILLISECONDS);
            return true;
        });

        when(handle.getService()).thenAnswer(inv -> requestTracingService);

        provider.requestTracingServiceHandle = iterableProvider;

        RequestTracingBridgeProvider.LazyRequestTracingProcessor lazyProc =
            new RequestTracingBridgeProvider.LazyRequestTracingProcessor(handle);

        Tracer tracer = SdkTracerProvider.builder()
                .addSpanProcessor(lazyProc)
                .build().get("test");

        CountDownLatch latch = new CountDownLatch(1);
        CountDownLatch completionLatch = new CountDownLatch(N);
        ConcurrentLinkedQueue<Exception> workerExceptions = new ConcurrentLinkedQueue<>();

        // N threads all released simultaneously
        for (int i = 0; i < N; i++) {
            Thread t = new Thread(() -> {
                try {
                    latch.await();
                    Span root = tracer.spanBuilder("root-span-" + Thread.currentThread().threadId()).startSpan();
                    root.end();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    workerExceptions.offer(e);
                } finally {
                    completionLatch.countDown();
                }
            });
            t.setDaemon(true);
            t.start();
        }

        latch.countDown();
        boolean finished = completionLatch.await(5, TimeUnit.SECONDS);
        if (!finished) {
            throw new AssertionError("Timeout waiting for " + N + " threads to complete");
        }

        assertEquals("Worker threads should have no exceptions", 0, workerExceptions.size());

        // Verify handle.getService() was called exactly once
        verify(handle).getService();

        // Every root span reached the single delegate: each root start discards the thread's trace exactly once
        verify(requestTracingService, times(N)).discardTrace();
    }

    @Test
    public void exceptionsFromTheServiceArePropagated() {
        RequestTracingBridgeProvider provider = new RequestTracingBridgeProvider();

        ServiceHandle<RequestTracingService> handle = mock(ServiceHandle.class);
        IterableProvider<RequestTracingService> iterableProvider = mock(IterableProvider.class);
        when(iterableProvider.getHandle()).thenReturn(handle);
        when(handle.isActive()).thenReturn(true);
        when(handle.getService()).thenThrow(new IllegalStateException("Service unavailable"));

        provider.requestTracingServiceHandle = iterableProvider;

        RequestTracingBridgeProvider.LazyRequestTracingProcessor lazyProc =
            new RequestTracingBridgeProvider.LazyRequestTracingProcessor(handle);

        Tracer tracer = SdkTracerProvider.builder()
                .addSpanProcessor(lazyProc)
                .build().get("test");

        // Starting a span should propagate the exception
        try {
            tracer.spanBuilder("test-span").startSpan();
            throw new AssertionError("Expected IllegalStateException to be thrown");
        } catch (IllegalStateException e) {
            assertEquals("Service unavailable", e.getMessage());
        }
    }

    private static Tracer tracerThrough(RequestTracingService rt) {
        ServiceHandle<RequestTracingService> handle = mock(ServiceHandle.class);
        when(handle.isActive()).thenReturn(true);
        when(handle.getService()).thenReturn(rt);
        return SdkTracerProvider.builder()
                .addSpanProcessor(new RequestTracingBridgeProvider.LazyRequestTracingProcessor(handle))
                .build().get("test");
    }

    @Test
    public void exceptionsFromStartTraceAreNotSwallowed() {
        RequestTracingService rt = mock(RequestTracingService.class);
        when(rt.isRequestTracingEnabled()).thenReturn(true);
        when(rt.startTrace(any(RequestTraceSpan.class))).thenThrow(new IllegalStateException("start failed"));

        try {
            tracerThrough(rt).spanBuilder("root").startSpan();
            fail("expected the exception from startTrace");
        } catch (IllegalStateException e) {
            assertEquals("start failed", e.getMessage());
        }
    }

    @Test
    public void exceptionsFromTraceSpanAreNotSwallowed() {
        RequestTracingService rt = mock(RequestTracingService.class);
        AtomicReference<RequestTraceSpan> started = new AtomicReference<>();
        when(rt.isRequestTracingEnabled()).thenReturn(true);
        when(rt.startTrace(any(RequestTraceSpan.class))).thenAnswer(i -> {
            started.set(i.getArgument(0));
            return i.getArgument(0);
        });
        when(rt.isTraceInProgress()).thenReturn(true);
        when(rt.getStartingTraceID()).thenAnswer(i -> started.get().getId());
        doThrow(new IllegalStateException("store failed")).when(rt).traceSpan(any(RequestTraceSpan.class), anyLong());

        Span root = tracerThrough(rt).spanBuilder("root").startSpan();
        try {
            root.end();
            fail("expected the exception from traceSpan");
        } catch (IllegalStateException e) {
            assertEquals("store failed", e.getMessage());
        }
    }
}
