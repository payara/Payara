/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *    Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *     The contents of this file are subject to the terms of either the GNU
 *     General Public License Version 2 only ("GPL") or the Common Development
 *     and Distribution License("CDDL") (collectively, the "License").  You
 *     may not use this file except in compliance with the License.  You can
 *     obtain a copy of the License at
 *     https://github.com/payara/Payara/blob/main/LICENSE.txt
 *     See the License for the specific
 *     language governing permissions and limitations under the License.
 *
 *     When distributing the software, include this License Header Notice in each
 *     file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *     GPL Classpath Exception:
 *     The Payara Foundation designates this particular file as subject to the "Classpath"
 *     exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *     file that accompanied this code.
 *
 *     Modifications:
 *     If applicable, add the following below the License Header, with the fields
 *     enclosed by brackets [] replaced by your own identifying information:
 *     "Portions Copyright [year] [name of copyright owner]"
 *
 *     Contributor(s):
 *     If you wish your version of this file to be governed by only the CDDL or
 *     only the GPL Version 2, indicate your decision by adding "[Contributor]
 *     elects to include this software in this distribution under the [CDDL or GPL
 *     Version 2] license."  If you don't indicate a single choice of license, a
 *     recipient has the option to distribute your version of this file under
 *     either the CDDL, the GPL Version 2 or to extend the choice of license to
 *     its licensees as provided above.  However, if you add GPL Version 2 code
 *     and therefore, elected the GPL Version 2 license, then the option applies
 *     only if the new code is made subject to such option by the copyright
 *     holder.
 */
package org.glassfish.ejb.mdb;

import org.glassfish.ejb.deployment.descriptor.EjbDescriptor;
import fish.payara.opentracing.InstrumentationConfig;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import jakarta.jms.Message;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.internal.api.Globals;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

/**
 * The listener delivers inside a span only for a JMS message, and never touches any other listener type. The span ends
 * when afterMessageDelivery is done, because the container commits the transaction of the delivery there.
 */
public class MessageBeanListenerImplTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private OpenTelemetrySdk sdk;
    private MockedStatic<Globals> globals;
    private OpenTelemetryService service;
    private MessageBeanContainer container;

    @Before
    public void setUp() throws Throwable {
        exporter = InMemorySpanExporter.create();
        provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        sdk = OpenTelemetrySdk.builder().setTracerProvider(provider)
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance())).build();

        service = mock(OpenTelemetryService.class);
        when(service.getCurrentContext()).thenReturn(new TelemetryContext() {
            @Override
            public io.opentelemetry.api.trace.Tracer tracer() {
                return provider.get("test");
            }

            @Override
            public io.opentelemetry.api.metrics.Meter meter() {
                return sdk.getMeter("test");
            }

            @Override
            public OpenTelemetry sdk() {
                return sdk;
            }

            @Override
            public InstrumentationConfig config() {
                return null;
            }
        });
        ServiceLocator habitat = mock(ServiceLocator.class);
        when(habitat.getService(OpenTelemetryService.class)).thenReturn(service);
        globals = mockStatic(Globals.class);
        globals.when(Globals::getDefaultHabitat).thenReturn(habitat);

        container = mock(MessageBeanContainer.class);
        EjbDescriptor descriptor = mock(EjbDescriptor.class);
        when(descriptor.getEjbClassName()).thenReturn("com.acme.OrderBean");
        when(container.getEjbDescriptor()).thenReturn(descriptor);
    }

    @After
    public void tearDown() {
        globals.close();
        provider.close();
    }

    @Test
    public void aJmsMessageIsDeliveredInsideAConsumerSpan() throws Throwable {
        Message message = mock(Message.class);
        Object[] params = {message};
        when(container.deliverMessage(params)).thenReturn("done");
        MessageBeanListenerImpl listener = new MessageBeanListenerImpl(container, null);

        Object result = listener.deliverMessage(params);
        listener.afterMessageDelivery();

        assertEquals("done", result);
        assertEquals(1, exporter.getFinishedSpanItems().size());
        assertEquals("com.acme.OrderBean.onMessage", exporter.getFinishedSpanItems().get(0).getAttributes()
                .get(io.opentelemetry.api.common.AttributeKey.stringKey("code.function.name")));
    }

    @Test
    public void theSpanStaysOpenAndCurrentWhileTheContainerCommits() throws Throwable {
        Object[] params = {mock(Message.class)};
        SpanContext[] duringCommit = new SpanContext[1];
        doAnswer(i -> {
            duringCommit[0] = Span.current().getSpanContext();
            return null;
        }).when(container).afterMessageDelivery(any());
        MessageBeanListenerImpl listener = new MessageBeanListenerImpl(container, null);

        listener.deliverMessage(params);
        assertTrue("the delivery is not over yet", exporter.getFinishedSpanItems().isEmpty());
        listener.afterMessageDelivery();

        SpanData span = exporter.getFinishedSpanItems().get(0);
        assertEquals("the commit ran inside the span", span.getSpanId(), duringCommit[0].getSpanId());
        assertTrue(span.hasEnded());
        assertFalse("the scope is closed", Span.current().getSpanContext().isValid());
    }

    @Test
    public void theSpanEndsEvenWhenTheContainerFailsAfterTheDelivery() throws Throwable {
        Object[] params = {mock(Message.class)};
        doThrow(new IllegalStateException("commit failed")).when(container).afterMessageDelivery(any());
        MessageBeanListenerImpl listener = new MessageBeanListenerImpl(container, null);

        listener.deliverMessage(params);
        try {
            listener.afterMessageDelivery();
            fail("the failure must propagate");
        } catch (IllegalStateException expected) {
        }

        SpanData span = exporter.getFinishedSpanItems().get(0);
        assertTrue(span.hasEnded());
        assertFalse(Span.current().getSpanContext().isValid());
        assertEquals("a failure of the commit is recorded on the span", StatusCode.ERROR,
                span.getStatus().getStatusCode());
        assertEquals(IllegalStateException.class.getName(), exceptionType(span));
    }

    private static String exceptionType(SpanData span) {
        return span.getEvents().get(0).getAttributes()
                .get(io.opentelemetry.api.common.AttributeKey.stringKey("exception.type"));
    }

    @Test
    public void aSpanLeftOpenByOneListenerIsEndedByTheNextDeliveryOfAnother() throws Throwable {
        Object[] params = {mock(Message.class)};

        new MessageBeanListenerImpl(container, null).deliverMessage(params);
        MessageBeanListenerImpl other = new MessageBeanListenerImpl(container, null);
        other.deliverMessage(params);
        assertEquals("the first span is ended, the second is open", 1, exporter.getFinishedSpanItems().size());
        other.afterMessageDelivery();

        assertEquals(2, exporter.getFinishedSpanItems().size());
        assertFalse(Span.current().getSpanContext().isValid());
    }

    @Test
    public void aSystemExceptionOfTheBeanIsRecordedAsTheExceptionTheBeanThrew() throws Throwable {
        Object[] params = {mock(Message.class)};
        IllegalStateException thrownByTheBean = new IllegalStateException("the bean failed");
        MessageBeanContainer.BeanSystemException wrapper =
                new MessageBeanContainer.BeanSystemException("message-driven bean method onMessage system exception");
        wrapper.initCause(thrownByTheBean);
        when(container.deliverMessage(params)).thenThrow(wrapper);
        MessageBeanListenerImpl listener = new MessageBeanListenerImpl(container, null);

        try {
            listener.deliverMessage(params);
            fail("the failure must propagate");
        } catch (MessageBeanContainer.BeanSystemException e) {
            assertSame("the resource adapter still gets the wrapper", wrapper, e);
        } finally {
            listener.afterMessageDelivery();
        }

        assertEquals(IllegalStateException.class.getName(), exceptionType(exporter.getFinishedSpanItems().get(0)));
    }

    @Test
    public void onlyTheContainersOwnWrapperIsUnwrapped() {
        Exception cause = new Exception("cause");
        MessageBeanContainer.BeanSystemException wrapper = new MessageBeanContainer.BeanSystemException("w");
        wrapper.initCause(cause);
        jakarta.ejb.EJBException thrownByTheUser = new jakarta.ejb.EJBException("the bean's own", cause);

        assertSame(cause, MessageBeanContainer.beanFailure(wrapper));
        assertSame("an EJBException the bean threw is what it is", thrownByTheUser,
                MessageBeanContainer.beanFailure(thrownByTheUser));
        assertSame(cause, MessageBeanContainer.beanFailure(cause));
        assertSame("a wrapper without a cause stays", new MessageBeanContainer.BeanSystemException("x").getClass(),
                MessageBeanContainer.beanFailure(new MessageBeanContainer.BeanSystemException("x")).getClass());
    }

    @Test
    public void aSpanWhoseAfterMessageDeliveryNeverCameIsEndedByTheNextDelivery() throws Throwable {
        Object[] params = {mock(Message.class)};
        MessageBeanListenerImpl listener = new MessageBeanListenerImpl(container, null);

        listener.deliverMessage(params);
        listener.deliverMessage(params);
        assertEquals("the first span is ended, the second is open", 1, exporter.getFinishedSpanItems().size());
        listener.afterMessageDelivery();

        assertEquals(2, exporter.getFinishedSpanItems().size());
        assertFalse(Span.current().getSpanContext().isValid());
    }

    @Test
    public void afterMessageDeliveryWithoutASpanIsHarmless() {
        new MessageBeanListenerImpl(container, null).afterMessageDelivery();

        verify(container).afterMessageDelivery(null);
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void aListenerThatIsNotJmsIsDeliveredWithoutTouchingTelemetry() throws Throwable {
        Object[] params = {"not a jms message"};
        when(container.deliverMessage(params)).thenReturn("plain");

        Object result = new MessageBeanListenerImpl(container, null).deliverMessage(params);

        assertEquals("plain", result);
        verify(service, never()).getCurrentContext();
        assertTrue("no span for a listener that is not JMS", exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void noParametersAreDeliveredWithoutASpan() throws Throwable {
        Object[] params = {};
        when(container.deliverMessage(params)).thenReturn("none");

        assertEquals("none", new MessageBeanListenerImpl(container, null).deliverMessage(params));
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void inactiveOpenTelemetryDeliversWithoutASpan() throws Throwable {
        when(service.getCurrentContext()).thenReturn(null);
        Object[] params = {mock(Message.class)};
        when(container.deliverMessage(params)).thenReturn("quiet");

        assertEquals("quiet", new MessageBeanListenerImpl(container, null).deliverMessage(params));
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void aFailureOfTheBeanPropagatesUnchangedAndIsRecordedOnTheSpan() throws Throwable {
        Object[] params = {mock(Message.class)};
        Exception failure = new Exception("bean failed");
        when(container.deliverMessage(params)).thenThrow(failure);
        MessageBeanListenerImpl listener = new MessageBeanListenerImpl(container, null);

        try {
            listener.deliverMessage(params);
            fail("the failure must propagate");
        } catch (Exception e) {
            assertSame(failure, e);
        } finally {
            listener.afterMessageDelivery();
        }

        SpanData span = exporter.getFinishedSpanItems().get(0);
        assertEquals(StatusCode.ERROR, span.getStatus().getStatusCode());
        assertEquals(1, span.getEvents().size());
    }
}
