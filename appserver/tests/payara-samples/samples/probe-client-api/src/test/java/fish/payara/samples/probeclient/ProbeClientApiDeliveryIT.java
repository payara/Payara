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
import fish.payara.samples.probeclient.ProbeClientApiSupport.RawResponse;
import fish.payara.samples.probeclient.Recorder.Call;
import fish.payara.samples.probeclient.listeners.ConnectionQueueListener;
import fish.payara.samples.probeclient.listeners.HttpServiceListener;
import fish.payara.samples.probeclient.listeners.PoolListener;
import fish.payara.samples.probeclient.listeners.ThreadPoolInfoListener;
import fish.payara.samples.probeclient.listeners.ThreadPoolListener;
import fish.payara.samples.probeclient.listeners.TransactionListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.grizzly.threadpool.ThreadPoolInfo;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URI;
import java.net.URL;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.naming.InitialContext;
import javax.sql.DataSource;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.POOL_NAME;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitFirstDelivery;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.createH2Pool;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.createListenerWithOwnThreadPool;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deleteListenerWithOwnThreadPool;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.freePort;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deleteH2Pool;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.filter;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.getOnNewConnection;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.get;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.onThread;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.ping;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.pingCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.poolCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setConfig;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Delivery of probe events to plain listeners: one call per event, on the thread that
 * fired it, with exact values and types. Each family is awaited first, see {@link ProbeClientApiSupport}.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiDeliveryIT extends ProbeClientApiITBase {

    @ArquillianResource
    private URL baseUrl;

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() {
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient");
    }

    @Before
    public void setUp() {
        Recorder.clear();
    }

    @After
    public void tearDown() throws Exception {
        try {
            disableAll(handles);
        } finally {
            resetLevels();
        }
    }

    @Test
    public void httpServiceEventsReachListenerOncePerRequestOnServingThread() throws Exception {
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        handles.addAll(mediator().registerListener(new HttpServiceListener()));

        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> !pingCalls(HttpServiceListener.NAME, "requestEndEvent").isEmpty());
        for (int i = 0; i < 3; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();

        List<Call> starts = pingCalls(HttpServiceListener.NAME, "requestStartEvent");
        List<Call> ends = pingCalls(HttpServiceListener.NAME, "requestEndEvent");
        List<Call> servlet = Recorder.calls("PingServlet", "doGet");
        assertEquals(3, starts.size());
        assertEquals(3, ends.size());
        assertEquals(3, servlet.size());
        for (int i = 0; i < 3; i++) {
            assertEquals(servlet.get(i).thread(), starts.get(i).thread());
            assertEquals(servlet.get(i).thread(), ends.get(i).thread());
        }

        Call end = ends.get(0);
        assertEquals(Integer.valueOf(200), end.argument(6));
        assertEquals("GET", end.argument(7));
        assertTrue(String.valueOf(end.argument(8)), String.valueOf(end.argument(8)).endsWith("/ping"));
        assertEquals("/ping", end.argument(5));
        assertTrue(end.argument(3) instanceof Integer);
        assertTrue(end.argument(3).toString(), (Integer) end.argument(3) > 0);
        assertNotNull(end.argument(0));
        assertNotNull(end.argument(4));
    }

    /**
     * The data events carry the number of bytes read and written. A request on a connection of its own has a
     * known request size and a known response size, and the polling of the Arquillian protocol has others, so
     * the events of the test's requests are told apart by size and counted exactly: a control request first (its
     * events prove that the probes are live), then the increment of the requests that follow.
     */
    @Test
    public void dataEventsAreOnePerRequestWithTheSizeOfTheBytes() throws Exception {
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        handles.addAll(mediator().registerListener(new HttpServiceListener()));

        RawResponse[] control = new RawResponse[1];
        awaitFirstDelivery(() -> control[0] = getOnNewConnection(baseUrl, "ping"),
                () -> control[0] != null
                        && sizeCalls("dataReceivedEvent", control[0].requestBytes()).size() > 0
                        && sizeCalls("dataSentEvent", control[0].responseBytes()).size() > 0);

        int requests = 3;
        RawResponse last = null;
        for (int i = 0; i < requests; i++) {
            last = getOnNewConnection(baseUrl, "ping");
            assertEquals(200, last.status());
            assertEquals("same request, same size", control[0].requestBytes(), last.requestBytes());
            assertEquals("same response, same size", control[0].responseBytes(), last.responseBytes());
        }
        settle();

        List<Call> received = sizeCalls("dataReceivedEvent", last.requestBytes());
        List<Call> sent = sizeCalls("dataSentEvent", last.responseBytes());
        assertEquals("dataReceivedEvent calls of size " + last.requestBytes(), requests, received.size());
        assertEquals("dataSentEvent calls of size " + last.responseBytes(), requests, sent.size());
        List<Call> servlet = Recorder.calls("PingServlet", "doGet");
        assertEquals(requests, servlet.size());
        for (int i = 0; i < requests; i++) {
            assertEquals(servlet.get(i).thread(), received.get(i).thread());
            assertEquals(servlet.get(i).thread(), sent.get(i).thread());
        }
        for (Call call : received) {
            assertTrue(String.valueOf(call.argument(0)), call.argument(0) instanceof Integer);
            assertNotNull(call.argument(1));
        }
        for (Call call : sent) {
            assertTrue(String.valueOf(call.argument(0)), call.argument(0) instanceof Long);
            assertNotNull(call.argument(1));
        }
    }

    private static List<Call> sizeCalls(String probe, int size) {
        return filter(Recorder.calls(HttpServiceListener.NAME, probe),
                call -> ((Number) call.argument(0)).longValue() == size);
    }

    /**
     * Every connection of this test is opened by the test itself, so its client port is in the address of the
     * connection-queue event: accepted once and closed once per connection, with the same connection id. The
     * server only accepts connections: {@code connectionConnectedEvent} is not fired for them, and this
     * suite does not assert it.
     */
    @Test
    public void connectionQueueEventsAreOneAcceptedAndOneClosedPerConnection() throws Exception {
        setModuleLevel("http-service", "HIGH");
        handles.addAll(mediator().registerListener(new ConnectionQueueListener()));

        awaitFirstDelivery(() -> assertEquals(200, getOnNewConnection(baseUrl, "ping").status()),
                () -> !Recorder.calls(ConnectionQueueListener.NAME, "connectionAcceptedEvent").isEmpty());

        int connections = 3;
        for (int i = 0; i < connections; i++) {
            RawResponse response = getOnNewConnection(baseUrl, "ping");
            assertEquals(200, response.status());
            String client = ":" + response.localPort();
            awaitCondition(() -> acceptedFrom(client).size() == 1);
            int connectionId = (Integer) acceptedFrom(client).get(0).argument(1);
            awaitCondition(() -> closedConnection(connectionId).size() == 1);
            settle();

            List<Call> accepted = acceptedFrom(client);
            assertEquals("accepted events of the connection from port " + response.localPort(), 1, accepted.size());
            assertEquals("closed events of connection " + connectionId, 1, closedConnection(connectionId).size());
            assertTrue(String.valueOf(accepted.get(0).argument(0)), accepted.get(0).argument(0) instanceof String);
            assertTrue(accepted.get(0).argument(1) instanceof Integer);
            assertTrue(accepted.get(0).argument(2) instanceof String);
        }
    }

    private static List<Call> acceptedFrom(String client) {
        return filter(Recorder.calls(ConnectionQueueListener.NAME, "connectionAcceptedEvent"),
                call -> String.valueOf(call.argument(2)).endsWith(client));
    }

    private static List<Call> closedConnection(int connectionId) {
        return filter(Recorder.calls(ConnectionQueueListener.NAME, "connectionClosedEvent"),
                call -> Integer.valueOf(connectionId).equals(call.argument(1)));
    }

    /**
     * A request is served by one task of the HTTP thread pool: the pool fires one dispatched event on the serving
     * thread before the servlet runs and one returned event after, for the same thread id, and no other pool event
     * of that thread lies between them. The number of tasks of the whole pool is not asserted (the polling of the
     * Arquillian protocol also uses it).
     */
    @Test
    public void threadPoolEventsEncloseEachRequestOnTheServingThread() throws Exception {
        setModuleLevel("http-service", "HIGH");
        handles.addAll(mediator().registerListener(new ThreadPoolListener()));

        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> !Recorder.calls(ThreadPoolListener.NAME, "threadReturnedToPoolEvent").isEmpty());

        int requests = 3;
        for (int i = 0; i < requests; i++) {
            assertEquals(200, ping(baseUrl));
        }
        awaitCondition(() -> Recorder.calls("PingServlet", "doGet").size() == requests
                && !returnedAfter(Recorder.calls("PingServlet", "doGet").get(requests - 1)).isEmpty());
        settle();

        List<Call> servlet = Recorder.calls("PingServlet", "doGet");
        assertEquals(requests, servlet.size());
        for (Call request : servlet) {
            List<Call> dispatched = filter(onSameThread(request, "threadDispatchedFromPoolEvent"),
                    call -> call.sequence() < request.sequence());
            List<Call> returned = returnedAfter(request);
            assertFalse("no dispatch before " + request, dispatched.isEmpty());
            assertFalse("no return after " + request, returned.isEmpty());
            Call in = dispatched.get(dispatched.size() - 1);
            Call out = returned.get(0);
            assertEquals(in.argument(1), out.argument(1));
            assertEquals(in.argument(0), out.argument(0));
            assertTrue(in.argument(1) instanceof Long);
            assertTrue(in.argument(0) instanceof String);
            List<Call> between = filter(onSameThread(request, null),
                    call -> call.sequence() > in.sequence() && call.sequence() < out.sequence());
            assertEquals("pool events of the thread between dispatch and return of " + request, 0, between.size());
        }
    }

    /**
     * The thread-allocated event carries the Grizzly {@code ThreadPoolInfo} of the pool that started the thread. A
     * network listener with a thread pool of its own (two threads, minimum and maximum) starts exactly those two
     * threads when it is created, with the listener registered before: the listener gets one event per thread, each
     * with a ThreadPoolInfo of that pool and the id of the thread, and a request served by the pool allocates
     * no further thread.
     */
    @Test
    public void threadAllocatedEventCarriesTheThreadPoolInfoOncePerThreadOfANewPool() throws Exception {
        String pool = "probe-delivery-pool";
        String listener = "probe-delivery-listener";
        int threads = 2;
        int port = freePort();
        setModuleLevel("http-service", "HIGH");
        handles.addAll(mediator().registerListener(new ThreadPoolInfoListener()));
        Recorder.clear();
        try {
            createListenerWithOwnThreadPool(pool, listener, port, threads, baseUrl.getPort());
            awaitCondition(() -> allocatedOf(pool).size() >= threads);
            settle();

            List<Call> allocated = allocatedOf(pool);
            assertEquals("thread-allocated events of the pool " + pool, threads, allocated.size());
            for (Call call : allocated) {
                assertEquals(listener, call.argument(0));
                assertTrue(String.valueOf(call.argument(1)), call.argument(1) instanceof ThreadPoolInfo);
                assertNotNull(call.argument(1));
                assertTrue(String.valueOf(call.argument(2)), call.argument(2) instanceof Long);
            }
            assertEquals("two different threads", threads,
                    allocated.stream().map(call -> call.argument(2)).distinct().count());

            int status = get(URI.create("http://localhost:" + port).toURL(), "").statusCode();
            assertTrue("the new listener answers (Server serves its docroot, Micro answers 404): " + status, status < 500);
            settle();
            assertEquals("a request does not allocate a thread of a pool that has them", threads, allocatedOf(pool).size());
        } finally {
            deleteListenerWithOwnThreadPool(pool, listener);
        }
    }

    /** The pool name of a network listener's pool in Grizzly is {@code <pool>::<listener>}. */
    private static List<Call> allocatedOf(String pool) {
        return filter(Recorder.calls(ThreadPoolInfoListener.NAME, "threadAllocatedEvent"),
                call -> call.argument(1) instanceof ThreadPoolInfo
                        && ((ThreadPoolInfo) call.argument(1)).getConfig().getPoolName().startsWith(pool + "::"));
    }

    private static List<Call> onSameThread(Call request, String probe) {
        return filter(Recorder.calls(), call -> ThreadPoolListener.NAME.equals(call.listener())
                && request.thread().equals(call.thread()) && (probe == null || probe.equals(call.probe())));
    }

    private static List<Call> returnedAfter(Call request) {
        return filter(onSameThread(request, "threadReturnedToPoolEvent"), call -> call.sequence() > request.sequence());
    }

    @Test
    public void jdbcConnectionPoolEventsReachListenerOncePerRequest() throws Exception {
        setModuleLevel("jdbc-connection-pool", "HIGH");
        handles.addAll(mediator().registerListener(new PoolListener()));

        awaitFirstDelivery(() -> assertEquals(200, get(baseUrl, "db").statusCode()),
                () -> !poolCalls(PoolListener.NAME, "jdbc.connectionAcquiredEvent").isEmpty());
        assertEquals(200, get(baseUrl, "db").statusCode());
        settle();

        List<Call> dbCalls = Recorder.calls("DbServlet", "doGet");
        assertEquals(1, dbCalls.size());
        String servletThread = dbCalls.get(0).thread();
        List<Call> acquired = onThread(poolCalls(PoolListener.NAME, "jdbc.connectionAcquiredEvent"), servletThread);
        List<Call> served = onThread(poolCalls(PoolListener.NAME, "jdbc.connectionRequestServedEvent"), servletThread);
        assertEquals(1, acquired.size());
        assertEquals(1, served.size());
        assertEquals(POOL_NAME, acquired.get(0).argument(0));
        assertEquals(POOL_NAME, served.get(0).argument(0));
        assertTrue(served.get(0).argument(3) instanceof Long);
        assertEquals(servletThread, acquired.get(0).thread());
    }

    /**
     * The test borrows the connections itself, so every event of a call is on this thread and counted exactly:
     * one acquired, used, request-served and released event per borrowed connection.
     */
    @Test
    public void jdbcAcquiredUsedServedAndReleasedAreOnePerBorrowedConnection() throws Exception {
        setModuleLevel("jdbc-connection-pool", "HIGH");
        handles.addAll(mediator().registerListener(new PoolListener()));
        String me = Thread.currentThread().getName();

        awaitFirstDelivery(() -> borrow(JDBC_RESOURCE, 1),
                () -> !onThread(poolCalls(PoolListener.NAME, "jdbc.connectionReleasedEvent"), me).isEmpty());

        int borrowed = 3;
        borrow(JDBC_RESOURCE, borrowed);
        settle();

        for (String probe : new String[]{"connectionAcquiredEvent", "connectionUsedEvent",
                "connectionRequestServedEvent", "connectionReleasedEvent"}) {
            List<Call> calls = onThread(poolCalls(PoolListener.NAME, "jdbc." + probe), me);
            assertEquals(probe, borrowed, calls.size());
            for (Call call : calls) {
                assertEquals(POOL_NAME, call.argument(0));
            }
        }
        assertTrue(onThread(poolCalls(PoolListener.NAME, "jdbc.connectionRequestServedEvent"), me)
                .get(0).argument(3) instanceof Long);
    }

    /**
     * A new pool creates its steady-pool-size connections when it is first used: one created event each, on the
     * thread that uses the pool, and none for the connections borrowed afterwards.
     */
    @Test
    public void jdbcCreatedIsOnePerPhysicalConnectionOfANewPool() throws Exception {
        String pool = "ProbeCreatedPool";
        String jndi = "jdbc/ProbeCreatedPool";
        int steady = 3;
        setModuleLevel("jdbc-connection-pool", "HIGH");
        handles.addAll(mediator().registerListener(new PoolListener()));
        String me = Thread.currentThread().getName();
        awaitFirstDelivery(() -> borrow(JDBC_RESOURCE, 1),
                () -> !onThread(poolCalls(PoolListener.NAME, "jdbc.connectionReleasedEvent"), me).isEmpty());
        try {
            createH2Pool(pool, jndi, "javax.sql.XADataSource", false);
            setConfig("resources.jdbc-connection-pool." + pool + ".steady-pool-size=" + steady);
            Recorder.clear();

            borrow(jndi, 1);
            settle();
            assertEquals("created events of the first use", steady, createdOf(pool, me).size());
            assertEquals(1, namedPoolCalls(pool, "jdbc.connectionAcquiredEvent", me).size());

            borrow(jndi, 2);
            settle();
            assertEquals("created events after two more borrows", steady, createdOf(pool, me).size());
            assertEquals(3, namedPoolCalls(pool, "jdbc.connectionAcquiredEvent", me).size());
        } finally {
            deleteH2Pool(pool, jndi);
        }
    }

    private static List<Call> createdOf(String pool, String thread) {
        return namedPoolCalls(pool, "jdbc.connectionCreatedEvent", thread);
    }

    private static List<Call> namedPoolCalls(String pool, String probe, String thread) {
        return onThread(filter(Recorder.calls(PoolListener.NAME, probe), call -> pool.equals(call.argument(0))), thread);
    }

    private static final String JDBC_RESOURCE = "jdbc/__default";

    private static void borrow(String jndiName, int times) {
        try {
            DataSource dataSource = (DataSource) new InitialContext().lookup(jndiName);
            for (int i = 0; i < times; i++) {
                try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
                    statement.execute("SELECT 1");
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void transactionServiceEventsReachListenerOncePerCommit() throws Exception {
        setModuleLevel("transaction-service", "HIGH");
        handles.addAll(mediator().registerListener(new TransactionListener()));

        awaitFirstDelivery(() -> assertEquals(200, get(baseUrl, "tx").statusCode()),
                () -> !Recorder.calls(TransactionListener.NAME, "committed").isEmpty());
        assertEquals(200, get(baseUrl, "tx").statusCode());
        settle();

        List<Call> txCalls = Recorder.calls("TxServlet", "doGet");
        assertEquals(1, txCalls.size());
        String servletThread = txCalls.get(0).thread();
        List<Call> committed = onThread(Recorder.calls(TransactionListener.NAME, "committed"), servletThread);
        assertEquals(1, committed.size());
        assertEquals(0, onThread(Recorder.calls(TransactionListener.NAME, "rolledback"), servletThread).size());
        assertEquals(servletThread, committed.get(0).thread());
        assertEquals(1, onThread(Recorder.calls(TransactionListener.NAME, "activated"), servletThread).size());
        assertNoDeactivation(servletThread);
    }

    @Test
    public void transactionServiceEventsReachListenerOncePerRollback() throws Exception {
        setModuleLevel("transaction-service", "HIGH");
        handles.addAll(mediator().registerListener(new TransactionListener()));

        awaitFirstDelivery(() -> assertEquals(200, get(baseUrl, "tx?rollback=true").statusCode()),
                () -> !Recorder.calls(TransactionListener.NAME, "rolledback").isEmpty());
        assertEquals(200, get(baseUrl, "tx?rollback=true").statusCode());
        settle();

        List<Call> txCalls = Recorder.calls("TxServlet", "doGet");
        assertEquals(1, txCalls.size());
        String servletThread = txCalls.get(0).thread();
        List<Call> rolledBack = onThread(Recorder.calls(TransactionListener.NAME, "rolledback"), servletThread);
        assertEquals(1, rolledBack.size());
        assertEquals(0, onThread(Recorder.calls(TransactionListener.NAME, "committed"), servletThread).size());
        assertEquals(servletThread, rolledBack.get(0).thread());
        assertEquals(1, onThread(Recorder.calls(TransactionListener.NAME, "activated"), servletThread).size());
        assertNoDeactivation(servletThread);
    }

    /**
     * The probe {@code deactivated} is fired when a local transaction is promoted to a global one (a second
     * resource that needs the transaction coordinator), which this suite does not do. It is registered with the
     * listener and asserted here only as "not fired" for a plain commit or rollback; there is no delivery test
     * for it.
     */
    private static void assertNoDeactivation(String servletThread) {
        assertEquals(0, onThread(Recorder.calls(TransactionListener.NAME, "deactivated"), servletThread).size());
    }
}
