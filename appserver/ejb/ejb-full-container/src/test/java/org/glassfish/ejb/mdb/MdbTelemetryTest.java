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

import fish.payara.opentracing.InstrumentationAttributes;
import io.opentelemetry.api.baggage.Baggage;
import io.opentelemetry.api.baggage.propagation.W3CBaggagePropagator;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.context.propagation.TextMapSetter;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.Queue;
import jakarta.jms.TemporaryQueue;
import jakarta.jms.TemporaryTopic;
import jakarta.jms.Topic;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class MdbTelemetryTest {

    private static final String PRODUCER_TRACE = "0af7651916cd43dd8448eb211c80319c";
    private static final String PRODUCER_SPAN = "b7ad6b7169203331";
    private static final String MDB = "com.acme.OrderBean";

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private Tracer tracer;
    private final TextMapPropagator w3c = W3CTraceContextPropagator.getInstance();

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

    private static Message message(Object destination, String traceparent) throws JMSException {
        Message message = mock(Message.class);
        when(message.getJMSDestination()).thenReturn((jakarta.jms.Destination) destination);
        when(message.getJMSMessageID()).thenReturn("ID:42");
        when(message.getJMSCorrelationID()).thenReturn("corr-1");
        when(message.getObjectProperty("traceparent")).thenReturn(traceparent);
        return message;
    }

    private static Queue queue(String name) throws JMSException {
        Queue queue = mock(Queue.class);
        when(queue.getQueueName()).thenReturn(name);
        return queue;
    }

    private static Topic topic(String name) throws JMSException {
        Topic topic = mock(Topic.class);
        when(topic.getTopicName()).thenReturn(name);
        return topic;
    }

    private static String producerTraceparent() {
        return "00-" + PRODUCER_TRACE + "-" + PRODUCER_SPAN + "-01";
    }

    @FunctionalInterface
    private interface Delivery {
        Object deliver() throws Throwable;
    }

    /** What the listener does in several calls, in one: open the span, run the delivery, end the span. */
    private static Object deliver(Tracer tracer, TextMapPropagator propagator, Message message, String mdbClass,
            Delivery body) throws Throwable {
        MdbTelemetry.Open open = MdbTelemetry.open(tracer, propagator, message, mdbClass);
        try {
            return body.deliver();
        } catch (Throwable t) {
            open.recordFailure(t);
            throw t;
        } finally {
            open.end();
        }
    }

    private SpanData deliver(Message message) throws Throwable {
        deliver(tracer, w3c, message, MDB, () -> "delivered");
        return only();
    }

    private SpanData only() {
        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertEquals(spans.toString(), 1, spans.size());
        return spans.get(0);
    }

    private static String str(SpanData span, AttributeKey<String> key) {
        return span.getAttributes().get(key);
    }

    @Test
    public void spanIsNamedAfterTheQueueOrTopic() throws Throwable {
        assertEquals("process orders", deliver(message(queue("orders"), null)).getName());
        exporter.reset();
        assertEquals("process news", deliver(message(topic("news"), null)).getName());
    }

    @Test
    public void temporaryDestinationsAreMarkedAndNeverNamed() throws Throwable {
        // a real provider gives a temporary destination a generated name: it must not end up in the span
        TemporaryQueue temporaryQueue = mock(TemporaryQueue.class);
        when(temporaryQueue.getQueueName()).thenReturn("tmp-queue-1");
        TemporaryTopic temporaryTopic = mock(TemporaryTopic.class);
        when(temporaryTopic.getTopicName()).thenReturn("tmp-topic-1");
        for (Object temporary : new Object[]{temporaryQueue, temporaryTopic}) {
            exporter.reset();
            SpanData span = deliver(message(temporary, null));
            assertEquals("process", span.getName());
            assertNull(str(span, InstrumentationAttributes.MESSAGING_DESTINATION_NAME));
            assertEquals(Boolean.TRUE, span.getAttributes().get(InstrumentationAttributes.MESSAGING_DESTINATION_TEMPORARY));
        }
    }

    @Test
    public void anonymousDestinationHasNoNameAndIsNotTemporary() throws Throwable {
        SpanData span = deliver(message(null, null));
        assertEquals("process", span.getName());
        assertNull(str(span, InstrumentationAttributes.MESSAGING_DESTINATION_NAME));
        assertNull(span.getAttributes().get(InstrumentationAttributes.MESSAGING_DESTINATION_TEMPORARY));
    }

    @Test
    public void attributesAreSetWhenTheSpanStarts() throws Throwable {
        SpanData span = deliver(message(queue("orders"), null));
        assertEquals(SpanKind.CONSUMER, span.getKind());
        assertEquals("jms", str(span, InstrumentationAttributes.MESSAGING_SYSTEM));
        assertEquals("process", str(span, InstrumentationAttributes.MESSAGING_OPERATION_TYPE));
        assertEquals("process", str(span, InstrumentationAttributes.MESSAGING_OPERATION_NAME));
        assertEquals("orders", str(span, InstrumentationAttributes.MESSAGING_DESTINATION_NAME));
        assertEquals("ID:42", str(span, InstrumentationAttributes.MESSAGING_MESSAGE_ID));
        assertEquals("corr-1", str(span, InstrumentationAttributes.MESSAGING_MESSAGE_CONVERSATION_ID));
        assertEquals(MDB + ".onMessage", str(span, InstrumentationAttributes.CODE_FUNCTION_NAME));
        assertNull("the message has no temporary destination", span.getAttributes()
                .get(InstrumentationAttributes.MESSAGING_DESTINATION_TEMPORARY));
    }

    @Test
    public void deliveryReturnsWhatTheBeanReturned() throws Throwable {
        assertEquals("result", deliver(tracer, w3c, message(null, null), MDB, () -> "result"));
    }

    // ---- the parent and link rule ----

    @Test
    public void producerContextWithoutAmbientSpanIsParentAndLink() throws Throwable {
        SpanData span = deliver(message(queue("orders"), producerTraceparent()));
        assertEquals(PRODUCER_TRACE, span.getTraceId());
        assertEquals(PRODUCER_SPAN, span.getParentSpanId());
        assertEquals(1, span.getLinks().size());
        assertEquals(PRODUCER_TRACE, span.getLinks().get(0).getSpanContext().getTraceId());
        assertEquals(PRODUCER_SPAN, span.getLinks().get(0).getSpanContext().getSpanId());
    }

    @Test
    public void producerContextWithAnAmbientSpanIsOnlyALink() throws Throwable {
        SpanContext ambient = SpanContext.create("11111111111111111111111111111111", "2222222222222222",
                TraceFlags.getSampled(), TraceState.getDefault());
        try (Scope ignored = Span.wrap(ambient).makeCurrent()) {
            SpanData span = deliver(message(queue("orders"), producerTraceparent()));
            assertEquals("the local span stays the parent", ambient.getTraceId(), span.getTraceId());
            assertEquals(ambient.getSpanId(), span.getParentSpanId());
            assertEquals(1, span.getLinks().size());
            assertEquals(PRODUCER_SPAN, span.getLinks().get(0).getSpanContext().getSpanId());
        }
    }

    @Test
    public void noProducerContextAndNoAmbientSpanStartsANewTrace() throws Throwable {
        SpanData span = deliver(message(queue("orders"), null));
        assertFalse(span.getParentSpanContext().isValid());
        assertTrue(span.getLinks().isEmpty());
    }

    @Test
    public void noProducerContextWithAnAmbientSpanKeepsTheAmbientParent() throws Throwable {
        SpanContext ambient = SpanContext.create("11111111111111111111111111111111", "2222222222222222",
                TraceFlags.getSampled(), TraceState.getDefault());
        try (Scope ignored = Span.wrap(ambient).makeCurrent()) {
            SpanData span = deliver(message(queue("orders"), null));
            assertEquals(ambient.getSpanId(), span.getParentSpanId());
            assertTrue(span.getLinks().isEmpty());
        }
    }

    // ---- extraction ----

    /** A propagator that reads a key with dashes, the way B3 does: JMS property names cannot hold a dash. */
    private static final class DashPropagator implements TextMapPropagator {
        final List<String> seenKeys = new ArrayList<>();

        @Override
        public Collection<String> fields() {
            return Collections.singletonList("x-trace-id");
        }

        @Override
        public <C> void inject(Context context, C carrier, TextMapSetter<C> setter) {
        }

        @Override
        public <C> Context extract(Context context, C carrier, TextMapGetter<C> getter) {
            getter.keys(carrier).forEach(seenKeys::add);
            String traceId = getter.get(carrier, "x-trace-id");
            if (traceId == null) {
                return context;
            }
            return context.with(Span.wrap(SpanContext.createFromRemoteParent(traceId, PRODUCER_SPAN,
                    TraceFlags.getSampled(), TraceState.getDefault())));
        }
    }

    @Test
    public void propagationKeysWithDashesAreReadUnderTheirMangledNames() throws Throwable {
        Message message = message(queue("orders"), null);
        when(message.getObjectProperty("x__dash__trace__dash__id")).thenReturn(PRODUCER_TRACE);
        when(message.getPropertyNames()).thenReturn(Collections.enumeration(List.of("x__dash__trace__dash__id", "plain")));
        DashPropagator propagator = new DashPropagator();

        deliver(tracer, propagator, message, MDB, () -> null);

        assertEquals(PRODUCER_TRACE, only().getTraceId());
        assertEquals("the names are given back with their dashes", List.of("x-trace-id", "plain"), propagator.seenKeys);
    }

    @Test
    public void propertiesThatAreNotStringsAreIgnored() throws Throwable {
        Message message = message(queue("orders"), null);
        // not a String, although its text is a valid traceparent: only String values are propagation data
        when(message.getObjectProperty("traceparent")).thenReturn(new Object() {
            @Override
            public String toString() {
                return producerTraceparent();
            }
        });

        SpanData span = deliver(message);

        assertFalse(span.getParentSpanContext().isValid());
        assertTrue(span.getLinks().isEmpty());
    }

    // ---- failures of the provider ----

    private static final class Records extends Handler {
        final List<LogRecord> records = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void aFailedHeaderReadIsLoggedWithItsReasonAndTheDeliveryStillRuns() throws Throwable {
        Message message = message(queue("orders"), null);
        when(message.getJMSMessageID()).thenThrow(new JMSException("broker lost the id"));
        when(message.getObjectProperty("traceparent")).thenThrow(new JMSException("broker lost the property"));
        Logger logger = Logger.getLogger(MdbTelemetry.class.getName());
        Records records = new Records();
        logger.addHandler(records);
        try {
            boolean[] ran = {false};
            deliver(tracer, w3c, message, MDB, () -> ran[0] = true);

            assertTrue("the message was still delivered", ran[0]);
            SpanData span = only();
            assertNull("the attribute is left out", str(span, InstrumentationAttributes.MESSAGING_MESSAGE_ID));
            assertEquals("the other attributes are still there", "corr-1",
                    str(span, InstrumentationAttributes.MESSAGING_MESSAGE_CONVERSATION_ID));
            assertTrue(records.records.toString(), records.records.stream().anyMatch(r -> r.getLevel() == Level.WARNING
                    && r.getMessage().contains("broker lost the id")));
            assertTrue(records.records.stream().anyMatch(r -> r.getMessage().contains("broker lost the property")));
        } finally {
            logger.removeHandler(records);
        }
    }

    // ---- errors and cleanup ----

    @Test
    public void aFailureIsRecordedAndRethrownUnchanged() throws Throwable {
        Exception failure = new Exception("the bean failed");
        try {
            deliver(tracer, w3c, message(queue("orders"), null), MDB, () -> {
                throw failure;
            });
            fail("the failure must propagate");
        } catch (Exception e) {
            assertSame("the very same instance", failure, e);
        }
        SpanData span = only();
        assertEquals(StatusCode.ERROR, span.getStatus().getStatusCode());
        assertEquals(Exception.class.getName(), span.getEvents().get(0).getAttributes()
                .get(AttributeKey.stringKey("exception.type")));
    }

    @Test
    public void anErrorIsRecordedAndRethrownToo() throws Throwable {
        StackOverflowError failure = new StackOverflowError();
        try {
            deliver(tracer, w3c, message(queue("orders"), null), MDB, () -> {
                throw failure;
            });
            fail("the error must propagate");
        } catch (StackOverflowError e) {
            assertSame(failure, e);
        }
        assertEquals(StatusCode.ERROR, only().getStatus().getStatusCode());
    }

    @Test
    public void theSpanIsCurrentWhileTheBeanRunsAndEndedAfterwards() throws Throwable {
        SpanContext[] inside = new SpanContext[1];
        deliver(tracer, w3c, message(queue("orders"), null), MDB, () -> {
            inside[0] = Span.current().getSpanContext();
            return null;
        });
        SpanData span = only();
        assertEquals("the consumer span was current in the bean", span.getSpanId(), inside[0].getSpanId());
        assertTrue(span.hasEnded());
        assertFalse("the scope is closed", Span.current().getSpanContext().isValid());
    }

    @Test
    public void theScopeIsClosedAndTheSpanEndedAfterAFailureToo() throws Throwable {
        try {
            deliver(tracer, w3c, message(queue("orders"), null), MDB, () -> {
                throw new IllegalStateException("x");
            });
        } catch (IllegalStateException expected) {
        }
        assertTrue(only().hasEnded());
        assertFalse(Span.current().getSpanContext().isValid());
    }

    private List<LogRecord> deliverCapturingLog(Message message, TextMapPropagator propagator) throws Throwable {
        Logger logger = Logger.getLogger(MdbTelemetry.class.getName());
        Records records = new Records();
        logger.addHandler(records);
        try {
            deliver(tracer, propagator, message, MDB, () -> null);
        } finally {
            logger.removeHandler(records);
        }
        return records.records;
    }

    @Test
    public void aFailedReadOfThePropertyNamesIsLoggedAndTheDeliveryStillRuns() throws Throwable {
        Message message = message(queue("orders"), null);
        when(message.getPropertyNames()).thenThrow(new JMSException("no property names"));

        List<LogRecord> log = deliverCapturingLog(message, new DashPropagator());

        assertEquals("process orders", only().getName());
        assertTrue(log.toString(), log.stream().anyMatch(r -> r.getLevel() == Level.WARNING
                && r.getMessage().contains("no property names")));
    }

    @Test
    public void aFailedReadOfTheDestinationIsLoggedAndTheSpanHasNoName() throws Throwable {
        Message message = message(null, null);
        when(message.getJMSDestination()).thenThrow(new JMSException("no destination"));

        List<LogRecord> log = deliverCapturingLog(message, w3c);

        assertEquals("process", only().getName());
        assertTrue(log.stream().anyMatch(r -> r.getMessage().contains("no destination")));
    }

    @Test
    public void aFailedReadOfTheDestinationNameIsLoggedAndTheSpanHasNoName() throws Throwable {
        Queue broken = mock(Queue.class);
        when(broken.getQueueName()).thenThrow(new JMSException("no queue name"));

        List<LogRecord> log = deliverCapturingLog(message(broken, null), w3c);

        assertEquals("process", only().getName());
        assertNull(str(only(), InstrumentationAttributes.MESSAGING_DESTINATION_NAME));
        assertTrue(log.stream().anyMatch(r -> r.getMessage().contains("no queue name")));
    }

    @Test
    public void anOpenSpanIsCurrentUntilItIsEnded() throws Throwable {
        MdbTelemetry.Open open = MdbTelemetry.open(tracer, w3c, message(queue("orders"), null), MDB);
        assertTrue(Span.current().getSpanContext().isValid());
        assertTrue("not ended yet", exporter.getFinishedSpanItems().isEmpty());

        open.end();

        assertFalse(Span.current().getSpanContext().isValid());
        assertTrue(only().hasEnded());
    }

    // ---- baggage: what the producer propagated is still there inside the bean ----

    private final TextMapPropagator traceAndBaggage = TextMapPropagator.composite(
            W3CTraceContextPropagator.getInstance(), W3CBaggagePropagator.getInstance());

    private static Message withBaggage(Message message) throws JMSException {
        when(message.getObjectProperty("baggage")).thenReturn("tenant=acme");
        return message;
    }

    @Test
    public void baggageOfTheProducerIsVisibleInsideTheBean() throws Throwable {
        String[] seen = new String[1];
        deliver(tracer, traceAndBaggage, withBaggage(message(queue("orders"), producerTraceparent())), MDB, () -> {
            seen[0] = Baggage.current().getEntryValue("tenant");
            return null;
        });

        assertEquals("acme", seen[0]);
        assertEquals("the span is still a child of the producer", PRODUCER_SPAN, only().getParentSpanId());
    }

    @Test
    public void baggageWithoutAProducerSpanIsKeptAndTheSpanIsARoot() throws Throwable {
        String[] seen = new String[1];
        deliver(tracer, traceAndBaggage, withBaggage(message(queue("orders"), null)), MDB, () -> {
            seen[0] = Baggage.current().getEntryValue("tenant");
            return null;
        });

        assertEquals("acme", seen[0]);
        SpanData span = only();
        assertFalse(span.getParentSpanContext().isValid());
        assertTrue(span.getLinks().isEmpty());
    }

    @Test
    public void withAnAmbientSpanTheAmbientContextIsKept() throws Throwable {
        SpanContext ambient = SpanContext.create("11111111111111111111111111111111", "2222222222222222",
                TraceFlags.getSampled(), TraceState.getDefault());
        Context withOwnBaggage = Context.current().with(Span.wrap(ambient))
                .with(Baggage.builder().put("own", "value").build());
        String[] seen = new String[2];
        try (Scope ignored = withOwnBaggage.makeCurrent()) {
            deliver(tracer, traceAndBaggage, withBaggage(message(queue("orders"), producerTraceparent())), MDB, () -> {
                seen[0] = Baggage.current().getEntryValue("own");
                seen[1] = Baggage.current().getEntryValue("tenant");
                return null;
            });
        }

        assertEquals("the baggage of the open span's context stays", "value", seen[0]);
        assertNull("the producer's baggage does not replace it", seen[1]);
        assertEquals(ambient.getSpanId(), only().getParentSpanId());
    }
}
