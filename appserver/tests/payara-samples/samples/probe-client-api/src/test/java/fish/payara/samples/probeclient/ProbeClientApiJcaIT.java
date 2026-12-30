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
import fish.payara.samples.probeclient.listeners.JcaListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.shrinkwrap.api.asset.ByteArrayAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import javax.naming.InitialContext;
import javax.naming.NamingException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.RAR_JNDI;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.RAR_NAME;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.RAR_POOL;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.RAR_RESOURCE;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsAsset;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.createProbeRaPool;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deleteProbeRaPool;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.filter;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringCount;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The migrated connector pool and work management probes, hosted by the class loader of a resource adapter: the
 * suite deploys a minimal RAR with one connection definition, creates a pool for it, takes connections and
 * submits works. The pool values appear in the monitoring tree, a listener sees each event once, and the class
 * loader of the adapter sees the Flashlight dispatch package.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiJcaIT extends ProbeClientApiITBase {

    private static final String POOL_NODE = "server/resources/" + RAR_POOL;
    private static final String RA_POOL_NODE = "server/connector-service/" + RAR_NAME + "/" + RAR_POOL;
    private static final String WORK_NODE = "server/connector-service/" + RAR_NAME + "/work-management";

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() throws IOException {
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient")
                .addAsResource(adminSettingsAsset(), adminSettingsResource())
                .addAsResource(new ByteArrayAsset(ProbeRar.bytes()), RAR_RESOURCE);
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
                deleteProbeRaPool();
            } finally {
                resetLevels();
            }
        }
    }

    private static Object connection() throws NamingException {
        return ((Supplier<?>) new InitialContext().lookup(RAR_JNDI)).get();
    }

    /** Takes and returns the given number of connections of the pool. */
    private static void useConnections(int number) throws Exception {
        for (int i = 0; i < number; i++) {
            ((AutoCloseable) connection()).close();
        }
    }

    /** Submits the given number of works through the work manager of the adapter, one connection for all. */
    private static void submitWorks(int number) throws Exception {
        Object connection = connection();
        try {
            for (int i = 0; i < number; i++) {
                ((Runnable) connection).run();
            }
        } finally {
            ((AutoCloseable) connection).close();
        }
    }

    private static Long count(String node, String attribute) {
        try {
            return monitoringCount(node, attribute);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long value(String node, String attribute) {
        Long value = count(node, attribute);
        assertNotNull(node + " " + attribute + " is not in the monitoring tree", value);
        return value;
    }

    private static List<Call> poolCalls(String probe) {
        return filter(Recorder.calls(JcaListener.NAME, probe), call -> RAR_POOL.equals(call.argument(0)));
    }

    @Test
    public void classLoaderOfTheResourceAdapterSeesTheDispatchPackage() throws Exception {
        createProbeRaPool();
        Object connection = connection();
        try {
            String answer = ((Supplier<?>) connection).get().toString();
            assertTrue(answer, answer.startsWith("visible"));
        } finally {
            ((AutoCloseable) connection).close();
        }
    }

    @Test
    public void connectorPoolValuesAreInTheTree() throws Exception {
        setModuleLevel("connector-connection-pool", "HIGH");
        setModuleLevel("connector-service", "HIGH");
        createProbeRaPool();
        useConnections(1);
        awaitCondition(() -> count(POOL_NODE, "numconnacquired") != null
                && count(RA_POOL_NODE, "numconnacquired") != null);
        settle();

        long acquired = value(POOL_NODE, "numconnacquired");
        long released = value(POOL_NODE, "numconnreleased");
        long raAcquired = value(RA_POOL_NODE, "numconnacquired");
        assertTrue("connections created", value(POOL_NODE, "numconncreated") >= 1);

        int uses = 5;
        useConnections(uses);
        awaitCondition(() -> value(POOL_NODE, "numconnreleased") - released == uses);
        settle();
        assertEquals(uses, value(POOL_NODE, "numconnacquired") - acquired);
        assertEquals(uses, value(POOL_NODE, "numconnreleased") - released);
        assertEquals(uses, value(RA_POOL_NODE, "numconnacquired") - raAcquired);
    }

    @Test
    public void listenerOnConnectorPoolAndWorkProbesGetsEachEventOnce() throws Exception {
        setModuleLevel("connector-connection-pool", "HIGH");
        setModuleLevel("connector-service", "HIGH");
        createProbeRaPool();
        useConnections(1);
        awaitCondition(() -> count(POOL_NODE, "numconnacquired") != null);

        handles.addAll(mediator().registerListener(new JcaListener()));
        Recorder.clear();

        int uses = 3;
        useConnections(uses);
        awaitCondition(() -> poolCalls("pool.connectionReleasedEvent").size() == uses);
        settle();
        assertEquals(uses, poolCalls("pool.connectionAcquiredEvent").size());
        assertEquals(uses, poolCalls("pool.connectionReleasedEvent").size());
        // The JDBC monitoring extension also registers a pool emitter for every connector pool (unchanged by the
        // migration), and each emitter fires the application probe: one event per emitter, so at least one per use.
        List<Call> applicationCalls = poolCalls("applications.connectionAcquiredEvent");
        assertTrue(applicationCalls.toString(), applicationCalls.size() >= uses);
        assertNotNull(applicationCalls.get(0).argument(1));

        int works = 4;
        submitWorks(works);
        awaitCondition(() -> Recorder.calls(JcaListener.NAME, "workProcessed").size() == works);
        settle();
        assertEquals(works, Recorder.calls(JcaListener.NAME, "workSubmitted").size());
        assertEquals(works, Recorder.calls(JcaListener.NAME, "workProcessed").size());
        assertEquals(RAR_NAME, Recorder.calls(JcaListener.NAME, "workSubmitted").get(0).argument(0));
    }

    @Test
    public void workManagementValuesAreInTheTree() throws Exception {
        setModuleLevel("connector-service", "HIGH");
        createProbeRaPool();
        submitWorks(1);
        awaitCondition(() -> count(WORK_NODE, "submittedworkcount") != null);
        settle();

        long submitted = value(WORK_NODE, "submittedworkcount");
        long completed = value(WORK_NODE, "completedworkcount");
        int works = 6;
        submitWorks(works);
        awaitCondition(() -> value(WORK_NODE, "completedworkcount") - completed == works);
        settle();
        assertEquals(works, value(WORK_NODE, "submittedworkcount") - submitted);
        assertEquals(works, value(WORK_NODE, "completedworkcount") - completed);
    }
}
