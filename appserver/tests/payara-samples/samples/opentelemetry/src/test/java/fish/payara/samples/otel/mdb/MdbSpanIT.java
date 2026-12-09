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
package fish.payara.samples.otel.mdb;

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.trace.data.SpanData;
import jakarta.annotation.Resource;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSContext;
import jakarta.jms.Queue;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each message delivered to a message-driven bean is one CONSUMER span. The trace context the producer put into the
 * message continues into it. Spans are matched on a unique JMS correlation id.
 */
@RunWith(Arquillian.class)
public class MdbSpanIT extends AbstractSpanNameTest {
    private static final AttributeKey<String> CONVERSATION = AttributeKey.stringKey("messaging.message.conversation_id");
    private static final AttributeKey<String> DESTINATION = AttributeKey.stringKey("messaging.destination.name");
    private static final String PRODUCER_TRACE = "0af7651916cd43dd8448eb211c80319c";
    private static final String PRODUCER_SPAN = "b7ad6b7169203331";

    public static class MdbConfig extends Conf {
        public MdbConfig() {
            super(Map.of());
        }
    }

    @Resource(lookup = "java:comp/DefaultJMSConnectionFactory")
    ConnectionFactory connectionFactory;

    @Resource(lookup = "java:app/jms/otelMdbQueue")
    Queue queue;

    @Resource(lookup = "java:app/jms/otelMdbRollbackQueue")
    Queue rollbackQueue;

    @Resource(lookup = "java:app/jms/otelMdbRollbackOnlyQueue")
    Queue rollbackOnlyQueue;

    @Resource(lookup = "java:app/jms/otelMdbThrowingQueue")
    Queue throwingQueue;

    @Resource(lookup = "java:app/jms/otelMdbCommitFailsQueue")
    Queue commitFailsQueue;

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), MdbConfig.class).addClasses(OtelMdb.class, RollbackMdb.class, RollbackOnlyMdb.class, ThrowingMdb.class,
                CommitFailsMdb.class);
    }

    @Before
    public void setup() {
        exporter.reset();
    }

    private String send(Queue destination, String traceparent) {
        String correlationId = UUID.randomUUID().toString();
        try (JMSContext context = connectionFactory.createContext()) {
            var producer = context.createProducer().setJMSCorrelationID(correlationId);
            if (traceparent != null) {
                producer.setProperty("traceparent", traceparent);
            }
            producer.send(destination, "hello");
        }
        return correlationId;
    }

    /** Collects exported spans until one matches; reading the exporter empties it, so what it returns is kept. */
    private List<SpanData> await(Predicate<SpanData> found) throws InterruptedException {
        List<SpanData> all = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            all.addAll(exporter.getSpans());
            if (all.stream().anyMatch(found)) {
                Thread.sleep(500); // let any extra span of the same delivery arrive
                all.addAll(exporter.getSpans());
                return all;
            }
            Thread.sleep(100);
        }
        return all;
    }

    /**
     * Waits until the message was delivered twice, the failed delivery and its redelivery. Returning after the first
     * only would let the span of the redelivery arrive in the next test.
     */
    private List<SpanData> awaitTwoDeliveries(String correlationId) throws InterruptedException {
        List<SpanData> all = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            all.addAll(exporter.getSpans());
            if (all.stream().filter(s -> correlationId.equals(s.getAttributes().get(CONVERSATION))).count() >= 2) {
                break;
            }
            Thread.sleep(100);
        }
        return all;
    }

    private static SpanData consumerOf(List<SpanData> spans, String correlationId) {
        List<SpanData> found = spans.stream()
                .filter(s -> correlationId.equals(s.getAttributes().get(CONVERSATION))).toList();
        assertThat(found).describedAs("spans of the delivery of " + correlationId + " in " + spans).hasSize(1);
        return found.get(0);
    }

    @Test
    public void messageWithTraceparentContinuesTheProducersTrace() throws Exception {
        String correlationId = send(queue, "00-" + PRODUCER_TRACE + "-" + PRODUCER_SPAN + "-01");
        List<SpanData> spans = await(s -> correlationId.equals(s.getAttributes().get(CONVERSATION)));

        SpanData consumer = consumerOf(spans, correlationId);
        assertThat(consumer.getKind()).isEqualTo(SpanKind.CONSUMER);
        assertThat(consumer.getName()).isEqualTo("process otelMdbQueue");
        assertThat(consumer.getTraceId()).isEqualTo(PRODUCER_TRACE);
        assertThat(consumer.getParentSpanId()).isEqualTo(PRODUCER_SPAN);
        assertThat(consumer.getLinks()).hasSize(1);
        assertThat(consumer.getLinks().get(0).getSpanContext().getTraceId()).isEqualTo(PRODUCER_TRACE);
        assertThat(consumer.getLinks().get(0).getSpanContext().getSpanId()).isEqualTo(PRODUCER_SPAN);
        assertThat(consumer.getAttributes().get(AttributeKey.stringKey("messaging.system"))).isEqualTo("jms");
        assertThat(consumer.getAttributes().get(AttributeKey.stringKey("messaging.operation.type"))).isEqualTo("process");
        assertThat(consumer.getAttributes().get(AttributeKey.stringKey("messaging.operation.name"))).isEqualTo("process");
        assertThat(consumer.getAttributes().get(DESTINATION)).isEqualTo("otelMdbQueue");
        assertThat(consumer.getAttributes().get(AttributeKey.stringKey("messaging.message.id"))).isNotBlank();
        assertThat(consumer.getAttributes().get(AttributeKey.stringKey("code.function.name")))
                .isEqualTo(OtelMdb.class.getName() + ".onMessage");
    }

    @Test
    public void messageWithoutTraceparentStartsANewTrace() throws Exception {
        String correlationId = send(queue, null);
        List<SpanData> spans = await(s -> correlationId.equals(s.getAttributes().get(CONVERSATION)));

        SpanData consumer = consumerOf(spans, correlationId);
        assertThat(consumer.getParentSpanContext().isValid()).isFalse();
        assertThat(consumer.getLinks()).isEmpty();
        assertThat(consumer.getTraceId()).isNotEqualTo(PRODUCER_TRACE);
    }

    @Test
    public void aDeliveryIsExactlyOneSpan() throws Exception {
        String correlationId = send(queue, null);
        List<SpanData> spans = await(s -> correlationId.equals(s.getAttributes().get(CONVERSATION)));

        consumerOf(spans, correlationId);
        assertThat(spans).describedAs("no EJB span next to the CONSUMER span")
                .noneMatch(s -> s.getName().contains("OtelMdb.onMessage"));
        assertThat(spans).hasSize(1);
        assertThat(OtelMdb.DELIVERED).containsKey(correlationId);
    }

    @Test
    public void rollbackInsideOnMessageIsAnEventOnTheConsumerSpan() throws Exception {
        String correlationId = send(rollbackQueue, null);
        List<SpanData> spans = await(s -> correlationId.equals(s.getAttributes().get(CONVERSATION)));

        SpanData consumer = consumerOf(spans, correlationId);
        assertThat(consumer.getEvents().stream().filter(e -> e.getName().equals("payara.transaction.rollback")))
                .hasSize(1);
        assertThat(spans).hasSize(1);
    }

    private static boolean hasRollbackEvent(SpanData span) {
        return span.getEvents().stream().anyMatch(e -> e.getName().equals("payara.transaction.rollback"));
    }

    @Test
    public void rollbackOfAContainerManagedTransactionIsAnEventOnTheConsumerSpan() throws Exception {
        // The container rolls the transaction back after onMessage returns, still inside the delivery. The message is
        // then delivered again (without a rollback), so there are two deliveries; only the first has the event.
        String correlationId = send(rollbackOnlyQueue, null);
        List<SpanData> spans = awaitTwoDeliveries(correlationId);

        List<SpanData> deliveries = spans.stream()
                .filter(s -> correlationId.equals(s.getAttributes().get(CONVERSATION))).toList();
        assertThat(deliveries).describedAs("the delivery and its redelivery").hasSize(2);
        assertThat(deliveries).filteredOn(SpanData::getKind, SpanKind.CONSUMER).hasSameSizeAs(deliveries);
        assertThat(deliveries).filteredOn(MdbSpanIT::hasRollbackEvent).hasSize(1);
    }

    @Test
    public void aSystemExceptionOfTheBeanIsRecordedAsTheExceptionItThrew() throws Exception {
        String correlationId = send(throwingQueue, null);
        List<SpanData> spans = awaitTwoDeliveries(correlationId);

        SpanData failed = spans.stream()
                .filter(s -> correlationId.equals(s.getAttributes().get(CONVERSATION)))
                .filter(s -> s.getStatus().getStatusCode() == io.opentelemetry.api.trace.StatusCode.ERROR)
                .findFirst().orElseThrow(() -> new AssertionError("no failed delivery in " + spans));
        // the exception of the bean, not the EJBException the container wraps it in for the resource adapter
        assertThat(failed.getEvents()).anySatisfy(e -> {
            assertThat(e.getName()).isEqualTo("exception");
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.type")))
                    .isEqualTo(IllegalStateException.class.getName());
            assertThat(e.getAttributes().get(AttributeKey.stringKey("exception.message"))).isEqualTo("mdb boom");
        });
    }

    @Test
    public void aFailedCommitIsRecordedOnTheConsumerSpan() throws Exception {
        // The container logs a failed commit instead of throwing it; the span still gets the failure and the rollback.
        String correlationId = send(commitFailsQueue, null);
        List<SpanData> spans = awaitTwoDeliveries(correlationId);

        List<SpanData> deliveries = spans.stream()
                .filter(s -> correlationId.equals(s.getAttributes().get(CONVERSATION))).toList();
        assertThat(deliveries).describedAs("the delivery and its redelivery").hasSize(2);
        SpanData failed = deliveries.stream()
                .filter(s -> s.getStatus().getStatusCode() == io.opentelemetry.api.trace.StatusCode.ERROR)
                .findFirst().orElseThrow(() -> new AssertionError("no failed delivery in " + deliveries));
        assertThat(failed.getEvents()).anySatisfy(e -> assertThat(e.getName()).isEqualTo("exception"));
        assertThat(failed.getEvents()).anySatisfy(e -> assertThat(e.getName()).isEqualTo("payara.transaction.rollback"));
        assertThat(deliveries).filteredOn(s -> s.getStatus().getStatusCode() != io.opentelemetry.api.trace.StatusCode.ERROR)
                .describedAs("the redelivery succeeds").hasSize(1);
    }
}
