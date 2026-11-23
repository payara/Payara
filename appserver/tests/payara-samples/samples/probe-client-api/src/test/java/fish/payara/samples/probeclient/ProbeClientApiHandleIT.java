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
import fish.payara.samples.probeclient.listeners.DirectRequestListener;
import fish.payara.samples.probeclient.listeners.HttpServiceListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitFirstDelivery;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.ping;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.pingCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.quiet;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setMonitoringEnabled;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;

/**
 * Handle enable and disable, the monitoring-enabled gate and monitoring levels, as seen by a plain
 * listener on the legacy http-service probes.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiHandleIT extends ProbeClientApiITBase {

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

    /**
     * The monitoring-enabled gate is on the client bridge route only. The listener registered through the mediator
     * with {@code @ProbeListener} methods (bridge route) gets no event while monitoring is disabled through the
     * configuration and gets them again when it is enabled; a listener that implements the provider interface
     * (direct route) is called without the gate and keeps its events throughout. All counts are increments of
     * the calls recorded for the requests of the test.
     */
    @Test
    public void monitoringEnabledFalseGatesTheBridgeRouteListenerAndDirectRouteListenersAreNotGated() throws Exception {
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        handles.addAll(mediator().registerListener(new HttpServiceListener()));
        handles.addAll(mediator().registerListener(new DirectRequestListener()));
        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> endCalls(HttpServiceListener.NAME) > 0 && endCalls(DirectRequestListener.NAME) > 0);
        int requests = 3;

        int bridgeBefore = endCalls(HttpServiceListener.NAME);
        int directBefore = endCalls(DirectRequestListener.NAME);
        pings(requests);
        assertEquals("bridge route, monitoring enabled", requests, endCalls(HttpServiceListener.NAME) - bridgeBefore);
        assertEquals("direct route, monitoring enabled", requests, endCalls(DirectRequestListener.NAME) - directBefore);

        setMonitoringEnabled(false);
        settle();
        bridgeBefore = endCalls(HttpServiceListener.NAME);
        directBefore = endCalls(DirectRequestListener.NAME);
        pings(requests);
        assertEquals("bridge route, monitoring disabled", 0, endCalls(HttpServiceListener.NAME) - bridgeBefore);
        assertEquals("direct route, monitoring disabled: not gated", requests,
                endCalls(DirectRequestListener.NAME) - directBefore);

        setMonitoringEnabled(true);
        Recorder.clear();
        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)), () -> endCalls(HttpServiceListener.NAME) > 0);
        bridgeBefore = endCalls(HttpServiceListener.NAME);
        directBefore = endCalls(DirectRequestListener.NAME);
        pings(requests);
        assertEquals("bridge route, monitoring enabled again", requests, endCalls(HttpServiceListener.NAME) - bridgeBefore);
        assertEquals("direct route, monitoring enabled again", requests, endCalls(DirectRequestListener.NAME) - directBefore);
    }

    private void pings(int requests) throws Exception {
        for (int i = 0; i < requests; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
    }

    private static int endCalls(String listener) {
        return pingCalls(listener, "requestEndEvent").size();
    }

    @Test
    public void moduleLevelOffDoesNotGateTheBridgeRouteListener() throws Exception {
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        handles.addAll(mediator().registerListener(new HttpServiceListener()));
        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> !pingCalls(HttpServiceListener.NAME, "requestEndEvent").isEmpty());

        setModuleLevel("http-service", "OFF");
        quiet();
        assertEquals(200, ping(baseUrl));
        assertEquals(200, ping(baseUrl));
        settle();
        assertEquals(2, pingCalls(HttpServiceListener.NAME, "requestEndEvent").size());
    }
}
