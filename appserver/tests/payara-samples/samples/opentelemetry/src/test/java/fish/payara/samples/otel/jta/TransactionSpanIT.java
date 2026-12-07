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

package fish.payara.samples.otel.jta;

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.api.common.AttributeKey;
import jakarta.inject.Inject;
import jakarta.transaction.RollbackException;
import jakarta.transaction.UserTransaction;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A transaction that ends rolled back adds one {@code payara.transaction.rollback} event to the current span. It adds
 * no span, and nothing for a transaction that commits.
 */
@RunWith(Arquillian.class)
public class TransactionSpanIT extends AbstractSpanNameTest {
    private static final AttributeKey<Boolean> TIMED_OUT = AttributeKey.booleanKey("payara.transaction.timed_out");

    public static class TransactionConfig extends Conf {
        public TransactionConfig() {
            super(Map.of());
        }
    }

    @Inject
    UserTransaction transaction;

    @Inject
    Tracer tracer;

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), TransactionConfig.class);
    }

    @Before
    public void setup() {
        exporter.reset();
    }

    @FunctionalInterface
    private interface Work {
        void run() throws Exception;
    }

    /** Runs the work inside a span of its own and returns the rollback events that span got. */
    private List<EventData> rollbackEventsOf(Work work) throws Exception {
        Span request = tracer.spanBuilder("request").startSpan();
        try (Scope ignored = request.makeCurrent()) {
            work.run();
        } finally {
            request.end();
        }
        List<SpanData> spans = new ArrayList<>();
        for (int i = 0; i < 50 && spans.stream().noneMatch(s -> s.getName().equals("request")); i++) {
            spans.addAll(exporter.getSpans());
            Thread.sleep(100);
        }
        assertThat(spans).describedAs("a transaction adds events, not spans").hasSize(1);
        return spans.get(0).getEvents().stream()
                .filter(e -> e.getName().equals("payara.transaction.rollback")).toList();
    }

    @Test
    public void explicitRollbackAddsOneEvent() throws Exception {
        List<EventData> events = rollbackEventsOf(() -> {
            transaction.begin();
            transaction.rollback();
        });
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getAttributes().get(TIMED_OUT)).isFalse();
        assertThat(events.get(0).getAttributes().size()).describedAs("only the timed out flag").isEqualTo(1);
    }

    @Test
    public void successfulCommitAddsNoEvent() throws Exception {
        assertThat(rollbackEventsOf(() -> {
            transaction.begin();
            transaction.commit();
        })).isEmpty();
    }

    @Test
    public void commitThatFailsWithRollbackExceptionAddsOneEvent() throws Exception {
        List<EventData> events = rollbackEventsOf(() -> {
            transaction.begin();
            transaction.setRollbackOnly();
            assertThatThrownBy(transaction::commit).isInstanceOf(RollbackException.class);
        });
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getAttributes().get(TIMED_OUT)).isFalse();
    }

    @Test
    public void timeoutAddsOneEventMarkedTimedOut() throws Exception {
        List<EventData> events = rollbackEventsOf(() -> {
            transaction.setTransactionTimeout(1);
            try {
                transaction.begin();
                Thread.sleep(2500);
                assertThatThrownBy(transaction::commit).isInstanceOf(RollbackException.class);
            } finally {
                transaction.setTransactionTimeout(0);
            }
        });
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getAttributes().get(TIMED_OUT)).isTrue();
    }
}
