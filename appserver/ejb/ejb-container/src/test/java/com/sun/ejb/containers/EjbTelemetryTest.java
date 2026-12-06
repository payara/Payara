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
package com.sun.ejb.containers;

import com.sun.ejb.EjbInvocation;
import fish.payara.opentracing.InstrumentationAttributes;
import jakarta.ejb.ScheduleExpression;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class EjbTelemetryTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private Tracer tracer;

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

    private SpanData only() {
        assertEquals(1, exporter.getFinishedSpanItems().size());
        return exporter.getFinishedSpanItems().get(0);
    }

    @Test
    public void attributesAndName() {
        EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "length", false, null, null);
        EjbTelemetry.end(s.span, s.scope, null);
        SpanData d = only();
        assertEquals("String.length", d.getName());
        assertEquals(SpanKind.INTERNAL, d.getKind());
        assertEquals("java.lang.String.length", d.getAttributes().get(InstrumentationAttributes.CODE_FUNCTION_NAME));
        assertNull(d.getAttributes().get(InstrumentationAttributes.EJB_TIMER_AUTOMATIC));
        assertNull(d.getAttributes().get(InstrumentationAttributes.EJB_TIMER_SCHEDULE));
        assertEquals(1, d.getAttributes().size());
        assertEquals(StatusCode.UNSET, d.getStatus().getStatusCode());
    }

    @Test
    public void timerAttributes() {
        EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "tick", true, true, "0 0 * * * * *");
        EjbTelemetry.end(s.span, s.scope, null);
        SpanData d = only();
        assertEquals(Boolean.TRUE, d.getAttributes().get(InstrumentationAttributes.EJB_TIMER_AUTOMATIC));
        assertEquals("0 0 * * * * *", d.getAttributes().get(InstrumentationAttributes.EJB_TIMER_SCHEDULE));
    }

    @Test
    public void entryPointHasNoParentUnderAmbientSpan() {
        Span ambient = tracer.spanBuilder("ambient").startSpan();
        try (Scope ignored = ambient.makeCurrent()) {
            EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "tick", true, false, null);
            EjbTelemetry.end(s.span, s.scope, null);
        }
        ambient.end();
        SpanData d = exporter.getFinishedSpanItems().get(0);
        assertEquals("String.tick", d.getName());
        assertFalse(d.getParentSpanContext().isValid());
    }

    @Test
    public void nonEntryPointIsChildOfAmbientSpan() {
        Span ambient = tracer.spanBuilder("ambient").startSpan();
        try (Scope ignored = ambient.makeCurrent()) {
            EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "length", false, null, null);
            EjbTelemetry.end(s.span, s.scope, null);
        }
        ambient.end();
        SpanData d = exporter.getFinishedSpanItems().get(0);
        assertEquals(ambient.getSpanContext().getSpanId(), d.getParentSpanContext().getSpanId());
    }

    @Test
    public void failureRecordsExceptionAndError() {
        RuntimeException boom = new RuntimeException("boom");
        EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "length", false, null, null);
        EjbTelemetry.end(s.span, s.scope, boom);
        SpanData d = only();
        assertEquals(StatusCode.ERROR, d.getStatus().getStatusCode());
        assertEquals(1, d.getEvents().size());
        assertEquals("exception", d.getEvents().get(0).getName());
        assertEquals("boom", d.getEvents().get(0).getAttributes().get(
                io.opentelemetry.api.common.AttributeKey.stringKey("exception.message")));
    }

    @Test
    public void invocationTargetExceptionIsUnwrappedForRecording() {
        IOException cause = new IOException("io");
        EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "length", false, null, null);
        EjbTelemetry.end(s.span, s.scope, new InvocationTargetException(cause));
        assertEquals("java.io.IOException", only().getEvents().get(0).getAttributes().get(
                io.opentelemetry.api.common.AttributeKey.stringKey("exception.type")));
        assertSame(cause, EjbTelemetry.unwrap(new InvocationTargetException(cause)));
    }

    @Test
    public void errorIsRecorded() {
        EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "length", false, null, null);
        EjbTelemetry.end(s.span, s.scope, new StackOverflowError());
        SpanData d = only();
        assertEquals(StatusCode.ERROR, d.getStatus().getStatusCode());
        assertEquals("the Error is recorded as an exception event", StackOverflowError.class.getName(),
                d.getEvents().get(0).getAttributes().get(AttributeKey.stringKey("exception.type")));
    }

    @Test
    public void spanEndsAndScopeClosesOnFailure() {
        EjbTelemetry.Started s = EjbTelemetry.start(tracer, String.class, "length", false, null, null);
        assertSame(s.span, Span.current());
        EjbTelemetry.end(s.span, s.scope, new RuntimeException());
        assertFalse(Span.current().getSpanContext().isValid());
        assertTrue(only().hasEnded());
    }

    @Test
    public void redeliveryMarksError() {
        Span span = tracer.spanBuilder("t").startSpan();
        EjbTelemetry.markRedelivery(span);
        span.end();
        assertEquals(StatusCode.ERROR, only().getStatus().getStatusCode());
        EjbTelemetry.markRedelivery(null); // no span: nothing to mark
    }

    @Test
    public void spanCondition() {
        EjbInvocation inv = mock(EjbInvocation.class);
        assertFalse(EjbTelemetry.traced(inv));          // no tx started
        inv.startedContainerTx = true;
        assertTrue(EjbTelemetry.traced(inv));           // container started a tx
        inv.isMessageDriven = true;
        assertFalse(EjbTelemetry.traced(inv));          // MDB has its CONSUMER span
        inv.isTimerCallback = true;
        assertTrue(EjbTelemetry.traced(inv));           // timers always
        inv.isMessageDriven = false;
        inv.startedContainerTx = false;
        assertTrue(EjbTelemetry.traced(inv));           // even NOT_SUPPORTED timers
    }

    @Test
    public void homeAndWebServiceInvocationsAreNotTraced() {
        EjbInvocation inv = mock(EjbInvocation.class);
        inv.startedContainerTx = true;
        inv.isHome = true;
        assertFalse(EjbTelemetry.traced(inv));          // home create/find stay untraced
        inv.isHome = false;
        inv.isWebService = true;
        assertFalse(EjbTelemetry.traced(inv));          // JAX-WS endpoint owns a SERVER span
        inv.isWebService = false;
        assertTrue(EjbTelemetry.traced(inv));
    }

    @Test
    public void scheduleExpressionIsFormattedFieldByField() {
        ScheduleExpression e = new ScheduleExpression().second("10").minute("20").hour("3").dayOfMonth("4")
                .month("5").dayOfWeek("6").year("2027");
        assertEquals("10 20 3 4 5 6 2027", EjbTelemetry.scheduleToString(e));
    }

    @Test
    public void preInvokeExceptionIsUnwrapped() {
        IOException cause = new IOException("io");
        assertSame(cause, EjbTelemetry.unwrap(new BaseContainer.PreInvokeException(cause)));
    }
}
