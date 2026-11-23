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
import fish.payara.samples.probeclient.listeners.EjbListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.ByteArrayAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsAsset;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deployResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.get;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringCount;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringNodeExists;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.undeploy;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The migrated, keyed EJB probes: a small EJB application (a stateless bean, a stateful bean with a session
 * cache, a singleton with timers) is deployed from inside the test, called over HTTP, undeployed and deployed
 * again, one after the other. The stats providers of its beans are keyed listeners: their values in the
 * monitoring tree are the proof that the keyed dispatchers deliver, and that the names are unchanged. A plain
 * client listener, registered without a key, sees the events of every bean. The overlap of an old and a new
 * deployment is covered at container level, in the unit tests of the EJB container.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiEjbIT extends ProbeClientApiITBase {

    private static final String APP = "probe-ejb-app";
    private static final String RESOURCE = "probe-ejb.war";
    private static final String CONTEXT_ROOT = "/probe-ejb";
    private static final String APP_NODE = "server/applications/" + APP + "/";
    private static final String STATELESS = APP_NODE + "StatelessCounter";
    private static final String STATEFUL = APP_NODE + "StatefulCart";
    private static final String TIMERS = APP_NODE + "TimerBean/timers";

    @ArquillianResource
    private URL baseUrl;

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() throws IOException {
        // the beans are in the nested archive only, so the test archive does not carry an EJB itself
        WebArchive ejbApp = ShrinkWrap.create(WebArchive.class, RESOURCE)
                .addPackage("fish.payara.samples.probeejb");
        byte[] ejbAppBytes = ejbApp.as(ZipExporter.class).exportAsInputStream().readAllBytes();
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient")
                .addAsResource(adminSettingsAsset(), adminSettingsResource())
                .addAsResource(new ByteArrayAsset(ejbAppBytes), RESOURCE);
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
                undeploy(APP);
            } catch (IllegalStateException notDeployed) {
                // the test did not deploy it, or already removed it
            }
        } finally {
            resetLevels();
        }
    }

    private void deployEjbApp() throws Exception {
        deployResource(RESOURCE, APP, CONTEXT_ROOT);
        awaitCondition(() -> countOrNull(STATELESS + "/bean-methods/ping", "methodstatistic") != null);
    }

    private void call(String query) throws Exception {
        assertEquals(query, 200, get(new URL(baseUrl, CONTEXT_ROOT + "/"), "ejb?" + query).statusCode());
    }

    private static Long countOrNull(String path, String attribute) {
        try {
            return monitoringCount(path, attribute);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long count(String path, String attribute) {
        Long value = countOrNull(path, attribute);
        assertNotNull(path + " " + attribute + " is not in the monitoring tree", value);
        return value;
    }

    private static boolean nodeExists(String path) {
        try {
            return monitoringNodeExists(path);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Call> calls(String probe) {
        return Recorder.calls(EjbListener.NAME, probe);
    }

    private static long calls(String probe, String ejbName, String method) {
        return calls(probe).stream()
                .filter(call -> ejbName.equals(call.argument(0)) && method.equals(call.argument(1))).count();
    }

    @Test
    public void methodCallsOfTheStatelessBeanAreInTheTree() throws Exception {
        setModuleLevel("ejb-container", "HIGH");
        deployEjbApp();

        assertEquals(0, count(STATELESS + "/bean-methods/ping", "methodstatistic"));
        call("op=stateless&n=5");
        call("op=add&n=3");
        call("op=fail&n=2");
        settle();

        assertEquals("ping calls", 5, count(STATELESS + "/bean-methods/ping", "methodstatistic"));
        assertEquals("ping successes", 5, count(STATELESS + "/bean-methods/ping", "totalnumsuccess"));
        assertEquals("add calls", 3, count(STATELESS + "/bean-methods/add-int-int", "methodstatistic"));
        assertEquals("fail calls", 2, count(STATELESS + "/bean-methods/fail", "methodstatistic"));
        assertEquals("fail errors", 2, count(STATELESS + "/bean-methods/fail", "totalnumerrors"));
        assertTrue("the pool of the bean counted the beans it created",
                count(STATELESS + "/bean-pool", "totalbeanscreated") >= 1);
    }

    @Test
    public void statefulBeansWithTheirCacheAreCounted() throws Exception {
        setModuleLevel("ejb-container", "HIGH");
        deployEjbApp();
        awaitCondition(() -> countOrNull(STATEFUL, "createcount") != null);

        assertEquals(0, count(STATEFUL, "createcount"));
        call("op=stateful&n=3");
        settle();

        assertEquals("created", 3, count(STATEFUL, "createcount"));
        assertEquals("add calls", 3, count(STATEFUL + "/bean-methods/add-int", "methodstatistic"));
        assertEquals("checkout calls", 3, count(STATEFUL + "/bean-methods/checkout", "methodstatistic"));
        assertEquals("the cache node is registered, nothing was passivated", 0,
                count(STATEFUL + "/bean-cache", "numpassivations"));
    }

    @Test
    public void timersOfTheSingletonAreCounted() throws Exception {
        setModuleLevel("ejb-container", "HIGH");
        deployEjbApp();
        awaitCondition(() -> countOrNull(TIMERS, "numtimerscreated") != null);

        assertEquals(0, count(TIMERS, "numtimerscreated"));
        call("op=timer&n=3");
        awaitCondition(() -> count(TIMERS, "numtimersdelivered") == 3);
        settle();

        assertEquals("created", 3, count(TIMERS, "numtimerscreated"));
        assertEquals("delivered", 3, count(TIMERS, "numtimersdelivered"));
    }

    @Test
    public void aClientListenerWithoutKeyReceivesTheMethodAndTimerEvents() throws Exception {
        setModuleLevel("ejb-container", "HIGH");
        deployEjbApp();
        handles.addAll(mediator().registerListener(new EjbListener()));
        Recorder.clear();

        call("op=stateless&n=4");
        call("op=add&n=2");
        call("op=fail&n=2");
        call("op=timer&n=2");
        awaitCondition(() -> calls("timerDelivered").size() == 2);
        settle();

        assertEquals(4, calls("methodStart", "StatelessCounter", "ping"));
        assertEquals(4, calls("methodEnd", "StatelessCounter", "ping"));
        assertEquals(2, calls("methodStart", "StatelessCounter", "add-int-int"));
        assertEquals(2, calls("methodStart", "StatelessCounter", "fail"));
        long failed = calls("methodEnd").stream()
                .filter(call -> "fail".equals(call.argument(1)) && call.argument(2) instanceof Throwable).count();
        assertEquals("the failing calls end with their exception", 2, failed);
        long clean = calls("methodEnd").stream()
                .filter(call -> "ping".equals(call.argument(1)) && call.argument(2) == null).count();
        assertEquals("the other calls end without one", 4, clean);
        assertEquals(2, calls("timerCreated").size());
        assertEquals(2, calls("timerDelivered").size());
    }

    /**
     * The method-end event carries the exception of the call as a Throwable argument. Each failing call of the bean
     * ends with exactly one event whose Throwable is not null and is the failure of the bean, and a call that
     * does not fail ends with null in the same place.
     */
    @Test
    public void methodEndEventCarriesTheBeansFailureAsThrowableOncePerFailingCall() throws Exception {
        setModuleLevel("ejb-container", "HIGH");
        deployEjbApp();
        handles.addAll(mediator().registerListener(new EjbListener()));
        Recorder.clear();

        for (int failing = 1; failing <= 3; failing++) {
            long endsBefore = calls("methodEnd", "StatelessCounter", "fail");
            call("op=fail&n=1");
            awaitCondition(() -> calls("methodEnd", "StatelessCounter", "fail") > endsBefore);
            settle();
            assertEquals("method-end events of failing call " + failing, 1,
                    calls("methodEnd", "StatelessCounter", "fail") - endsBefore);
        }
        List<Call> failedEnds = calls("methodEnd").stream()
                .filter(call -> "fail".equals(call.argument(1))).collect(Collectors.toList());
        assertEquals(3, failedEnds.size());
        for (Call end : failedEnds) {
            assertNotNull("the Throwable argument of " + end, end.argument(2));
            assertTrue(String.valueOf(end.argument(2)), end.argument(2) instanceof Throwable);
            Throwable cause = (Throwable) end.argument(2);
            while (cause != null && !(cause instanceof IllegalStateException)) {
                cause = cause.getCause();
            }
            assertNotNull("the failure of the bean is in " + end.argument(2), cause);
            assertEquals("expected by the probe test", cause.getMessage());
        }

        long cleanBefore = calls("methodEnd", "StatelessCounter", "ping");
        call("op=stateless&n=1");
        awaitCondition(() -> calls("methodEnd", "StatelessCounter", "ping") > cleanBefore);
        settle();
        assertEquals(1, calls("methodEnd", "StatelessCounter", "ping") - cleanBefore);
        assertTrue(calls("methodEnd").stream().filter(call -> "ping".equals(call.argument(1)))
                .allMatch(call -> call.argument(2) == null));
    }

    @Test
    public void undeployRemovesTheBeanNodesAndRedeployCountsFromZero() throws Exception {
        setModuleLevel("ejb-container", "HIGH");
        deployEjbApp();
        handles.addAll(mediator().registerListener(new EjbListener()));
        call("op=stateless&n=4");
        settle();
        assertEquals(4, count(STATELESS + "/bean-methods/ping", "methodstatistic"));
        assertTrue(nodeExists(STATELESS));
        assertTrue(nodeExists(STATEFUL));

        undeploy(APP);
        awaitCondition(() -> !nodeExists(STATELESS) && !nodeExists(STATEFUL));

        Recorder.clear();
        deployEjbApp();
        assertEquals("the redeployed bean counts from zero", 0, count(STATELESS + "/bean-methods/ping", "methodstatistic"));
        call("op=stateless&n=2");
        settle();
        assertEquals(2, count(STATELESS + "/bean-methods/ping", "methodstatistic"));
        assertEquals("the listener registered before the undeploy sees the redeployed bean", 2,
                calls("methodStart", "StatelessCounter", "ping"));
    }
}
