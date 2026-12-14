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
import fish.payara.samples.probeclient.listeners.HttpServiceListener;
import fish.payara.samples.probeclient.listeners.PoolListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.ByteArrayAsset;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.URL;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.naming.InitialContext;
import javax.sql.DataSource;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsAsset;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitFirstDelivery;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deployResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.filter;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.get;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringCount;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringNodeExists;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.ping;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.onThread;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.pingCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.poolCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.POOL_NAME;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setMonitoringEnabled;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.undeploy;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * What the lifecycle events of monitoring do to the migrated http-service and jdbc probes: a module level
 * change, the monitoring-enabled switch and (http-service) the undeploy of a second application. Each test checks
 * the stats providers through the REST monitoring tree and the client listener through its record. All claims
 * are increments: a baseline read, the same action, then the growth.
 * <p>
 * Levels and monitoring-enabled switch the stats providers off (their nodes are removed) and on (a new provider,
 * counting from 0); the client handle is gated by monitoring-enabled only, not by the level.
 * <p>
 * The test runs in the container, so the Arquillian protocol polls the same web container and the request
 * counters of the tree also count those polls. The client listener sees them too, so the tree is compared with
 * the listener's own count of the requests on the HTTP port over the same window (every request, not only the
 * test's), and the test's own requests are counted exactly in the record.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiLifecycleIT extends ProbeClientApiITBase {

    private static final String WEB_REQUEST = "server/web/request";
    private static final String HTTP_REQUEST = "server/http-service/server/request";
    private static final String SECOND_NAME = "probe-lifecycle-second";
    private static final String SECOND_RESOURCE = "second.war";
    private static final String SECOND_NODE = "server/applications/" + SECOND_NAME + "/server";
    private static final String POOL = "server/resources/" + POOL_NAME;

    @ArquillianResource
    private URL baseUrl;

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() throws IOException {
        WebArchive second = ShrinkWrap.create(WebArchive.class, SECOND_RESOURCE)
                .addAsWebResource(new StringAsset("second"), "index.html");
        byte[] secondBytes = second.as(ZipExporter.class).exportAsInputStream().readAllBytes();
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient")
                .addAsResource(adminSettingsAsset(), adminSettingsResource())
                .addAsResource(new ByteArrayAsset(secondBytes), SECOND_RESOURCE);
    }

    @Before
    public void setUp() {
        Recorder.clear();
    }

    @After
    public void tearDown() throws Exception {
        try {
            disableAll(handles);
            try {
                undeploy(SECOND_NAME);
            } catch (IllegalStateException notDeployed) {
                // the test did not deploy it, or already removed it
            }
        } finally {
            resetLevels();
        }
    }

    private static boolean statsPresent() {
        try {
            return monitoringCount(HTTP_REQUEST, "countrequests") != null
                    && monitoringCount(WEB_REQUEST, "requestcount") != null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean statsAbsent() {
        try {
            return monitoringCount(HTTP_REQUEST, "countrequests") == null
                    && monitoringCount(WEB_REQUEST, "requestcount") == null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long count(String path, String attribute) throws Exception {
        Long value = monitoringCount(path, attribute);
        assertNotNull(path + " " + attribute + " is not in the monitoring tree", value);
        return value;
    }

    private void startMonitoring() throws Exception {
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        handles.addAll(mediator().registerListener(new HttpServiceListener()));
        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> !pingCalls(HttpServiceListener.NAME, "requestEndEvent").isEmpty());
        awaitCondition(ProbeClientApiLifecycleIT::statsPresent);
        settle();
    }

    /** The requests that ended on the HTTP port of the test, as the client listener saw them (all paths). */
    private long requestEnds() {
        long total = 0;
        for (Call call : Recorder.calls(HttpServiceListener.NAME, "requestEndEvent")) {
            if (Integer.valueOf(baseUrl.getPort()).equals(call.argument(3))) {
                total++;
            }
        }
        return total;
    }

    /**
     * The listener's request count and the tree value, read together: the listener count is read before and
     * after the tree, and the read is repeated until no request ended in between.
     */
    private long[] snapshot(String path, String attribute) throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            long before = requestEnds();
            long tree = count(path, attribute);
            long after = requestEnds();
            if (before == after) {
                return new long[]{after, tree};
            }
        }
        throw new AssertionError("requests did not pause long enough to read " + path);
    }

    /**
     * The tree grew by exactly as many requests as the listener saw since the baseline: a tree counted twice,
     * or not at all, never gets there. A read that catches a request between its two counters is repeated.
     */
    private void assertTreeGrewLikeTheListener(String path, String attribute, long[] baseline) throws Exception {
        long[] grown = new long[2];
        try {
            awaitCondition(() -> {
                try {
                    long[] now = snapshot(path, attribute);
                    grown[0] = now[0] - baseline[0];
                    grown[1] = now[1] - baseline[1];
                    return grown[0] == grown[1];
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (AssertionError notEqual) {
            throw new AssertionError(path + " " + attribute + " grew by " + grown[1] + " but the listener saw "
                    + grown[0] + " requests", notEqual);
        }
        assertTrue(path + " " + attribute + " did not grow", grown[1] > 0);
    }

    /**
     * Sends the requests and checks the client record and the tree against them. The record of the requests
     * to {@code /ping} is exact; the tree grew by the number of requests the listener saw in the same window.
     */
    private void assertCounting(int requests) throws Exception {
        Recorder.clear();
        long[] http = snapshot(HTTP_REQUEST, "countrequests");
        long[] web = snapshot(WEB_REQUEST, "requestcount");
        for (int i = 0; i < requests; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
        assertTreeGrewLikeTheListener(HTTP_REQUEST, "countrequests", http);
        assertTreeGrewLikeTheListener(WEB_REQUEST, "requestcount", web);
        assertEquals(requests, pingCalls(HttpServiceListener.NAME, "requestStartEvent").size());
        assertEquals(requests, pingCalls(HttpServiceListener.NAME, "requestEndEvent").size());
    }

    @Test
    public void moduleLevelOffStopsTheStatsAndHighResumesThem() throws Exception {
        startMonitoring();
        assertCounting(3);

        setModuleLevel("http-service", "OFF");
        setModuleLevel("web-container", "OFF");
        awaitCondition(ProbeClientApiLifecycleIT::statsAbsent);
        Recorder.clear();
        for (int i = 0; i < 3; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
        assertNull(monitoringCount(HTTP_REQUEST, "countrequests"));
        assertNull(monitoringCount(WEB_REQUEST, "requestcount"));
        // The level belongs to the stats providers; the client listener keeps its handle and its events.
        assertEquals(3, pingCalls(HttpServiceListener.NAME, "requestEndEvent").size());

        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        awaitCondition(ProbeClientApiLifecycleIT::statsPresent);
        settle();
        assertCounting(3);
    }

    @Test
    public void monitoringDisabledStopsTheStatsAndTheClientListenerAndEnabledResumesThem() throws Exception {
        startMonitoring();
        assertCounting(3);

        setMonitoringEnabled(false);
        awaitCondition(ProbeClientApiLifecycleIT::statsAbsent);
        Recorder.clear();
        for (int i = 0; i < 3; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
        assertNull(monitoringCount(HTTP_REQUEST, "countrequests"));
        assertNull(monitoringCount(WEB_REQUEST, "requestcount"));
        assertEquals(0, pingCalls(HttpServiceListener.NAME, "requestStartEvent").size());
        assertEquals(0, pingCalls(HttpServiceListener.NAME, "requestEndEvent").size());

        setMonitoringEnabled(true);
        awaitCondition(ProbeClientApiLifecycleIT::statsPresent);
        settle();
        assertCounting(3);
    }

    @Test
    public void undeployOfSecondApplicationRemovesItsStatsAndLeavesTheFirstCounting() throws Exception {
        startMonitoring();
        deployResource(SECOND_RESOURCE, SECOND_NAME, "/second");
        URL secondUrl = new URL(baseUrl, "/second/");
        awaitCondition(() -> {
            try {
                return monitoringNodeExists(SECOND_NODE);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });

        Recorder.clear();
        long[] http = snapshot(HTTP_REQUEST, "countrequests");
        long secondBefore = count(SECOND_NODE, "requestcount");
        for (int i = 0; i < 3; i++) {
            assertEquals(200, get(secondUrl, "index.html").statusCode());
        }
        settle();
        assertTreeGrewLikeTheListener(HTTP_REQUEST, "countrequests", http);
        assertEquals(3, count(SECOND_NODE, "requestcount") - secondBefore);
        assertEquals(3, secondCalls("requestEndEvent").size());

        undeploy(SECOND_NAME);
        awaitCondition(() -> {
            try {
                return !monitoringNodeExists(SECOND_NODE);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertFalse(monitoringNodeExists(SECOND_NODE));

        // The second context root is gone: its request now falls to the default web module and reaches nobody
        // that belonged to the second application.
        Recorder.clear();
        get(secondUrl, "index.html");
        settle();
        assertTrue(secondCalls("requestEndEvent").isEmpty());
        assertFalse(monitoringNodeExists(SECOND_NODE));

        // The first application and the stats providers behind it count exactly once per request.
        assertCounting(3);
    }

    private static boolean jdbcStatsPresent() {
        try {
            return monitoringCount(POOL, "numconnacquired") != null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void borrow(int times) {
        try {
            DataSource dataSource = (DataSource) new InitialContext().lookup("jdbc/__default");
            for (int i = 0; i < times; i++) {
                try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
                    statement.execute("SELECT 1");
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Call> poolEvents(String probe) {
        return onThread(poolCalls(PoolListener.NAME, "jdbc." + probe), Thread.currentThread().getName());
    }

    /** Registers the pool listener, uses the pool until the listener and the stats node are live, and settles. */
    private void startJdbcMonitoring() throws Exception {
        setModuleLevel("jdbc-connection-pool", "HIGH");
        handles.addAll(mediator().registerListener(new PoolListener()));
        awaitFirstDelivery(() -> borrow(1), () -> !poolEvents("connectionReleasedEvent").isEmpty());
        awaitCondition(() -> {
            borrow(1);
            return jdbcStatsPresent();
        });
        settle();
    }

    /**
     * The test borrows the connections on its own thread and nobody else uses the pool, so the tree and the record
     * grow by exactly the number of borrowed connections, once per connection.
     */
    private void assertJdbcCounting(int borrowed) throws Exception {
        Recorder.clear();
        long acquiredBefore = count(POOL, "numconnacquired");
        long releasedBefore = count(POOL, "numconnreleased");
        borrow(borrowed);
        settle();
        assertEquals(borrowed, count(POOL, "numconnacquired") - acquiredBefore);
        assertEquals(borrowed, count(POOL, "numconnreleased") - releasedBefore);
        assertEquals(borrowed, poolEvents("connectionAcquiredEvent").size());
        assertEquals(borrowed, poolEvents("connectionReleasedEvent").size());
    }

    @Test
    public void jdbcLevelOffRemovesThePoolStatsAndHighCountsExactlyOncePerConnection() throws Exception {
        startJdbcMonitoring();
        assertJdbcCounting(3);

        setModuleLevel("jdbc-connection-pool", "OFF");
        awaitCondition(() -> !jdbcStatsPresent());
        Recorder.clear();
        borrow(3);
        settle();
        assertNull(monitoringCount(POOL, "numconnacquired"));
        // The level belongs to the stats providers; the client listener keeps its handle and its events.
        assertEquals(3, poolEvents("connectionAcquiredEvent").size());
        assertEquals(3, poolEvents("connectionReleasedEvent").size());

        setModuleLevel("jdbc-connection-pool", "HIGH");
        awaitCondition(() -> {
            borrow(1);
            return jdbcStatsPresent();
        });
        settle();
        assertJdbcCounting(3);
    }

    @Test
    public void jdbcMonitoringDisabledStopsTheStatsAndTheClientListenerAndEnabledResumesThem() throws Exception {
        startJdbcMonitoring();
        assertJdbcCounting(3);

        setMonitoringEnabled(false);
        awaitCondition(() -> !jdbcStatsPresent());
        Recorder.clear();
        borrow(3);
        settle();
        assertNull(monitoringCount(POOL, "numconnacquired"));
        assertEquals(0, poolEvents("connectionAcquiredEvent").size());
        assertEquals(0, poolEvents("connectionReleasedEvent").size());

        setMonitoringEnabled(true);
        awaitCondition(() -> {
            borrow(1);
            return jdbcStatsPresent();
        });
        settle();
        assertJdbcCounting(3);
    }

    private static List<Call> secondCalls(String probe) {
        return filter(Recorder.calls(HttpServiceListener.NAME, probe), call -> "/second".equals(call.argument(4)));
    }
}
