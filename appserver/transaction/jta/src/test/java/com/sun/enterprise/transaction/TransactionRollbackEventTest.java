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

package com.sun.enterprise.transaction;

import com.sun.enterprise.transaction.api.JavaEETransactionManager;
import com.sun.enterprise.transaction.spi.JavaEETransactionManagerDelegate;
import fish.payara.opentracing.InstrumentationAttributes;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import com.sun.enterprise.transaction.api.JavaEETransaction;
import com.sun.enterprise.transaction.spi.TransactionInternal;
import jakarta.transaction.HeuristicMixedException;
import jakarta.transaction.HeuristicRollbackException;
import jakarta.transaction.RollbackException;
import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** One {@code payara.transaction.rollback} event on the current span when a transaction ends rolled back. */
public class TransactionRollbackEventTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private Span request;
    private Scope scope;
    private JavaEETransactionManager tm;

    @Before
    public void setUp() throws Exception {
        exporter = InMemorySpanExporter.create();
        provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        Tracer tracer = provider.get("test");
        request = tracer.spanBuilder("request").startSpan();
        scope = request.makeCurrent();

        tm = new JavaEETransactionManagerSimplified();
        JavaEETransactionManagerDelegate delegate = new JavaEETransactionManagerSimplifiedDelegate();
        tm.setDelegate(delegate);
        delegate.setTransactionManager(tm);
    }

    @After
    public void tearDown() {
        scope.close();
        provider.close();
    }

    /** The events of the request span, which is where the transaction events must be. */
    private List<EventData> events() {
        scope.close();
        request.end();
        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertEquals("the transaction adds events, not spans", 1, spans.size());
        return spans.get(0).getEvents();
    }

    private static boolean timedOut(EventData event) {
        return event.getAttributes().get(InstrumentationAttributes.TRANSACTION_TIMED_OUT);
    }

    @Test
    public void explicitRollbackAddsOneEvent() throws Exception {
        tm.begin();
        tm.rollback();

        List<EventData> events = events();
        assertEquals(1, events.size());
        assertEquals("payara.transaction.rollback", events.get(0).getName());
        assertFalse(timedOut(events.get(0)));
    }

    @Test
    public void successfulCommitAddsNoEvent() throws Exception {
        tm.begin();
        tm.commit();

        assertTrue(events().isEmpty());
    }

    @Test
    public void commitThatFailsWithRollbackExceptionAddsOneEvent() throws Exception {
        tm.begin();
        tm.setRollbackOnly();
        assertThrows(RollbackException.class, () -> tm.commit());

        List<EventData> events = events();
        assertEquals("the failing commit is the interesting case", 1, events.size());
        assertFalse(timedOut(events.get(0)));
    }

    @Test
    public void timeoutAddsOneEventMarkedTimedOut() throws Exception {
        tm.begin();
        // what the scheduled timeout does when it fires
        ((JavaEETransactionImpl) tm.getTransaction()).run();
        assertThrows(RollbackException.class, () -> tm.commit());

        List<EventData> events = events();
        assertEquals(1, events.size());
        assertTrue(timedOut(events.get(0)));
    }

    @Test
    public void onlyTheTimedOutFlagIsExported() throws Exception {
        tm.begin();
        tm.rollback();

        EventData event = events().get(0);
        assertEquals("no transaction id, status number or timeout", 1, event.getAttributes().size());
        assertEquals(List.of(AttributeKey.booleanKey("payara.transaction.timed_out")),
                List.copyOf(event.getAttributes().asMap().keySet()));
    }

    @Test
    public void callsWithoutATransactionAddNoEvent() {
        assertThrows(IllegalStateException.class, () -> tm.commit());
        assertThrows(IllegalStateException.class, () -> tm.rollback());

        assertTrue(events().isEmpty());
    }

    @Test
    public void noRecordingSpanMeansNoEventAndTheTransactionStillEnds() throws Exception {
        scope.close();
        request.end();
        tm.begin();
        tm.rollback();

        assertEquals("only the already ended request span", 1, exporter.getFinishedSpanItems().size());
        assertTrue(exporter.getFinishedSpanItems().get(0).getEvents().isEmpty());
        assertEquals("the transaction really ended", jakarta.transaction.Status.STATUS_NO_TRANSACTION, tm.getStatus());
    }

    private List<EventData> eventsFor(int status, boolean rolledBack) throws Exception {
        JavaEETransaction tx = mock(JavaEETransaction.class);
        when(tx.getStatus()).thenReturn(status);
        ((JavaEETransactionManagerSimplified) tm).recordRollback(tx, rolledBack);
        return events();
    }

    @Test
    public void theFinalStatusDecidesWhenTheCallShowedNoOutcome() throws Exception {
        assertEquals("rolled back", 1, eventsFor(Status.STATUS_ROLLEDBACK, false).size());
    }

    @Test
    public void aTransactionStillRollingBackCountsAsRolledBack() throws Exception {
        assertEquals(1, eventsFor(Status.STATUS_ROLLING_BACK, false).size());
    }

    @Test
    public void committedAndUnknownStatusesAreNotRollbacks() throws Exception {
        for (int status : new int[]{Status.STATUS_COMMITTED, Status.STATUS_COMMITTING, Status.STATUS_NO_TRANSACTION,
                Status.STATUS_UNKNOWN, Status.STATUS_ACTIVE, Status.STATUS_PREPARED, Status.STATUS_PREPARING,
                Status.STATUS_MARKED_ROLLBACK}) {
            tearDown(); // a fresh provider, span and scope per status
            setUp();
            assertTrue("status " + status, eventsFor(status, false).isEmpty());
        }
    }

    @Test
    public void aCallThatShowedTheOutcomeNeedsNoStatus() throws Exception {
        // a completed XA transaction typically reports NO_TRANSACTION
        assertEquals(1, eventsFor(Status.STATUS_NO_TRANSACTION, true).size());
    }

    @Test
    public void anUnreadableStatusAddsNoEventAndThrowsNothing() throws Exception {
        JavaEETransaction tx = mock(JavaEETransaction.class);
        when(tx.getStatus()).thenThrow(new SystemException("status unavailable"));
        ((JavaEETransactionManagerSimplified) tm).recordRollback(tx, false);

        assertTrue(events().isEmpty());
    }

    @Test
    public void aCommitThatSucceededNeverReadsTheStatus() throws Exception {
        // for an XA transaction the status of a finished transaction is read from the coordinator, which is wasted work
        JavaEETransaction tx = mock(JavaEETransaction.class);
        when(tx.isLocalTx()).thenReturn(true);
        ((JavaEETransactionManagerSimplified) tm).setCurrentTransaction(tx);

        tm.commit();

        verify(tx, never()).getStatus();
        assertTrue(events().isEmpty());
    }

    // ---- global (XA) transactions: a finished one reports NO_TRANSACTION, so the outcome of the call decides ----

    @FunctionalInterface
    private interface DistributedCommit {
        void run() throws RollbackException, HeuristicMixedException, HeuristicRollbackException, SystemException;
    }

    /** Makes the current transaction a global one that ends the way the arguments say. */
    private void globalTransaction(DistributedCommit commit) throws Exception {
        TransactionInternal jtsTx = mock(TransactionInternal.class);
        when(jtsTx.getStatus()).thenReturn(Status.STATUS_NO_TRANSACTION);
        JavaEETransactionManagerSimplifiedDelegate delegate = new JavaEETransactionManagerSimplifiedDelegate() {
            @Override
            public int getOrder() {
                return Integer.MAX_VALUE; // the manager only takes a delegate of a higher order than the one it has
            }

            @Override
            public void commitDistributedTransaction() throws RollbackException, HeuristicMixedException,
                    HeuristicRollbackException, SystemException {
                commit.run();
            }

            @Override
            public void rollbackDistributedTransaction() {
            }
        };
        tm.setDelegate(delegate);
        delegate.setTransactionManager(tm);
        ((JavaEETransactionManagerSimplified) tm).setCurrentTransaction(new JavaEETransactionImpl(jtsTx, tm));
    }

    @Test
    public void globalCommitThatFailsWithRollbackExceptionAddsOneEvent() throws Exception {
        globalTransaction(() -> {
            throw new RollbackException("rolled back");
        });
        assertThrows(RollbackException.class, () -> tm.commit());

        assertEquals(1, events().size());
    }

    @Test
    public void globalCommitThatFailsWithHeuristicRollbackExceptionAddsOneEvent() throws Exception {
        globalTransaction(() -> {
            throw new HeuristicRollbackException("heuristically rolled back");
        });
        assertThrows(HeuristicRollbackException.class, () -> tm.commit());

        assertEquals(1, events().size());
    }

    @Test
    public void globalCommitThatFailsWithHeuristicMixedExceptionAddsNoEvent() throws Exception {
        // partly committed: not a rollback (the monitoring code also counts it as a commit)
        globalTransaction(() -> {
            throw new HeuristicMixedException("mixed");
        });
        assertThrows(HeuristicMixedException.class, () -> tm.commit());

        assertTrue(events().isEmpty());
    }

    @Test
    public void globalCommitThatSucceedsAddsNoEvent() throws Exception {
        globalTransaction(() -> {
        });
        tm.commit();

        assertTrue(events().isEmpty());
    }

    @Test
    public void globalRollbackAddsOneEvent() throws Exception {
        globalTransaction(() -> {
        });
        tm.rollback();

        assertEquals(1, events().size());
    }

    @Test
    public void theTransactionIsClearedFromTheThreadAfterAGlobalRollback() throws Exception {
        globalTransaction(() -> {
        });
        tm.rollback();

        assertEquals(Status.STATUS_NO_TRANSACTION, tm.getStatus());
    }
}
