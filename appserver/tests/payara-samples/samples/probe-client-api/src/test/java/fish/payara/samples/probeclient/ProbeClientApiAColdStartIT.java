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
import fish.payara.samples.probeclient.listeners.HttpServiceListener;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.experimental.categories.Category;
import org.junit.runner.RunWith;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitFirstDelivery;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.expectWarningsOfSuiteListeners;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.ping;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.pingCalls;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * Registration before the probe providers exist. The class name sorts first and failsafe runs classes in
 * alphabetical order, so this runs before the other classes. It needs a server whose providers have not been
 * processed: a fresh domain with all module levels OFF. On a warm domain, or after another class has raised a
 * level, the test is skipped (reported as skipped, never as passed).
 *
 * It is in FullProbeSuite: only the full profiles run it (probe-payara-server-managed, probe-payara-micro-remote),
 * see README.md of the module.
 */
@Category(FullProbeSuite.class)
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiAColdStartIT extends ProbeClientApiITBase {

    @Deployment(testable = true)
    public static WebArchive createDeployment() {
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient");
    }

    @ArquillianResource
    private URL baseUrl;

    private ExpectedWarnings warnings;

    private final List<ProbeClientMethodHandle> registered = new ArrayList<>();

    @Before
    public void setUp() {
        warnings = expectWarningsOfSuiteListeners();
    }

    @After
    public void tearDown() throws Exception {
        try {
            warnings.close();
        } finally {
            disableAll(registered);
            resetLevels();
        }
    }

    @Test
    public void aRegistrationBeforeProviderExistsFailsUntilLevelRaised() throws Exception {
        setModuleLevel("http-service", "OFF");

        boolean rejected;
        try {
            Collection<ProbeClientMethodHandle> early = mediator().registerListener(new HttpServiceListener());
            disableAll(early);
            rejected = false;
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Probe is not yet registered"));
            rejected = true;
        }
        assumeTrue("providers already processed at server start; cold-start precondition not met", rejected);

        // The product warns once per listener class that its probes are not served (yet); the warning is the
        // expected one and is kept out of the server log by the test.
        assertEquals(1, warnings.notServed("HttpServiceListener"));

        setModuleLevel("jvm", "LOW");
        setModuleLevel("http-service", "HIGH");
        registered.addAll(mediator().registerListener(new HttpServiceListener()));
        awaitFirstDelivery(() -> assertEquals(200, ping(baseUrl)),
                () -> !pingCalls(HttpServiceListener.NAME, "requestEndEvent").isEmpty());
        assertEquals(200, ping(baseUrl));
        settle();

        assertEquals("one request start for the ping after the first delivery", 1,
                pingCalls(HttpServiceListener.NAME, "requestStartEvent").size());
        assertEquals("one request end for the ping after the first delivery", 1,
                pingCalls(HttpServiceListener.NAME, "requestEndEvent").size());
        assertEquals("the retry succeeds without a second warning", 1, warnings.notServed("HttpServiceListener"));
    }
}
