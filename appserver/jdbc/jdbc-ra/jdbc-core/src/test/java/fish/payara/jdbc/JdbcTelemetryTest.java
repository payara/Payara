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

package fish.payara.jdbc;

import com.sun.gjc.spi.ManagedConnectionFactoryImpl;
import com.sun.gjc.spi.ManagedConnectionImpl;
import com.sun.gjc.spi.base.ConnectionHolder;
import fish.payara.jdbc.JdbcTelemetry.Target;
import fish.payara.opentracing.InstrumentationConfig;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.internal.api.Globals;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class JdbcTelemetryTest {

    private static final List<String> FORBIDDEN = List.of("db.operation.name", "db.collection.name", "db.query.summary");
    private static final Target FULL = new Target("pool1", "db.host", 5432, "postgresql", "orders");
    private static final Target EMPTY = new Target(null, null, null, null, null);
    /** A sampled remote parent: a trace to join that this test's exporter never sees. */
    private static final SpanContext PARENT = SpanContext.createFromRemoteParent("0af7651916cd43dd8448eb211c80319c",
            "b7ad6b7169203331", TraceFlags.getSampled(), TraceState.getDefault());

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
        JdbcTelemetry.setServiceForTests(null);
        provider.close();
    }

    private static <T> T inTrace(JdbcTelemetry.Call<T> call) throws SQLException {
        try (Scope ignored = Span.wrap(PARENT).makeCurrent()) {
            return call.call();
        }
    }

    private SpanData run(Target t, String q, long batch) throws SQLException {
        JdbcTelemetry.trace(tracer, t, q, batch, () -> 1);
        return only();
    }

    private SpanData only() {
        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertEquals(1, spans.size());
        return spans.get(0);
    }

    private static boolean has(SpanData s, String key) {
        return s.getAttributes().asMap().keySet().stream().anyMatch(k -> k.getKey().equals(key));
    }

    private static String str(SpanData s, String key) {
        return s.getAttributes().get(AttributeKey.stringKey(key));
    }

    @Test
    public void spanNameIsNamespaceElseSystem() throws Exception {
        assertEquals("orders", run(FULL, null, 0).getName());
        exporter.reset();
        assertEquals("postgresql", run(new Target(null, null, null, "postgresql", null), null, 0).getName());
    }

    @Test
    public void kindIsClient() throws Exception {
        assertEquals(SpanKind.CLIENT, run(FULL, null, 0).getKind());
    }

    @Test
    public void attributesPresentWhenKnown() throws Exception {
        SpanData s = run(FULL, "select 1 where x = ?", 0);
        assertEquals("postgresql", str(s, "db.system.name"));
        assertEquals("orders", str(s, "db.namespace"));
        assertEquals("select 1 where x = ?", str(s, "db.query.text"));
        assertEquals("db.host", str(s, "server.address"));
        assertEquals(Long.valueOf(5432), s.getAttributes().get(AttributeKey.longKey("server.port")));
        assertEquals("pool1", str(s, "db.client.connection.pool.name"));
    }

    @Test
    public void attributesOmittedWhenUnknown() throws Exception {
        SpanData s = run(EMPTY, null, 0);
        assertEquals("other_sql", str(s, "db.system.name"));
        assertEquals("other_sql", s.getName());
        for (String k : List.of("db.namespace", "db.query.text", "server.address", "server.port",
                "db.client.connection.pool.name", "db.operation.batch.size")) {
            assertFalse(k, has(s, k));
        }
    }

    @Test
    public void batchSizeOnlyFromTwo() throws Exception {
        for (long n : new long[]{0, 1}) {
            assertFalse(has(run(FULL, null, n), "db.operation.batch.size"));
            exporter.reset();
        }
        for (long n : new long[]{2, 50}) {
            assertEquals(Long.valueOf(n),
                    run(FULL, null, n).getAttributes().get(AttributeKey.longKey("db.operation.batch.size")));
            exporter.reset();
        }
    }

    @Test
    public void nullQueryTextIsNotExported() throws Exception {
        assertFalse(has(run(FULL, null, 0), "db.query.text"));
    }

    @Test
    public void neverEmitsSpecForbiddenKeys() throws Exception {
        JdbcTelemetry.trace(tracer, FULL, "q ?", 5, () -> 1);
        JdbcTelemetry.trace(tracer, EMPTY, null, 0, () -> 1);
        try {
            JdbcTelemetry.trace(tracer, FULL, "q", 0, () -> { throw new SQLException("x", "23505"); });
        } catch (SQLException expected) {
        }
        assertEquals(3, exporter.getFinishedSpanItems().size());
        for (SpanData s : exporter.getFinishedSpanItems()) {
            for (String k : FORBIDDEN) {
                assertFalse(k, has(s, k));
            }
        }
    }

    @Test
    public void sqlExceptionWithStateRecordsAllFields() {
        SQLException e = new SQLException("dup", "23505");
        try {
            JdbcTelemetry.trace(tracer, FULL, null, 0, () -> { throw e; });
            fail();
        } catch (SQLException thrown) {
            assertSame(e, thrown);
        }
        SpanData s = only();
        assertEquals("23505", str(s, "error.type"));
        assertEquals("23505", str(s, "db.response.status_code"));
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
        assertEquals(1, s.getEvents().size());
        assertEquals("exception", s.getEvents().get(0).getName());
    }

    @Test
    public void sqlExceptionWithoutStateUsesClassName() {
        SQLException e = new SQLException("boom");
        try {
            JdbcTelemetry.trace(tracer, FULL, null, 0, () -> { throw e; });
            fail();
        } catch (SQLException thrown) {
            assertSame(e, thrown);
        }
        SpanData s = only();
        assertEquals("java.sql.SQLException", str(s, "error.type"));
        assertFalse(has(s, "db.response.status_code"));
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
    }

    @Test
    public void runtimeExceptionIsRecordedAndRethrown() throws Exception {
        IllegalStateException e = new IllegalStateException("x");
        try {
            JdbcTelemetry.trace(tracer, FULL, null, 0, () -> { throw e; });
            fail();
        } catch (IllegalStateException thrown) {
            assertSame(e, thrown);
        }
        SpanData s = only();
        assertEquals("java.lang.IllegalStateException", str(s, "error.type"));
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
        assertEquals(1, s.getEvents().size());
    }

    @Test
    public void errorIsRecordedAndRethrown() throws Exception {
        AssertionError e = new AssertionError("x");
        try {
            JdbcTelemetry.trace(tracer, FULL, null, 0, () -> { throw e; });
            fail();
        } catch (AssertionError thrown) {
            assertSame(e, thrown);
        }
        SpanData s = only();
        assertEquals("java.lang.AssertionError", str(s, "error.type"));
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
    }

    @Test
    public void returnsTheCallsValue() throws Exception {
        assertEquals("v", JdbcTelemetry.trace(tracer, FULL, null, 0, () -> "v"));
    }

    @Test
    public void spanIsCurrentWhileTheCallRuns() throws Exception {
        Span[] inside = new Span[1];
        JdbcTelemetry.trace(tracer, FULL, null, 0, () -> inside[0] = Span.current());
        assertTrue(inside[0].getSpanContext().isValid());
        assertEquals(only().getSpanContext().getSpanId(), inside[0].getSpanContext().getSpanId());
        assertFalse(Span.current().getSpanContext().isValid());
    }

    @Test
    public void spanIsAChildOfTheAmbientSpan() throws Exception {
        Span parent = tracer.spanBuilder("parent").startSpan();
        try (var ignored = parent.makeCurrent()) {
            JdbcTelemetry.trace(tracer, FULL, null, 0, () -> 1);
        }
        parent.end();
        SpanData child = exporter.getFinishedSpanItems().stream()
                .filter(s -> s.getKind() == SpanKind.CLIENT).findFirst().get();
        assertEquals(parent.getSpanContext().getSpanId(), child.getParentSpanId());
        assertEquals(parent.getSpanContext().getTraceId(), child.getTraceId());
    }

    @Test
    public void dbSystemMapping() {
        String[][] table = {{"H2", "h2database"}, {"PostgreSQL", "postgresql"}, {"MySQL", "mysql"},
            {"MariaDB", "mariadb"}, {"Oracle", "oracle.db"}, {"Microsoft SQL Server", "microsoft.sql_server"},
            {"DB2/LINUXX8664", "ibm.db2"}, {"HSQL Database Engine", "hsqldb"}, {"SQLite", "sqlite"},
            {"Apache Derby", "other_sql"}, {null, "other_sql"}};
        for (String[] row : table) {
            assertEquals(row[0], row[1], JdbcTelemetry.dbSystem(row[0]));
        }
    }

    @Test
    public void executeUsesTargetOfTheConnection() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        inTrace(() -> JdbcTelemetry.execute(ctx, connection("PostgreSQL", "shop"), null, 0, () -> 1));
        SpanData s = only();
        assertEquals("shop", s.getName());
        assertEquals("postgresql", str(s, "db.system.name"));
        assertEquals("shop", str(s, "db.namespace"));
        assertFalse(has(s, "db.client.connection.pool.name"));
        assertFalse(has(s, "server.address"));

        exporter.reset();
        inTrace(() -> JdbcTelemetry.execute(ctx, connection("PostgreSQL", "  "), null, 0, () -> 1));
        s = only();
        assertFalse(has(s, "db.namespace"));
        assertEquals("postgresql", s.getName());
    }

    @Test
    public void connectionMetadataFailureDoesNotStopTheStatementAndIsRecordedOnTheSpan() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        Connection con = mock(Connection.class);
        SQLException broken = new SQLException("connection is half dead", "08003");
        when(con.getMetaData()).thenThrow(broken);

        String result = inTrace(() -> JdbcTelemetry.execute(ctx, con, "select 1", 0, () -> "the statement ran"));

        assertEquals("the statement ran", result);
        SpanData s = only();
        assertEquals("falls back to the generic system and name", "other_sql", s.getName());
        assertEquals("other_sql", str(s, "db.system.name"));
        assertFalse(has(s, "db.namespace"));
        assertEquals("the statement itself did not fail", StatusCode.UNSET, s.getStatus().getStatusCode());
        assertEquals(1, s.getEvents().size());
        assertEquals("exception", s.getEvents().get(0).getName());
        assertEquals(SQLException.class.getName(), s.getEvents().get(0).getAttributes()
                .get(AttributeKey.stringKey("exception.type")));
        assertNull("driver messages are never exported", s.getEvents().get(0).getAttributes()
                .get(AttributeKey.stringKey("exception.message")));
    }

    @Test
    public void catalogFailureAlsoKeepsTheStatementRunning() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        Connection con = connection("PostgreSQL", "shop");
        when(con.getCatalog()).thenThrow(new SQLException("no catalog", "08006"));

        assertEquals(7, (int) inTrace(() -> JdbcTelemetry.execute(ctx, con, "q", 0, () -> 7)));
        SpanData s = only();
        assertEquals(1, s.getEvents().size());
    }

    @Test
    public void aFailingStatementStillReportsItsOwnErrorWhenMetadataAlsoFailed() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        Connection con = mock(Connection.class);
        when(con.getMetaData()).thenThrow(new SQLException("metadata", "08003"));
        SQLException statementFailure = new SQLException("duplicate key", "23505");

        try {
            inTrace(() -> JdbcTelemetry.execute(ctx, con, "q", 0, () -> { throw statementFailure; }));
            fail("expected the statement's exception");
        } catch (SQLException e) {
            assertSame("the statement's own failure, not the metadata one", statementFailure, e);
        }
        SpanData s = only();
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
        assertEquals("23505", str(s, "db.response.status_code"));
        assertEquals("both failures are on the span", 2, s.getEvents().size());
    }

    @Test
    public void noParentMeansInactiveAndServiceIsNeverConsulted() {
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        JdbcTelemetry.setServiceForTests(service);
        assertNull(JdbcTelemetry.active());
        verifyNoInteractions(service);
    }

    @Test
    public void unsampledParentMeansInactiveAndServiceIsNeverConsulted() {
        SpanContext unsampled = SpanContext.createFromRemoteParent(
                "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331",
                TraceFlags.getDefault(), TraceState.getDefault());
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        JdbcTelemetry.setServiceForTests(service);
        try (Scope ignored = Span.wrap(unsampled).makeCurrent()) {
            assertNull(JdbcTelemetry.active());
        }
        verifyNoInteractions(service);
    }

    @Test
    public void noActiveServiceContextMeansInactive() throws Exception {
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        when(service.getCurrentContext()).thenReturn(null);
        JdbcTelemetry.setServiceForTests(service);
        assertNull(inTrace(JdbcTelemetry::active));
    }

    @Test
    public void enabledFalseTurnsSpansOff() throws Exception {
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        when(service.getCurrentContext()).thenReturn(telemetryContext(Map.of(JdbcTelemetry.ENABLED_PROPERTY, "false")));
        JdbcTelemetry.setServiceForTests(service);
        assertNull(inTrace(JdbcTelemetry::active));
    }

    @Test
    public void activeReturnsContextWhenInTraceAndEnabled() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        when(service.getCurrentContext()).thenReturn(ctx);
        JdbcTelemetry.setServiceForTests(service);
        assertSame(ctx, inTrace(JdbcTelemetry::active));
    }

    @Test
    public void queryTextFalseDropsTheQueryTextButKeepsTheSpan() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of(JdbcTelemetry.QUERY_TEXT_PROPERTY, "false"));
        inTrace(() -> JdbcTelemetry.execute(ctx, connection("H2", "db"), "select ?", 0, () -> 1));
        SpanData s = only();
        assertFalse(has(s, "db.query.text"));
        assertEquals("h2database", str(s, "db.system.name"));
    }

    @Test
    public void switchesDefaultToOnWhenTheConfigHasNoValue() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of("unrelated", "false"));
        inTrace(() -> JdbcTelemetry.execute(ctx, connection("H2", "db"), "select ?", 0, () -> 1));
        assertEquals("select ?", str(only(), "db.query.text"));
    }

    @Test
    public void targetIsComputedOncePerPoolAndReused() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder con = pooledConnection("PostgreSQL", "shop");
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));

        verify(physical(con), times(1)).getMetaData();
        verify(physical(con), times(1)).getCatalog();
        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertEquals(2, spans.size());
        for (SpanData s : spans) {
            assertEquals("shop", s.getName());
            assertEquals("postgresql", str(s, "db.system.name"));
            assertEquals("pool1", str(s, "db.client.connection.pool.name"));
            assertEquals("db.host", str(s, "server.address"));
            assertEquals(Long.valueOf(5432), s.getAttributes().get(AttributeKey.longKey("server.port")));
        }
    }

    @Test
    public void aFailedFirstLookupIsNotCachedAndIsRetried() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder con = pooledConnection("PostgreSQL", "shop");
        Connection physical = physical(con);
        DatabaseMetaData md = physical.getMetaData();
        when(physical.getMetaData()).thenThrow(new SQLException("down", "08003")).thenReturn(md);

        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        SpanData first = only();
        assertEquals("other_sql", first.getName());
        assertEquals("pool facts are known without asking the database",
                "pool1", str(first, "db.client.connection.pool.name"));
        assertEquals(1, first.getEvents().size());

        exporter.reset();
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        assertEquals("shop", only().getName());
    }

    @Test
    public void aDissociatedConnectionStillRunsTheStatement() throws Exception {
        // lazy connection association clears the managed connection while statements can still be used
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder con = pooledConnection("PostgreSQL", "shop");
        when(con.getManagedConnection()).thenReturn(null);
        // a real ConnectionHolder has no connection left to ask: getMetaData() and getCatalog() throw
        // NullPointerException, not SQLException
        doThrow(new NullPointerException()).when(con).getMetaData();
        doThrow(new NullPointerException()).when(con).getCatalog();

        assertEquals("ran", inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> "ran")));
        SpanData s = only();
        assertEquals("other_sql", s.getName());
        assertFalse(has(s, "db.client.connection.pool.name"));
        assertEquals("nothing to ask, so nothing failed", 0, s.getEvents().size());
    }

    @Test
    public void aStatementCachedFromAClosedHandleStillGetsItsFacts() throws Exception {
        // a cached prepared statement keeps the handle of the borrower that prepared it; that handle is closed
        // when a later borrower runs the statement, so the facts must come from the physical connection
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder closedHandle = pooledConnection("PostgreSQL", "shop");

        assertEquals("ran", inTrace(() -> JdbcTelemetry.execute(ctx, closedHandle, null, 0, () -> "ran")));
        SpanData s = only();
        assertEquals("shop", s.getName());
        assertEquals("postgresql", str(s, "db.system.name"));
        assertEquals("no spurious exception event", 0, s.getEvents().size());
        verify(closedHandle, never()).getMetaData();
        verify(closedHandle, never()).getCatalog();
    }

    @Test
    public void withoutAnOpenPhysicalConnectionThePoolFactsStillShowAndNothingIsCached() throws Exception {
        // pooled/XA connections close the physical connection between transactions
        TelemetryContext ctx = telemetryContext(Map.of());
        ManagedConnectionFactoryImpl pool = factory("db.host", "5432");
        ConnectionHolder con = pooledConnection(pool, "PostgreSQL", "shop", null);
        Connection open = physical(con);
        ManagedConnectionImpl mc = con.getManagedConnection();
        when(mc.getTelemetryConnection()).thenReturn(null);

        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        SpanData closed = only();
        assertEquals("pool1", str(closed, "db.client.connection.pool.name"));
        assertEquals(0, closed.getEvents().size());
        assertNull(mc.getTelemetryTarget());
        verify(pool, never()).setTelemetryTarget(any());

        when(mc.getTelemetryConnection()).thenReturn(open);
        exporter.reset();
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        assertEquals("shop", only().getName());
    }

    @Test
    public void aTransientCatalogFailureIsNotRememberedAndIsAskedAgain() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder con = pooledConnection("PostgreSQL", "unused");
        when(physical(con).getCatalog()).thenThrow(new SQLException("timeout", "08S01")).thenReturn("shop");

        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        SpanData first = only();
        assertEquals(1, first.getEvents().size());
        assertFalse(has(first, "db.namespace"));
        assertNull("not remembered", con.getManagedConnection().getTelemetryTarget());

        exporter.reset();
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        SpanData second = only();
        assertEquals("shop", second.getName());
        assertEquals(0, second.getEvents().size());
    }

    @Test
    public void readingTheSwitchesWithAJdbcStatementDoesNotRecurse() throws Exception {
        // a JDBC-backed ConfigSource runs a statement while the switches are read; that statement must run
        // untraced instead of reading the switches again, and again
        AtomicInteger configSourceActiveChecks = new AtomicInteger();
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        TelemetryContext ctx = telemetryContext(Map.of());
        when(service.getCurrentContext()).thenAnswer(i -> {
            assertNull("nested JDBC statement during switch lookup must not be traced", JdbcTelemetry.active());
            configSourceActiveChecks.incrementAndGet();
            return ctx;
        });
        JdbcTelemetry.setServiceForTests(service);

        TelemetryContext active = inTrace(JdbcTelemetry::active);
        assertSame(ctx, active);
        assertEquals(1, configSourceActiveChecks.get());

        // the guard is released afterwards
        assertSame(ctx, inTrace(JdbcTelemetry::active));
        assertEquals(2, configSourceActiveChecks.get());
    }

    @Test
    public void theGuardIsReleasedWhenReadingTheSwitchesFails() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TelemetryContext ctx = telemetryContext(Map.of());
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        when(service.getCurrentContext()).thenAnswer(i -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("config unavailable");
            }
            return ctx;
        });
        JdbcTelemetry.setServiceForTests(service);
        try {
            inTrace(JdbcTelemetry::active);
            fail("the failure is not swallowed");
        } catch (IllegalStateException expected) {
        }
        assertSame("traced again after the failure", ctx, inTrace(JdbcTelemetry::active));
    }

    @Test
    public void serverServicesAreLookedUpAgainForANewServiceLocator() {
        ServiceLocator first = locator("first");
        ServiceLocator second = locator("second");
        try (MockedStatic<Globals> globals = mockStatic(Globals.class)) {
            globals.when(Globals::getDefaultHabitat).thenReturn(first);
            assertNotNull(JdbcTelemetry.serverContext());
            assertNotNull(JdbcTelemetry.serverContext());
            verify(first, times(1)).getService(OpenTelemetryService.class);

            globals.when(Globals::getDefaultHabitat).thenReturn(second);
            assertNotNull(JdbcTelemetry.serverContext());
            verify(second, times(1)).getService(OpenTelemetryService.class);

            globals.when(Globals::getDefaultHabitat).thenReturn(null);
            assertNull(JdbcTelemetry.serverContext());
        }
    }

    private ServiceLocator locator(String name) {
        ServiceLocator locator = mock(ServiceLocator.class, name);
        OpenTelemetryService service = mock(OpenTelemetryService.class);
        when(service.getCurrentContext()).thenReturn(telemetryContext(Map.of()));
        when(locator.getService(OpenTelemetryService.class)).thenReturn(service);
        return locator;
    }

    @Test
    public void portsOutsideTheValidRangeAreIgnoredAndOracleAcceptsBracketedIpv6() throws Exception {
        String[][] table = {
            {"jdbc:postgresql://db:0/app", "db", null},
            {"jdbc:postgresql://db:1/app", "db", "1"},
            {"jdbc:postgresql://db:65535/app", "db", "65535"},
            {"jdbc:postgresql://db:65536/app", "db", null},
            {"jdbc:postgresql://db:99999/app", "db", null},
            {"jdbc:oracle:thin:@[::1]:1521:ORCL", "::1", "1521"},
            {"jdbc:oracle:thin:@//[fe80::1]:1521/svc", "fe80::1", "1521"},
            {"jdbc:oracle:thin:@ora.example:70000:ORCL", "ora.example", null},
        };
        TelemetryContext ctx = telemetryContext(Map.of());
        for (String[] row : table) {
            exporter.reset();
            ConnectionHolder con = pooledConnection(factory(null, null), "PostgreSQL", null, row[0]);
            inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
            SpanData s = only();
            assertEquals(row[0], row[1], str(s, "server.address"));
            assertEquals(row[0], row[2] == null ? null : Long.valueOf(row[2]),
                    s.getAttributes().get(AttributeKey.longKey("server.port")));
        }
    }

    @Test
    public void aCatalogTheDriverCannotReportIsAskedForOnlyOnce() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder con = pooledConnection("PostgreSQL", "unused");
        when(physical(con).getCatalog()).thenThrow(new java.sql.SQLFeatureNotSupportedException("no catalogs"));

        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        assertEquals("the first span carries the failure", 1, only().getEvents().size());

        exporter.reset();
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        SpanData second = only();
        assertEquals("later spans are clean", 0, second.getEvents().size());
        assertEquals("postgresql", second.getName());
        assertFalse(has(second, "db.namespace"));
        verify(physical(con), times(1)).getCatalog();
    }

    @Test
    public void theNamespaceBelongsToEachPhysicalConnectionNotThePool() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ManagedConnectionFactoryImpl pool = factory("db.host", "5432");
        ConnectionHolder sales = pooledConnection(pool, "Microsoft SQL Server", "sales", null);
        ConnectionHolder hr = pooledConnection(pool, "Microsoft SQL Server", "hr", null);

        inTrace(() -> JdbcTelemetry.execute(ctx, sales, null, 0, () -> 1));
        inTrace(() -> JdbcTelemetry.execute(ctx, hr, null, 0, () -> 1));

        assertEquals(List.of("sales", "hr"), exporter.getFinishedSpanItems().stream().map(SpanData::getName).toList());
        verify(physical(hr), never()).getMetaData(); // the pool facts were cached from the first connection
    }

    @Test
    public void aForgottenNamespaceIsLookedUpAgain() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder con = pooledConnection("PostgreSQL", "before");
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));

        when(physical(con).getCatalog()).thenReturn("after");
        con.getManagedConnection().setTelemetryTarget(null); // what ConnectionHolder.setCatalog does
        exporter.reset();
        inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
        assertEquals("after", only().getName());
    }

    @Test
    public void serverAddressAndPortComeFromTheUrlWhenThePoolHasNoServerProperties() throws Exception {
        String[][] table = {
            {"jdbc:postgresql://db.prod:5432/app", "db.prod", "5432"},
            {"jdbc:postgresql://db.prod/app", "db.prod", null},
            {"jdbc:postgresql://h1:5433,h2:5434/app", "h1", "5433"},
            {"jdbc:mysql://scott:tiger@mysql.example:3306/shop", null, null},
            {"jdbc:mysql://scott:p@ss@mysql.example:3306/shop", null, null},
            {"jdbc:postgresql://scott@db.prod:5432/app", null, null},
            {"jdbc:postgresql://db.prod:5432/app?user=scott&password=tiger", "db.prod", "5432"},
            {"jdbc:sqlserver://mssql.example:1433;user=scott;password=tiger", "mssql.example", "1433"},
            {"jdbc:sqlserver://mssql.example:1433;databaseName=x", "mssql.example", "1433"},
            {"jdbc:h2:tcp://localhost:9092/~/test", "localhost", "9092"},
            {"jdbc:db2://db2.example:50000/SAMPLE", "db2.example", "50000"},
            {"jdbc:postgresql://[::1]:5432/app", "::1", "5432"},
            {"jdbc:oracle:thin:@ora.example:1521:ORCL", "ora.example", "1521"},
            {"jdbc:oracle:thin:@//ora.example:1521/svc", "ora.example", "1521"},
            {"jdbc:oracle:thin:scott/tiger@ora.example:1521:ORCL", null, null},
            {"jdbc:oracle:thin:scott/ti@ger@ora.example:1521:ORCL", null, null},
            {"jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(HOST=x)(PORT=1)))", null, null},
            {"jdbc:h2:mem:test", null, null},
            {"jdbc:example://db%2Fprod!x:5432/app", null, null},
        };
        TelemetryContext ctx = telemetryContext(Map.of());
        for (String[] row : table) {
            exporter.reset();
            ConnectionHolder con = pooledConnection(factory(null, null), "PostgreSQL", null, row[0]);
            inTrace(() -> JdbcTelemetry.execute(ctx, con, null, 0, () -> 1));
            SpanData s = only();
            assertEquals(row[0], row[1], str(s, "server.address"));
            assertEquals(row[0], row[2] == null ? null : Long.valueOf(row[2]),
                    s.getAttributes().get(AttributeKey.longKey("server.port")));
        }
    }

    @Test
    public void aDriverMessageQuotingDataIsNeverExported() throws Exception {
        String secret = "alice@example.com";
        SQLException duplicate = new SQLException("Duplicate entry '" + secret + "' for key 'email'", "23000");
        try {
            JdbcTelemetry.trace(tracer, FULL, "insert into users values (?)", 0, () -> { throw duplicate; });
            fail("expected the statement's exception");
        } catch (SQLException e) {
            assertSame("the application still gets the full exception", duplicate, e);
        }
        SpanData s = only();
        assertEquals("23000", str(s, "error.type"));
        List<Object> exported = new java.util.ArrayList<>(s.getAttributes().asMap().values());
        s.getEvents().forEach(event -> exported.addAll(event.getAttributes().asMap().values()));
        assertTrue(exported.toString(), exported.stream().noneMatch(v -> String.valueOf(v).contains(secret)));
        assertEquals(SQLException.class.getName(),
                s.getEvents().get(0).getAttributes().get(AttributeKey.stringKey("exception.type")));
    }

    @Test
    public void poolPropertiesWinAndAUrlPortIsNotMixedWithAnotherHost() throws Exception {
        TelemetryContext ctx = telemetryContext(Map.of());
        ConnectionHolder configuredCon = pooledConnection(factory("db.host", "6000"), "PostgreSQL", null,
                "jdbc:postgresql://other:5432/app");
        inTrace(() -> JdbcTelemetry.execute(ctx, configuredCon, null, 0, () -> 1));
        SpanData configured = only();
        assertEquals("db.host", str(configured, "server.address"));
        assertEquals(Long.valueOf(6000), configured.getAttributes().get(AttributeKey.longKey("server.port")));

        exporter.reset();
        ConnectionHolder otherHostCon = pooledConnection(factory("db.host", null), "PostgreSQL", null,
                "jdbc:postgresql://other:5432/app");
        inTrace(() -> JdbcTelemetry.execute(ctx, otherHostCon, null, 0, () -> 1));
        SpanData otherHost = only();
        assertEquals("db.host", str(otherHost, "server.address"));
        assertNull("5432 belongs to 'other', not to db.host",
                otherHost.getAttributes().get(AttributeKey.longKey("server.port")));
    }

    private TelemetryContext telemetryContext(Map<String, String> properties) {
        InstrumentationConfig config = new InstrumentationConfig(properties);
        return new TelemetryContext() {
            @Override
            public Tracer tracer() {
                return tracer;
            }

            @Override
            public Meter meter() {
                return OpenTelemetry.noop().getMeter("test");
            }

            @Override
            public OpenTelemetry sdk() {
                return OpenTelemetry.noop();
            }

            @Override
            public InstrumentationConfig config() {
                return config;
            }
        };
    }

    /** A connection whose managed connection factory caches the target the way the real one does. */
    private static ConnectionHolder pooledConnection(String product, String catalog) throws SQLException {
        return pooledConnection(factory("db.host", "5432"), product, catalog, null);
    }

    /** A managed connection factory that caches the pool's target the way the real one does. */
    private static ManagedConnectionFactoryImpl factory(String serverName, String portNumber) {
        ManagedConnectionFactoryImpl mcf = mock(ManagedConnectionFactoryImpl.class);
        when(mcf.getPoolName()).thenReturn("pool1");
        when(mcf.getServerName()).thenReturn(serverName);
        when(mcf.getPortNumber()).thenReturn(portNumber);
        AtomicReference<Target> cache = new AtomicReference<>();
        when(mcf.getTelemetryTarget()).thenAnswer(i -> cache.get());
        doAnswer(i -> {
            cache.set(i.getArgument(0));
            return null;
        }).when(mcf).setTelemetryTarget(any());
        return mcf;
    }

    private static ConnectionHolder pooledConnection(ManagedConnectionFactoryImpl mcf, String product, String catalog,
            String url) throws SQLException {
        ManagedConnectionImpl mc = mock(ManagedConnectionImpl.class);
        when(mc.getManagedConnectionFactory()).thenReturn(mcf);
        AtomicReference<Target> targetCache = new AtomicReference<>();
        when(mc.getTelemetryTarget()).thenAnswer(i -> targetCache.get());
        doAnswer(i -> {
            targetCache.set(i.getArgument(0));
            return null;
        }).when(mc).setTelemetryTarget(any());
        // The facts come from the physical connection. The handle is what a cached statement may still hold from an
        // earlier borrower: closed, so asking it anything fails.
        Connection physical = connection(product, catalog);
        when(physical.getMetaData().getURL()).thenReturn(url);
        clearInvocations(physical, physical.getMetaData()); // stubbing is not a use
        when(mc.getTelemetryConnection()).thenReturn(physical);
        ConnectionHolder con = mock(ConnectionHolder.class);
        when(con.getManagedConnection()).thenReturn(mc);
        when(con.getMetaData()).thenThrow(new SQLException("Connection closed"));
        when(con.getCatalog()).thenThrow(new SQLException("Connection closed"));
        return con;
    }

    /** The physical connection behind a handle made by {@code pooledConnection}. */
    private static Connection physical(ConnectionHolder holder) {
        return holder.getManagedConnection().getTelemetryConnection();
    }

    private static Connection connection(String product, String catalog) throws SQLException {
        Connection con = mock(Connection.class);
        DatabaseMetaData md = mock(DatabaseMetaData.class);
        when(md.getDatabaseProductName()).thenReturn(product);
        when(con.getMetaData()).thenReturn(md);
        when(con.getCatalog()).thenReturn(catalog);
        return con;
    }
}
