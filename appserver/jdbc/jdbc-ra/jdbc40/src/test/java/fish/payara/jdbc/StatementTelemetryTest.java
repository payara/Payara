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
import com.sun.gjc.spi.jdbc40.CallableStatementWrapper40;
import com.sun.gjc.spi.jdbc40.ConnectionWrapper40;
import com.sun.gjc.spi.jdbc40.PreparedStatementWrapper40;
import com.sun.gjc.spi.jdbc40.ResultSetWrapper40;
import com.sun.gjc.spi.jdbc40.StatementWrapper40;
import fish.payara.opentracing.InstrumentationConfig;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Exercises the statement wrappers against an in-memory H2 database. */
public class StatementTelemetryTest {

    private static final String SECRET = "SECRET-VALUE-123";
    private static final String SELECT = "select id, name from t where name = ?";

    private InMemorySpanExporter exporter;
    private SdkTracerProvider provider;
    private OpenTelemetryService otelService;
    private Connection real;
    private ConnectionHolder holder;
    /** Statements only get a span inside a trace; this sampled remote parent is never exported. */
    private Scope parent;

    @Before
    public void setUp() throws Exception {
        exporter = InMemorySpanExporter.create();
        provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        Tracer testTracer = provider.get("test");
        InstrumentationConfig testConfig = new InstrumentationConfig(java.util.Map.of());
        TelemetryContext testContext = new TelemetryContext() {
            @Override
            public Tracer tracer() {
                return testTracer;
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
                return testConfig;
            }
        };
        otelService = mock(OpenTelemetryService.class);
        when(otelService.getCurrentContext()).thenReturn(testContext);
        JdbcTelemetry.setServiceForTests(otelService);

        real = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (Statement s = real.createStatement()) {
            s.execute("create table t (id int primary key, name varchar(100))");
            s.execute("insert into t values (1, 'a'), (2, 'b')");
        }
        ManagedConnectionImpl mc = mock(ManagedConnectionImpl.class);
        when(mc.getLeakDetector()).thenReturn(null);
        ManagedConnectionFactoryImpl mcf = mock(ManagedConnectionFactoryImpl.class);
        when(mcf.getPoolName()).thenReturn("testPool");
        when(mcf.getServerName()).thenReturn("dbhost");
        when(mcf.getPortNumber()).thenReturn("9092");
        when(mc.getManagedConnectionFactory()).thenReturn(mcf);
        when(mc.getTelemetryConnection()).thenReturn(real);
        holder = mock(ConnectionHolder.class);
        when(holder.getManagedConnection()).thenReturn(mc);
        when(holder.getMetaData()).thenAnswer(i -> real.getMetaData());
        when(holder.getCatalog()).thenAnswer(i -> real.getCatalog());
        exporter.reset();
        parent = Span.wrap(SpanContext.createFromRemoteParent("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331",
                TraceFlags.getSampled(), TraceState.getDefault())).makeCurrent();
    }

    @After
    public void tearDown() throws Exception {
        parent.close();
        JdbcTelemetry.setServiceForTests(null);
        provider.close();
        real.close();
    }

    private PreparedStatementWrapper40 prepared(String sql) throws SQLException {
        return new PreparedStatementWrapper40(holder, real.prepareStatement(sql), false, sql);
    }

    private StatementWrapper40 plain() throws SQLException {
        return new StatementWrapper40(holder, real.createStatement());
    }

    private SpanData only() {
        List<SpanData> spans = exporter.getFinishedSpanItems();
        assertEquals(spans.toString(), 1, spans.size());
        return spans.get(0);
    }

    private static Long batch(SpanData s) {
        return s.getAttributes().get(AttributeKey.longKey("db.operation.batch.size"));
    }

    private static String str(SpanData s, String key) {
        return s.getAttributes().get(AttributeKey.stringKey(key));
    }

    @Test
    public void preparedExecuteQueryIsOneClientSpanWithQueryTextAndNoParameterValues() throws Exception {
        PreparedStatementWrapper40 ps = prepared(SELECT);
        ps.setString(1, SECRET);
        ps.executeQuery().close();
        SpanData s = only();
        assertEquals(SpanKind.CLIENT, s.getKind());
        assertEquals(SELECT, str(s, "db.query.text"));
        assertEquals("h2database", str(s, "db.system.name"));
        assertEquals("testPool", str(s, "db.client.connection.pool.name"));
        assertEquals("dbhost", str(s, "server.address"));
        s.getAttributes().forEach((k, v) -> assertFalse(k.getKey(), String.valueOf(v).contains(SECRET)));
        s.getEvents().forEach(e -> assertFalse(e.toString().contains(SECRET)));
        assertFalse(s.toString().contains(SECRET));
    }

    @Test
    public void plainStatementExecuteQueryExportsNoQueryText() throws Exception {
        plain().executeQuery("select * from t where name = '" + SECRET + "'").close();
        SpanData s = only();
        assertNull(str(s, "db.query.text"));
        assertFalse(s.toString().contains(SECRET));
    }

    @Test
    public void settersCloseGettersAndAddBatchProduceNoSpan() throws Exception {
        PreparedStatementWrapper40 ps = prepared("insert into t values (?, ?)");
        ps.setInt(1, 10);
        ps.setString(2, "x");
        ps.clearParameters();
        ps.getMetaData();
        ps.setInt(1, 10);
        ps.setString(2, "x");
        ps.addBatch();
        ps.close();
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void batchOfThreeHasBatchSizeThreeAndCounterResets() throws Exception {
        PreparedStatementWrapper40 ps = prepared("insert into t values (?, ?)");
        addRows(ps, 10, 3);
        ps.executeBatch();
        assertEquals(Long.valueOf(3), batch(only()));

        exporter.reset();
        addRows(ps, 20, 2);
        ps.executeBatch();
        assertEquals(Long.valueOf(2), batch(only()));

        exporter.reset();
        addRows(ps, 30, 1);
        ps.executeBatch();
        assertNull(batch(only()));
    }

    @Test
    public void clearBatchResetsTheCounter() throws Exception {
        PreparedStatementWrapper40 ps = prepared("insert into t values (?, ?)");
        addRows(ps, 10, 3);
        ps.clearBatch();
        addRows(ps, 20, 2);
        ps.executeBatch();
        assertEquals(Long.valueOf(2), batch(only()));
    }

    @Test
    public void plainStatementBatchIsCountedAndExportsNoQueryText() throws Exception {
        StatementWrapper40 st = plain();
        st.addBatch("insert into t values (40, 'a')");
        st.addBatch("insert into t values (41, 'b')");
        st.addBatch("insert into t values (42, 'c')");
        st.executeBatch();

        SpanData span = only();
        assertEquals(Long.valueOf(3), batch(span));
        assertNull("plain Statement text is never exported", str(span, "db.query.text"));

        exporter.reset();
        st.addBatch("insert into t values (50, 'd')");
        st.executeBatch();
        assertNull("a single batched command is not a batch", batch(only()));
    }

    @Test
    public void cachedStatementDoesNotLeakAnUnexecutedBatchCountToTheNextBorrower() throws Exception {
        String sql = "insert into t values (?, ?)";
        PreparedStatementWrapper40 ps = new PreparedStatementWrapper40(holder, real.prepareStatement(sql), true, sql);
        addRows(ps, 10, 2);
        ps.close(); // returns the statement to the cache without ever executing the batch

        addRows(ps, 20, 1);
        ps.executeBatch();

        assertNull("the new borrower batched one command; the two from before the close are not its batch", batch(only()));
    }

    private static void addRows(PreparedStatementWrapper40 ps, int firstId, int n) throws SQLException {
        for (int i = 0; i < n; i++) {
            ps.setInt(1, firstId + i);
            ps.setString(2, "n" + i);
            ps.addBatch();
        }
    }

    @Test
    public void executeUpdateAndExecuteAreSpansToo() throws Exception {
        PreparedStatementWrapper40 ps = prepared("update t set name = ? where id = 1");
        ps.setString(1, "z");
        assertEquals(1, ps.executeUpdate());
        assertEquals("update t set name = ? where id = 1", str(only(), "db.query.text"));
        exporter.reset();
        assertFalse(ps.execute());
        assertEquals(1, exporter.getFinishedSpanItems().size());
        exporter.reset();

        StatementWrapper40 st = plain();
        assertEquals(1, st.executeUpdate("update t set name = 'q' where id = 2"));
        assertNull(str(only(), "db.query.text"));
        exporter.reset();
        assertTrue(st.execute("select * from t"));
        assertEquals(1, exporter.getFinishedSpanItems().size());
        assertNull(str(only(), "db.query.text"));
    }

    @Test
    public void callableStatementExecutionsAreSpansWithTheCallText() throws Exception {
        String sql = "call abs(-5)";
        CallableStatementWrapper40 cs = new CallableStatementWrapper40(holder, real.prepareCall(sql), false, sql);

        try (ResultSet rs = cs.executeQuery()) {
            assertTrue(rs.next());
        }
        assertEquals(sql, str(only(), "db.query.text"));
        exporter.reset();

        assertTrue(cs.execute());
        assertEquals(sql, str(only(), "db.query.text"));
        exporter.reset();

        String update = "update t set name = ? where id = 1";
        CallableStatementWrapper40 us = new CallableStatementWrapper40(holder, real.prepareCall(update), false, update);
        us.setString(1, SECRET);
        assertEquals(1, us.executeUpdate());
        SpanData s = only();
        assertEquals(update, str(s, "db.query.text"));
        assertFalse("no bind value is exported", s.getAttributes().asMap().values().toString().contains(SECRET));
    }

    @Test
    public void failingStatementRecordsSqlStateAndRethrows() throws Exception {
        StatementWrapper40 st = plain();
        SQLException thrown = null;
        try {
            st.executeQuery("selec nonsense");
            fail();
        } catch (SQLException e) {
            thrown = e;
        }
        SpanData s = only();
        assertNotNull(thrown.getSQLState());
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
        assertEquals(thrown.getSQLState(), str(s, "error.type"));
        assertEquals(thrown.getSQLState(), str(s, "db.response.status_code"));
    }

    @Test
    public void resultSetStillWrapped() throws Exception {
        PreparedStatementWrapper40 ps = prepared(SELECT);
        ps.setString(1, "a");
        ResultSet rs = ps.executeQuery();
        assertTrue(rs instanceof ResultSetWrapper40);
        assertTrue(rs.next());
        assertEquals(1, rs.getInt("id"));
        assertFalse(rs.next());
        rs.close();

        ResultSet rs2 = plain().executeQuery("select * from t");
        assertTrue(rs2 instanceof ResultSetWrapper40);
        assertTrue(rs2.next());
    }

    @Test
    public void telemetryOffRunsWithoutSpans() throws Exception {
        when(otelService.getCurrentContext()).thenReturn(null);
        PreparedStatementWrapper40 ps = prepared(SELECT);
        ps.setString(1, "b");
        ResultSet rs = ps.executeQuery();
        assertTrue(rs.next());
        assertEquals(2, rs.getInt("id"));
        assertTrue(exporter.getFinishedSpanItems().isEmpty());
    }

    @Test
    public void preparedStatementGivenItsOwnSqlDoesNotExportThePreparedText() throws Exception {
        try (PreparedStatementWrapper40 ps = prepared(SELECT)) {
            try {
                ps.execute("select 1");
                fail("H2 does not allow this on a prepared statement");
            } catch (SQLException expected) {
                // the span is still created and carries the error
            }
        }
        SpanData s = only();
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
        assertNull("the prepared text does not describe what ran", str(s, "db.query.text"));
    }

    @Test
    public void preparedStatementGivenItsOwnSqlToExecuteQueryDoesNotExportThePreparedText() throws Exception {
        try (PreparedStatementWrapper40 ps = prepared(SELECT)) {
            try {
                ps.executeQuery("select 1");
                fail("H2 does not allow this on a prepared statement");
            } catch (SQLException expected) {
                // the span is still created and carries the error
            }
        }
        SpanData s = only();
        assertEquals(StatusCode.ERROR, s.getStatus().getStatusCode());
        assertNull("the prepared text does not describe what ran", str(s, "db.query.text"));
    }

    @FunctionalInterface
    private interface Run {
        void run() throws Exception;
    }

    @Test
    public void everyExecuteOverloadOfAPlainStatementIsASpanWithoutQueryText() throws Exception {
        StatementWrapper40 st = plain();
        String insert = "insert into t values (%d, 'x')";
        Run[] runs = {
            () -> st.execute(String.format(insert, 101), Statement.RETURN_GENERATED_KEYS),
            () -> st.execute(String.format(insert, 102), new int[]{1}),
            () -> st.execute(String.format(insert, 103), new String[]{"ID"}),
            () -> st.executeUpdate(String.format(insert, 104), Statement.RETURN_GENERATED_KEYS),
            () -> st.executeUpdate(String.format(insert, 105), new int[]{1}),
            () -> st.executeUpdate(String.format(insert, 106), new String[]{"ID"}),
            () -> st.executeLargeUpdate(String.format(insert, 107)),
            () -> st.executeLargeUpdate(String.format(insert, 108), Statement.RETURN_GENERATED_KEYS),
            () -> st.executeLargeUpdate(String.format(insert, 109), new int[]{1}),
            () -> st.executeLargeUpdate(String.format(insert, 110), new String[]{"ID"}),
        };
        for (int i = 0; i < runs.length; i++) {
            exporter.reset();
            runs[i].run();
            SpanData s = only();
            assertNull("overload " + i + " exports no query text", str(s, "db.query.text"));
            assertEquals(SpanKind.CLIENT, s.getKind());
        }

        exporter.reset();
        st.addBatch(String.format(insert, 111));
        st.addBatch(String.format(insert, 112));
        st.executeLargeBatch();
        SpanData batch = only();
        assertNull(str(batch, "db.query.text"));
        assertEquals(Long.valueOf(2), batch.getAttributes().get(AttributeKey.longKey("db.operation.batch.size")));
    }

    @Test
    public void outsideATraceStatementsRunDirectlyWithoutSpans() throws Exception {
        parent.close();
        try (PreparedStatementWrapper40 ps = prepared(SELECT)) {
            ps.setString(1, "a");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue("the result set is still wrapped", rs instanceof ResultSetWrapper40);
                assertTrue(rs.next());
            }
        }
        try (StatementWrapper40 st = plain()) {
            try (ResultSet rs = st.executeQuery("select count(*) from t")) {
                assertTrue(rs instanceof ResultSetWrapper40);
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
            }
            assertEquals(1, st.executeUpdate("update t set name = 'z' where id = 1"));
            assertEquals(1L, st.executeLargeUpdate("update t set name = 'y' where id = 1"));
            st.addBatch("update t set name = 'x' where id = 1");
            st.addBatch("update t set name = 'x' where id = 2");
            assertEquals(2, st.executeBatch().length);
        }
        assertTrue(exporter.getFinishedSpanItems().isEmpty());

        // the batch counter was reset by the untraced batch, so a traced batch reports only its own commands
        parent = Span.wrap(SpanContext.createFromRemoteParent("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331",
                TraceFlags.getSampled(), TraceState.getDefault())).makeCurrent();
        try (PreparedStatementWrapper40 ps = prepared("update t set name = ? where id = 1")) {
            ps.setString(1, "a");
            ps.addBatch();
            ps.setString(1, "b");
            ps.addBatch();
            ps.executeBatch();
        }
        assertEquals(Long.valueOf(2), batch(only()));
    }

    @Test
    public void setCatalogMakesTelemetryLookTheCatalogUpAgain() throws Exception {
        ManagedConnectionImpl mc = mock(ManagedConnectionImpl.class);
        ConnectionWrapper40 connection = new ConnectionWrapper40(real, mc, null);
        connection.setActive(true);
        connection.setCatalog(real.getCatalog());
        org.mockito.Mockito.verify(mc).setTelemetryTarget(null);
    }

    @Test
    public void executeLargeUpdateIsASpan() throws Exception {
        PreparedStatementWrapper40 ps = prepared("update t set name = ? where id = 1");
        ps.setString(1, "z");
        long n;
        try {
            n = ps.executeLargeUpdate();
        } catch (SQLException | UnsupportedOperationException e) {
            Assume.assumeNoException(e);
            return;
        }
        assertEquals(1, n);
        assertEquals(1, exporter.getFinishedSpanItems().size());
        exporter.reset();
        assertEquals(1, plain().executeLargeUpdate("update t set name = 'q' where id = 2"));
        assertEquals(1, exporter.getFinishedSpanItems().size());
    }
}
