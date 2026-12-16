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
import fish.payara.samples.probeclient.ProbeClientApiSupport.ExpectedWarnings;
import fish.payara.samples.probeclient.ProbeClientApiSupport.RawResponse;
import fish.payara.samples.probeclient.Recorder.Call;
import fish.payara.samples.probeclient.listeners.MixedListener;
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
import java.util.Collection;
import java.util.List;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitFirstDelivery;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.expectWarningsOfSuiteListeners;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.filter;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.getOnNewConnection;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.onThread;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.pingCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.poolCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;

/**
 * One listener object that binds http-service, connection-queue, jdbc and jca probes. Registration
 * produces one handle per method, and each event reaches the object once per path. A listener with one
 * unknown probe must register none of its methods.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiMixedListenerIT extends ProbeClientApiITBase {

    @ArquillianResource
    private URL baseUrl;

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() {
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient");
    }

    private ExpectedWarnings warnings;

    @Before
    public void setUp() {
        Recorder.clear();
        warnings = expectWarningsOfSuiteListeners();
    }

    @After
    public void tearDown() throws Exception {
        try {
            disableAll(handles);
        } finally {
            try {
                warnings.close();
            } finally {
                resetLevels();
            }
        }
    }

    @Test
    public void mixedListenerRegistersAllRoutesAndDeliversEachEventOnce() throws Exception {
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        setModuleLevel("jdbc-connection-pool", "HIGH");
        setModuleLevel("connector-connection-pool", "HIGH");

        Collection<ProbeClientMethodHandle> registered = mediator().registerListener(new MixedListener());
        handles.addAll(registered);

        awaitFirstDelivery(() -> assertEquals(200, getOnNewConnection(baseUrl, "ping").status()),
                () -> !pingCalls(MixedListener.NAME, "requestEndEvent").isEmpty()
                        && !Recorder.calls(MixedListener.NAME, "connectionAcceptedEvent").isEmpty());
        awaitFirstDelivery(() -> assertEquals(200, getOnNewConnection(baseUrl, "db").status()),
                () -> !poolCalls(MixedListener.NAME, "jdbc.connectionAcquiredEvent").isEmpty());

        RawResponse ping = getOnNewConnection(baseUrl, "ping");
        RawResponse db = getOnNewConnection(baseUrl, "db");
        assertEquals(200, ping.status());
        assertEquals(200, db.status());
        settle();

        List<Call> dbCalls = Recorder.calls("DbServlet", "doGet");
        assertEquals(1, dbCalls.size());
        assertEquals(1, pingCalls(MixedListener.NAME, "requestStartEvent").size());
        assertEquals(1, pingCalls(MixedListener.NAME, "requestEndEvent").size());
        assertEquals(1, onThread(poolCalls(MixedListener.NAME, "jdbc.connectionAcquiredEvent"), dbCalls.get(0).thread()).size());
        assertEquals(1, acceptedFrom(MixedListener.NAME, ping).size());
        assertEquals(1, acceptedFrom(MixedListener.NAME, db).size());
        assertEquals(0, Recorder.calls(MixedListener.NAME, "jca.connectionAcquiredEvent").size());
    }

    private static List<Call> acceptedFrom(String listener, RawResponse response) {
        String client = ":" + response.localPort();
        return filter(Recorder.calls(listener, "connectionAcceptedEvent"),
                call -> String.valueOf(call.argument(2)).endsWith(client));
    }
}
