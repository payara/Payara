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
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminServletRequests;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.get;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.isMicro;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringCount;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.ping;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.POOL_NAME;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevelsOverRest;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevelOverRest;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.useAdminServlet;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * End to end check of the migrated probes through the REST monitoring tree of the server: after a known number
 * of requests and JDBC calls, the counters of the stats providers have grown by exactly that number. The test
 * runs as client: in the container the Arquillian protocol would add polling requests to the same web
 * container, and the counters would grow by more than the test sends. The values are read as deltas, because
 * the tree also holds the warm-up traffic.
 */
@RunWith(PayaraArquillianTestRunner.class)
@RunAsClient
public class ProbeClientApiMonitoringTreeIT extends ProbeClientApiITBase {

    private static final String WEB_REQUEST = "server/web/request";
    private static final String HTTP_REQUEST = "server/http-service/server/request";
    private static final String POOL = "server/resources/" + POOL_NAME;
    private static final String CONNECTION_QUEUE = "server/network/connection-queue";
    private static final String THREAD_POOL = "server/network/global-thread-pool-stats";
    private static final String TRANSACTIONS = "server/transaction-service";

    @ArquillianResource
    private URL baseUrl;

    @Deployment(testable = false)
    public static WebArchive createDeployment() {
        return probeWebArchive()
                .addClasses(PingServlet.class, DbServlet.class, AdminServlet.class, Recorder.class,
                        SessionServlet.class, TxServlet.class)
                .addAsWebResource(new StringAsset("<%@ page session=\"false\" %><%= 6 * 7 %>"), "probe.jsp");
    }

    @Before
    public void setUp() {
        if (isMicro()) {
            useAdminServlet(baseUrl);
        }
    }

    @After
    public void tearDown() throws Exception {
        resetLevelsOverRest();
    }

    private static long count(String path, String attribute) throws Exception {
        Long value = monitoringCount(path, attribute);
        assertNotNull(path + " " + attribute + " is not in the monitoring tree", value);
        return value;
    }

    /** The count, or {@code absent} when the node or the attribute does not exist yet. */
    private static long count(String path, String attribute, long absent) throws Exception {
        Long value = monitoringCount(path, attribute);
        return value == null ? absent : value;
    }

    /**
     * The growth of a request counter since {@code before}, without the reads of the tree that went through the
     * web container since the baseline (Micro reads the tree through the /admin servlet; on Server the reads use
     * the admin listener and the correction is 0).
     */
    private static long requestsSince(String path, String attribute, long before, long readsAtBaseline)
            throws Exception {
        long reads = adminServletRequests() - readsAtBaseline;
        return count(path, attribute) - before - reads;
    }

    @Test
    public void treeCountsEqualRequestsAndJdbcCalls() throws Exception {
        setModuleLevelOverRest("http-service", "HIGH");
        setModuleLevelOverRest("web-container", "HIGH");
        setModuleLevelOverRest("jdbc-connection-pool", "HIGH");

        // The pool node exists only after the pool has been used with monitoring on.
        awaitCondition(() -> {
            try {
                assertEquals(200, get(baseUrl, "db").statusCode());
                return monitoringCount(POOL, "numconnacquired") != null
                        && monitoringCount(WEB_REQUEST, "requestcount") != null
                        && monitoringCount(HTTP_REQUEST, "countrequests") != null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        settle();

        long webReads = adminServletRequests();
        long webBefore = count(WEB_REQUEST, "requestcount");
        long httpReads = adminServletRequests();
        long httpBefore = count(HTTP_REQUEST, "countrequests");
        long acquiredBefore = count(POOL, "numconnacquired");
        long releasedBefore = count(POOL, "numconnreleased");

        int pings = 7;
        for (int i = 0; i < pings; i++) {
            assertEquals(200, ping(baseUrl));
        }
        assertEquals(pings, requestsSince(WEB_REQUEST, "requestcount", webBefore, webReads));
        assertEquals(pings, requestsSince(HTTP_REQUEST, "countrequests", httpBefore, httpReads));
        assertEquals(0, count(POOL, "numconnacquired") - acquiredBefore);

        int dbCalls = 5;
        for (int i = 0; i < dbCalls; i++) {
            assertEquals(200, get(baseUrl, "db").statusCode());
        }
        assertEquals(pings + dbCalls, requestsSince(WEB_REQUEST, "requestcount", webBefore, webReads));
        assertEquals(pings + dbCalls, requestsSince(HTTP_REQUEST, "countrequests", httpBefore, httpReads));
        assertEquals(dbCalls, count(POOL, "numconnacquired") - acquiredBefore);
        assertEquals(dbCalls, count(POOL, "numconnreleased") - releasedBefore);
    }

    /**
     * The connection-queue counters come from the migrated kernel probes (no agent needed, on Server and on
     * Micro). Every request of this test opens a new connection, and so does every read of the tree (the
     * admin listener on Server, the /admin servlet on Micro, both counted by the same queue): the second read
     * adds one connection.
     */
    @Test
    public void connectionQueueCountsOneConnectionPerRequest() throws Exception {
        setModuleLevelOverRest("http-service", "HIGH");

        awaitCondition(() -> {
            try {
                ping(baseUrl);
                return monitoringCount(CONNECTION_QUEUE, "counttotalconnections") != null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        settle();

        long before = count(CONNECTION_QUEUE, "counttotalconnections");
        int requests = 4;
        for (int i = 0; i < requests; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
        long after = count(CONNECTION_QUEUE, "counttotalconnections");
        assertEquals("connections: one per request and one for the second read of the tree",
                requests + 1, after - before);
    }

    /**
     * The thread-pool statistics come from the migrated kernel thread-pool probes: the global node shows the
     * configured sizes, and the number of executed tasks grows with the requests. The node is the global
     * statistic of all thread pools of the server (the admin listener that serves the reads of this test
     * included: 6 requests were seen to grow it by 19), so the claim is a lower bound by nature, "at least one
     * task per request", and not an increment. The exact per-request claim for the HTTP pool is in
     * ProbeClientApiDeliveryIT (one dispatch and one return around each request).
     */
    @Test
    public void threadPoolCountsTasksOfTheRequests() throws Exception {
        setModuleLevelOverRest("http-service", "HIGH");

        awaitCondition(() -> {
            try {
                ping(baseUrl);
                return monitoringCount(THREAD_POOL, "totalexecutedtasks") != null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        settle();

        assertTrue("maxthreads", count(THREAD_POOL, "maxthreads") > 0);
        assertTrue("corethreads", count(THREAD_POOL, "corethreads") > 0);
        long before = count(THREAD_POOL, "totalexecutedtasks");
        int requests = 6;
        for (int i = 0; i < requests; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
        long grown = count(THREAD_POOL, "totalexecutedtasks") - before;
        assertTrue("executed tasks grew by " + grown + " after " + requests + " requests", grown >= requests);
    }

    /** The node of the deployed application on the virtual server: the application is named after its context root. */
    private String applicationNode() {
        String path = baseUrl.getPath();
        String contextRoot = path.replaceAll("^/+|/+$", "");
        return "server/applications/" + contextRoot + "/server";
    }

    /**
     * Session, JSP and servlet probes of the web container, read from the node of the application (Server
     * only: the dotted names of the servlet nodes need escaping on Micro). Each request without a cookie
     * creates one session; the JSP does not use one. The first access to the JSP loads it, later accesses do
     * not; each servlet counts its own requests, the JSP is served by the servlet named {@code jsp}.
     */
    @Test
    public void sessionJspAndServletValuesAreInTheTree() throws Exception {
        Assume.assumeFalse("servlet nodes are read over REST", isMicro());
        setModuleLevelOverRest("web-container", "HIGH");
        String app = applicationNode();
        String sessionServlet = app + "/" + SessionServlet.class.getName();
        String pingServlet = app + "/" + PingServlet.class.getName();
        String jsp = app + "/jsp";

        awaitCondition(() -> {
            try {
                assertEquals(200, get(baseUrl, "session").statusCode());
                return monitoringCount(app, "sessionstotal") != null
                        && monitoringCount(sessionServlet, "requestcount") != null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        settle();

        long sessionsBefore = count(app, "sessionstotal");
        long expiredBefore = count(app, "expiredsessionstotal");
        long sessionRequestsBefore = count(sessionServlet, "requestcount");
        long pingRequestsBefore = count(pingServlet, "requestcount", 0);
        long jspLoadedBefore = count(app, "totaljspcount", 0);
        long jspRequestsBefore = count(jsp, "requestcount", 0);

        int sessions = 4;
        for (int i = 0; i < sessions; i++) {
            assertEquals(200, get(baseUrl, "session").statusCode());
        }
        int invalidated = 2;
        for (int i = 0; i < invalidated; i++) {
            assertEquals(200, get(baseUrl, "session?invalidate=true").statusCode());
        }
        int pings = 3;
        for (int i = 0; i < pings; i++) {
            assertEquals(200, ping(baseUrl));
        }
        int jspRequests = 3;
        for (int i = 0; i < jspRequests; i++) {
            assertEquals("42", get(baseUrl, "probe.jsp").body().trim());
        }
        settle();

        assertEquals("sessions created", sessions + invalidated, count(app, "sessionstotal") - sessionsBefore);
        assertEquals("sessions ended by invalidate", invalidated, count(app, "expiredsessionstotal") - expiredBefore);
        assertEquals("session servlet requests", sessions + invalidated,
                count(sessionServlet, "requestcount") - sessionRequestsBefore);
        assertEquals("ping servlet requests", pings, count(pingServlet, "requestcount", 0) - pingRequestsBefore);
        assertEquals("JSP pages loaded", 1, count(app, "totaljspcount", 0) - jspLoadedBefore);
        assertEquals("JSP requests", jspRequests, count(jsp, "requestcount", 0) - jspRequestsBefore);
    }

    /**
     * The transaction counters of the stats provider behind the migrated transaction probes, on Server and on
     * Micro: every request to {@code /tx} commits one transaction, every request to {@code /tx?rollback=true}
     * rolls one back.
     */
    @Test
    public void transactionCountersCountCommitsAndRollbacks() throws Exception {
        setModuleLevelOverRest("transaction-service", "HIGH");

        awaitCondition(() -> {
            try {
                assertEquals(200, get(baseUrl, "tx").statusCode());
                return monitoringCount(TRANSACTIONS, "committedcount") != null
                        && monitoringCount(TRANSACTIONS, "rolledbackcount") != null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        settle();

        long committedBefore = count(TRANSACTIONS, "committedcount");
        long rolledBackBefore = count(TRANSACTIONS, "rolledbackcount");
        int commits = 5;
        for (int i = 0; i < commits; i++) {
            assertEquals(200, get(baseUrl, "tx").statusCode());
        }
        int rollbacks = 3;
        for (int i = 0; i < rollbacks; i++) {
            assertEquals(200, get(baseUrl, "tx?rollback=true").statusCode());
        }
        settle();

        assertEquals("committed", commits, count(TRANSACTIONS, "committedcount") - committedBefore);
        assertEquals("rolled back", rollbacks, count(TRANSACTIONS, "rolledbackcount") - rolledBackBefore);
    }
}
