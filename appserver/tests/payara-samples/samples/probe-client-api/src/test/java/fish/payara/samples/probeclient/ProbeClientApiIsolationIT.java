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
import fish.payara.samples.probeclient.logged.LoggedThrowingListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsAsset;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitFirstDelivery;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.expectWarningsOfSuiteListeners;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.isMicro;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.ping;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.pingCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.serverLogLines;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;

/**
 * A listener that throws must not break the request or the other listeners. Each request is checked on its own:
 * the other listener gets exactly one call per request, the throwing listener one or two (see the comment in the test).
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiIsolationIT extends ProbeClientApiITBase {

    @ArquillianResource
    private URL baseUrl;

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() {
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient")
                .addAsResource(adminSettingsAsset(), adminSettingsResource());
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

    /**
     * The product logs the failure of a listener class once, not once per event ("further failures of this
     * listener are not logged"). This listener is outside the package that the suite's warning filter keeps out of
     * the log, so its one NCLS-MON-00517 line is in the server log of the domain, and the test counts the lines for
     * its class after several failing events. Payara Micro has no log file in the container: the test only checks
     * the deliveries there, and scripts/run-micro-suite.sh counts the line in the log of the Micro it started.
     */
    @Test
    public void failingListenerClassIsLoggedOnceInTheServerLogNotOncePerEvent() throws Exception {
        long loggedBefore = isMicro() ? 0 : failureLines();
        setModuleLevel("http-service", "HIGH");
        setModuleLevel("web-container", "HIGH");
        handles.addAll(mediator().registerListener(new LoggedThrowingListener()));
        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> !pingCalls(LoggedThrowingListener.NAME, "requestEndEvent").isEmpty());

        int events = 4;
        for (int i = 0; i < events; i++) {
            assertEquals(200, ping(baseUrl));
        }
        settle();
        assertEquals("failing events delivered after the first", events,
                pingCalls(LoggedThrowingListener.NAME, "requestEndEvent").size());

        if (isMicro()) {
            return;
        }
        awaitCondition(() -> failureLines() - loggedBefore >= 1);
        settle();
        assertEquals("NCLS-MON-00517 lines for " + LoggedThrowingListener.NAME + " after " + (events + 1) + " events",
                1, failureLines() - loggedBefore);
    }

    /**
     * The records of NCLS-MON-00517 about the logging listener class. A record is a header line with the message id
     * followed by the line with the message text, which names the class.
     */
    private static long failureLines() {
        try {
            List<String> lines = serverLogLines();
            long count = 0;
            for (int i = 0; i < lines.size() - 1; i++) {
                if (lines.get(i).contains("NCLS-MON-00517") && lines.get(i + 1).contains(LoggedThrowingListener.class.getName())) {
                    count++;
                }
            }
            return count;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
