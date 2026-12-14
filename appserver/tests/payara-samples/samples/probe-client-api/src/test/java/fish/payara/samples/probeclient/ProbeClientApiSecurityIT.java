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
import fish.payara.samples.probeclient.listeners.RealmListener;
import fish.payara.samples.probeclient.listeners.SecurityListener;
import fish.payara.samples.probesecured.SecuredBean;
import fish.payara.samples.probesecured.SecuredServlet;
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
import java.util.ArrayList;
import java.util.List;

import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsAsset;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.adminSettingsResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.awaitCondition;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.createAuthRealm;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deleteAuthRealm;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.deployResource;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.disableAll;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.get;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.mediator;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.monitoringCount;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.resetLevels;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.setModuleLevel;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.settle;
import static fish.payara.samples.probeclient.ProbeClientApiSupport.undeploy;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The migrated security probes: deploying and undeploying an application with an EJB and a protected servlet
 * fires the {@code web}, {@code ejbpolicy} and {@code ejb} probes at a client listener, and adding and removing
 * an authentication realm fires the {@code realm} probes, which the stats provider counts in the monitoring tree.
 * The realm probes are about realms being added and removed, not about logins.
 */
@RunWith(PayaraArquillianTestRunner.class)
public class ProbeClientApiSecurityIT extends ProbeClientApiITBase {

    private static final String SECURED_NAME = "probe-security-app";
    private static final String SECURED_RESOURCE = "secured.war";
    private static final String REALM_NAME = "probe-realm";
    private static final String REALM_NODE = "server/security/realm";

    @ArquillianResource
    private URL baseUrl;

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Deployment(testable = true)
    public static WebArchive createDeployment() throws IOException {
        WebArchive secured = ShrinkWrap.create(WebArchive.class, SECURED_RESOURCE)
                .addClasses(SecuredBean.class, SecuredServlet.class)
                .addAsWebInfResource(new StringAsset("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                        + "<payara-web-app>"
                        + "<security-role-mapping><role-name>probe-role</role-name>"
                        + "<group-name>probe-group</group-name></security-role-mapping>"
                        + "</payara-web-app>"), "payara-web.xml");
        byte[] securedBytes = secured.as(ZipExporter.class).exportAsInputStream().readAllBytes();
        return probeWebArchive()
                .addPackages(true, "fish.payara.samples.probeclient")
                .addAsResource(adminSettingsAsset(), adminSettingsResource())
                .addAsResource(new ByteArrayAsset(securedBytes), SECURED_RESOURCE);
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
                undeploy(SECURED_NAME);
            } catch (IllegalStateException notDeployed) {
                // the test did not deploy it, or already removed it
            }
            try {
                deleteAuthRealm(REALM_NAME);
            } catch (IllegalStateException notCreated) {
                // the test did not create it, or already removed it
            }
        } finally {
            resetLevels();
        }
    }

    private static List<Call> calls(String listener, String probe) {
        return Recorder.calls(listener, probe);
    }

    /** The calls of the probe made for the secured application: the argument names the application. */
    private static List<Call> securedCalls(String probe) {
        List<Call> result = new ArrayList<>();
        for (Call call : calls(SecurityListener.NAME, probe)) {
            if (String.valueOf(call.argument(0)).contains(SECURED_NAME)) {
                result.add(call);
            }
        }
        return result;
    }

    private static boolean delivered(String probe) {
        return !securedCalls(probe).isEmpty();
    }

    @Test
    public void deployAndUndeployOfAnApplicationWithEjbAndProtectedServletFireWebAndEjbPolicyProbes()
            throws Exception {
        // a module level change makes the monitoring bootstrap read the manifests, so the interfaces are known
        setModuleLevel("security", "HIGH");
        handles.addAll(mediator().registerListener(new SecurityListener()));

        deployResource(SECURED_RESOURCE, SECURED_NAME, "/secured");
        awaitCondition(() -> delivered("web.policyCreation") && delivered("ejbpolicy.policyCreation"));
        settle();

        // each creation phase fires once for the application, for the web module and for the EJB module
        assertEquals(1, securedCalls("web.policyCreationStarted").size());
        assertEquals(1, securedCalls("web.policyCreationEnded").size());
        assertEquals(1, securedCalls("web.policyCreation").size());
        assertEquals(1, securedCalls("ejbpolicy.policyCreationStarted").size());
        assertEquals(1, securedCalls("ejbpolicy.policyCreationEnded").size());
        assertEquals(1, securedCalls("ejbpolicy.policyCreation").size());
        assertEquals(1, securedCalls("web.securityManagerCreation").size());
        // the EJB security manager is created per bean and named by the bean
        assertEquals(1, calls(SecurityListener.NAME, "ejb.securityManagerCreation").stream()
                .filter(call -> "SecuredBean".equals(call.argument(0))).count());

        // the protected servlet is deployed and asks for authentication
        assertEquals(401, get(new URL(baseUrl, "/secured/"), "secured").statusCode());

        Recorder.clear();
        undeploy(SECURED_NAME);
        awaitCondition(() -> delivered("web.policyDestruction"));
        settle();
        assertTrue(delivered("web.policyDestruction"));
        assertTrue(delivered("web.securityManagerDestruction"));
        assertTrue(delivered("ejb.policyDestruction"));
    }

    @Test
    public void realmProbesReachAListenerAndTheStatsProviderCountsWhatTheListenerSees() throws Exception {
        setModuleLevel("security", "HIGH");
        handles.addAll(mediator().registerListener(new RealmListener()));
        awaitCondition(() -> {
            try {
                return monitoringCount(REALM_NODE, "realmcount") != null;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        long before = count();

        createAuthRealm(REALM_NAME);
        awaitCondition(() -> !calls(RealmListener.NAME, "realmAdded").isEmpty());
        awaitCondition(() -> countValue() == before + 1);
        settle();
        List<Call> added = calls(RealmListener.NAME, "realmAdded");
        assertEquals(1, added.size());
        assertEquals(REALM_NAME, added.get(0).argument(0));
        assertEquals(before + 1, count());
        assertTrue(calls(RealmListener.NAME, "realmRemoved").isEmpty());

        deleteAuthRealm(REALM_NAME);
        awaitCondition(() -> !calls(RealmListener.NAME, "realmRemoved").isEmpty());
        awaitCondition(() -> countValue() == before);
        settle();
        List<Call> removed = calls(RealmListener.NAME, "realmRemoved");
        assertEquals(1, removed.size());
        assertEquals(REALM_NAME, removed.get(0).argument(0));
        assertEquals(1, calls(RealmListener.NAME, "realmAdded").size());
        assertEquals(before, count());
    }

    private static long countValue() {
        try {
            Long value = monitoringCount(REALM_NODE, "realmcount");
            return value == null ? Long.MIN_VALUE : value;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long count() throws Exception {
        Long value = monitoringCount(REALM_NODE, "realmcount");
        assertNotNull(REALM_NODE + " realmcount is not in the monitoring tree", value);
        return value;
    }
}
