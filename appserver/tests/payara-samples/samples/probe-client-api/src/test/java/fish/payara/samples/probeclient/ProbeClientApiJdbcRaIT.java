/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 * The contents of this file are subject to the terms of either the GNU
 * General Public License Version 2 only ("GPL") or the Common Development
 * and Distribution License("CDDL") (collectively, the "License").  You
 * may not use this file except in compliance with the License.  You can
 * obtain a copy of the License at
 * https://github.com/payara/Payara/blob/main/LICENSE.txt
 * See the License for the specific
 * language governing permissions and limitations under the License.
 *
 * When distributing the software, include this License Header Notice in each
 * file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 * GPL Classpath Exception:
 * The Payara Foundation designates this particular file as subject to the "Classpath"
 * exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 * file that accompanied this code.
 *
 * Modifications:
 * If applicable, add the following below the License Header, with the fields
 * enclosed by brackets [] replaced by your own identifying information:
 * "Portions Copyright [year] [name of copyright owner]"
 *
 * Contributor(s):
 * If you wish your version of this file to be governed by only the CDDL or
 * only the GPL Version 2, indicate your decision by adding "[Contributor]
 * elects to include this software in this distribution under the [CDDL or GPL
 * Version 2] license."  If you don't indicate a single choice of license, a
 * recipient has the option to distribute your version of this file under
 * either the CDDL, the GPL Version 2 or to extend the choice of license to
 * its licensees as provided above.  However, if you add GPL Version 2 code
 * and therefore, elected the GPL Version 2 license, then the option applies
 * only if the new code is made subject to such option by the copyright
 * holder.
 */
package fish.payara.samples.probeclient;

import fish.payara.samples.PayaraArquillianTestRunner;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.probeWebArchive;
import fish.payara.samples.probeclient.Recorder.Call;
import fish.payara.samples.probeclient.listeners.JdbcRaLeakListener;
import fish.payara.samples.probeclient.listeners.JdbcRaListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import javax.naming.InitialContext;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.POOL_NAME;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsAsset;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.filter;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringCount;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setConfig;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The probes created by the JDBC resource adapter (statement cache, SQL trace, statement leak) are loaded by the
 * class loader of that adapter, not by a server module. This class checks that this class loader sees the
 * Flashlight dispatch package, and that statement cache hits and misses and SQL trace events of the suite's
 * data source are delivered to a listener and counted in the monitoring tree.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiJdbcRaIT extends ProbeClientApiITBase {

    private static final String POOL_CONFIG = "resources.jdbc-connection-pool." + POOL_NAME + ".";
    private static final String DEFAULT_JNDI = "jdbc/__default";
    private static final String XA_POOL = "ProbeXaPool";
    private static final String XA_JNDI = "jdbc/probeXa";
    private static final String DRIVER_POOL = "ProbeDriverPool";
    private static final String DRIVER_JNDI = "jdbc/probeDriver";
    private static final String SQL = "SELECT 1 + 41";
    private static final String TRACED_SQL = "SELECT 2 + 40";

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() {
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient")
                .addAsResource(adminSettingsAsset(), adminSettingsResource());
    }

    @Before
    public void setUp() {
        Recorder.clear();
    }

    @After
    public void tearDown() {
        try {
            disableAll(handles);
        } finally {
            try {
                setConfig(POOL_CONFIG + "statement-cache-size=0");
                setConfig(POOL_CONFIG + "sql-trace-listeners=");
            } finally {
                resetLevels();
            }
        }
    }

    private static DataSource dataSource() throws Exception {
        return dataSource(DEFAULT_JNDI);
    }

    private static DataSource dataSource(String jndiName) throws Exception {
        return (DataSource) new InitialContext().lookup(jndiName);
    }

    /** Prepares the same statement twice on one connection and runs it, the given number of times. */
    private static void prepareTwice(int rounds) throws Exception {
        prepareTwice(DEFAULT_JNDI, rounds);
    }

    private static void prepareTwice(String jndiName, int rounds) throws Exception {
        for (int i = 0; i < rounds; i++) {
            try (Connection connection = dataSource(jndiName).getConnection()) {
                for (int j = 0; j < 2; j++) {
                    try (PreparedStatement statement = connection.prepareStatement(SQL);
                         ResultSet result = statement.executeQuery()) {
                        result.next();
                    }
                }
            }
        }
    }

    /** Runs the traced statement without preparing it, the given number of times. */
    private static void runQueries(int number) throws Exception {
        runQueries(DEFAULT_JNDI, number);
    }

    private static void runQueries(String jndiName, int number) throws Exception {
        try (Connection connection = dataSource(jndiName).getConnection()) {
            for (int i = 0; i < number; i++) {
                try (Statement statement = connection.createStatement();
                     ResultSet result = statement.executeQuery(TRACED_SQL)) {
                    result.next();
                }
            }
        }
    }

    private static Long count(String attribute) {
        return count(POOL_NAME, attribute);
    }

    private static Long count(String pool, String attribute) {
        try {
            return monitoringCount("server/resources/" + pool, attribute);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long value(String attribute) {
        return value(POOL_NAME, attribute);
    }

    private static long value(String pool, String attribute) {
        Long value = count(pool, attribute);
        assertNotNull(pool + " " + attribute + " is not in the monitoring tree", value);
        return value;
    }

    private static List<Call> poolCalls(String probe) {
        return poolCalls(POOL_NAME, probe);
    }

    private static List<Call> poolCalls(String pool, String probe) {
        return filter(Recorder.calls(JdbcRaListener.NAME, probe), call -> pool.equals(call.argument(0)));
    }

    private static List<Call> leakCalls(String pool) {
        return filter(Recorder.calls(JdbcRaLeakListener.NAME, "potentialStatementLeakEvent"),
                call -> pool.equals(call.argument(0)));
    }

    @Test
    public void statementCacheHitsAndSqlTraceAreCountedThroughTheAdapterLoader() throws Exception {
        setModuleLevel("jdbc-connection-pool", "HIGH");
        setConfig(POOL_CONFIG + "statement-cache-size=5");
        setConfig(POOL_CONFIG + "sql-trace-listeners=com.sun.gjc.util.SQLTraceLogger");

        // the statistics provider of the adapter is registered when the pool is created with the cache enabled
        awaitCondition(() -> {
            try {
                prepareTwice(1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return count("numstatementcachehit") != null;
        });
        handles.addAll(mediator().registerListener(new JdbcRaListener()));
        settle();
        Recorder.clear();
        long hitsBefore = value("numstatementcachehit");
        long missesBefore = value("numstatementcachemiss");

        int rounds = 4;
        prepareTwice(rounds);
        awaitCondition(() -> poolCalls("statementCacheHitEvent").size()
                + poolCalls("statementCacheMissEvent").size() == 2 * rounds);
        settle();

        // every prepare asks the cache once: a hit or a miss; the second prepare of a round always hits
        int hits = poolCalls("statementCacheHitEvent").size();
        int misses = poolCalls("statementCacheMissEvent").size();
        assertEquals(2 * rounds, hits + misses);
        assertTrue("hits " + hits, hits >= rounds);
        assertEquals("tree hits", hits, value("numstatementcachehit") - hitsBefore);
        assertEquals("tree misses", misses, value("numstatementcachemiss") - missesBefore);

        Recorder.clear();
        int queries = 5;
        runQueries(queries);
        awaitCondition(() -> filter(poolCalls("traceSQLEvent"), call -> TRACED_SQL.equals(call.argument(3))).size() >= queries);
        settle();
        List<Call> traced = filter(poolCalls("traceSQLEvent"), call -> TRACED_SQL.equals(call.argument(3)));
        assertEquals(Recorder.calls().toString(), queries, traced.size());
        assertTrue(traced.get(0).argument(4) instanceof Long);
    }

    /** Uses the pool until its statistics provider shows in the monitoring tree. */
    private static void awaitStatistics(String pool, String jndiName) throws Exception {
        awaitCondition(() -> {
            try {
                prepareTwice(jndiName, 1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return count(pool, "numstatementcachehit") != null;
        });
    }

    /**
     * Pools of the three kinds of data source are served by three resource adapters, each with its own class
     * loader and its own copy of the probe interfaces. One listener, and the statistics provider of every pool,
     * must see the events of every adapter, also of the adapter that is loaded after the listener was
     * registered. The assertions compare counts before and after the traffic.
     */
    @Test
    public void everyJdbcResourceAdapterDeliversToTheSameListener() throws Exception {
        setModuleLevel("jdbc-connection-pool", "HIGH");
        setConfig(POOL_CONFIG + "statement-cache-size=5");
        try {
            ProbeClientApiSupport.createH2Pool(XA_POOL, XA_JNDI, "javax.sql.XADataSource", false);
            awaitStatistics(POOL_NAME, DEFAULT_JNDI);
            awaitStatistics(XA_POOL, XA_JNDI);
            handles.addAll(mediator().registerListener(new JdbcRaListener()));

            // the adapter of the driver pool is loaded after the listener was registered
            ProbeClientApiSupport.createH2Pool(DRIVER_POOL, DRIVER_JNDI, "java.sql.Driver", true);
            awaitStatistics(DRIVER_POOL, DRIVER_JNDI);
            settle();

            // only the driver pool traces SQL: the trace logger writes one log line per call
            List<String> failures = new ArrayList<>();
            for (String[] pool : new String[][]{{POOL_NAME, DEFAULT_JNDI}, {XA_POOL, XA_JNDI}, {DRIVER_POOL, DRIVER_JNDI}}) {
                try {
                    verifyDelivery(pool[0], pool[1], DRIVER_POOL.equals(pool[0]));
                } catch (AssertionError e) {
                    failures.add(e.getMessage());
                }
            }
            assertTrue(failures.toString(), failures.isEmpty());
        } finally {
            ProbeClientApiSupport.deleteH2Pool(DRIVER_POOL, DRIVER_JNDI);
            ProbeClientApiSupport.deleteH2Pool(XA_POOL, XA_JNDI);
        }
    }

    /**
     * Each pool leaks one statement past its statement leak timeout. The statement-leak listener and the tree counter
     * numpotentialstatementleak of that pool must count the same events.
     */
    @Test
    public void potentialStatementLeaksAreCountedPerPool() throws Exception {
        setModuleLevel("jdbc-connection-pool", "HIGH");
        setConfig(POOL_CONFIG + "statement-leak-timeout-in-seconds=1");
        setConfig(POOL_CONFIG + "associate-with-thread=true");
        try {
            ProbeClientApiSupport.createH2Pool(XA_POOL, XA_JNDI, "javax.sql.XADataSource", false);
            setConfig("resources.jdbc-connection-pool." + XA_POOL + ".statement-leak-timeout-in-seconds=1");
            awaitStatistics(XA_POOL, XA_JNDI);
            ProbeClientApiSupport.createH2Pool(DRIVER_POOL, DRIVER_JNDI, "java.sql.Driver", false);
            setConfig("resources.jdbc-connection-pool." + DRIVER_POOL + ".statement-leak-timeout-in-seconds=1");
            awaitStatistics(DRIVER_POOL, DRIVER_JNDI);
            awaitStatistics(POOL_NAME, DEFAULT_JNDI);
            handles.addAll(mediator().registerListener(new JdbcRaLeakListener()));
            settle();

            List<String> failures = new ArrayList<>();
            for (String[] pool : new String[][]{{POOL_NAME, DEFAULT_JNDI}, {XA_POOL, XA_JNDI}, {DRIVER_POOL, DRIVER_JNDI}}) {
                Recorder.clear();
                long leaksBefore = value(pool[0], "numpotentialstatementleak");
                try (Connection connection = dataSource(pool[1]).getConnection()) {
                    connection.createStatement().executeQuery(SQL);
                    awaitCondition(() -> !leakCalls(pool[0]).isEmpty());
                }
                settle();
                int leaks = leakCalls(pool[0]).size();
                long treeLeaks = value(pool[0], "numpotentialstatementleak") - leaksBefore;
                String seen = pool[0] + ": listener leaks " + leaks + ", tree leaks " + treeLeaks;
                if (leaks < 1 || leaks != treeLeaks) {
                    failures.add(seen);
                }
            }
            assertTrue(failures.toString(), failures.isEmpty());
        } finally {
            setConfig(POOL_CONFIG + "statement-leak-timeout-in-seconds=0");
            setConfig(POOL_CONFIG + "associate-with-thread=false");
            ProbeClientApiSupport.deleteH2Pool(DRIVER_POOL, DRIVER_JNDI);
            ProbeClientApiSupport.deleteH2Pool(XA_POOL, XA_JNDI);
        }
    }

    private static void verifyDelivery(String pool, String jndiName, boolean sqlTrace) throws Exception {
        Recorder.clear();
        long hitsBefore = value(pool, "numstatementcachehit");
        long missesBefore = value(pool, "numstatementcachemiss");
        int rounds = 4;
        prepareTwice(jndiName, rounds);
        settle();
        int hits = poolCalls(pool, "statementCacheHitEvent").size();
        int misses = poolCalls(pool, "statementCacheMissEvent").size();
        long treeHits = value(pool, "numstatementcachehit") - hitsBefore;
        long treeMisses = value(pool, "numstatementcachemiss") - missesBefore;
        String seen = pool + ": listener hits " + hits + " misses " + misses + ", tree hits " + treeHits
                + " misses " + treeMisses;
        assertEquals(seen, 2 * rounds, hits + misses);
        assertEquals(seen, hits, treeHits);
        assertEquals(seen, misses, treeMisses);

        if (!sqlTrace) {
            return;
        }
        Recorder.clear();
        int queries = 3;
        runQueries(jndiName, queries);
        settle();
        assertEquals(pool + " traced queries", queries,
                filter(poolCalls(pool, "traceSQLEvent"), call -> TRACED_SQL.equals(call.argument(3))).size());
    }
}
