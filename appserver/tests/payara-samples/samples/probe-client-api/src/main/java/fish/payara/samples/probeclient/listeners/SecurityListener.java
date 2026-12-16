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
package fish.payara.samples.probeclient.listeners;

import fish.payara.samples.probeclient.Recorder;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;

/**
 * Plain client listener for the security probes that fire when an application with an EJB and a protected
 * servlet is deployed and undeployed: {@code web} (security manager and policy of the web module),
 * {@code ejbpolicy} (policy of the EJB module) and {@code ejb} (security manager of the bean). Three provider
 * interfaces, so three handles.
 */
public class SecurityListener {

    public static final String NAME = "SecurityListener";

    @ProbeListener("glassfish:security:ejbpolicy:policyCreationStartedEvent")
    public void ejbPolicyCreationStarted(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "ejbpolicy.policyCreationStarted", appName);
    }

    @ProbeListener("glassfish:security:ejbpolicy:policyCreationEndedEvent")
    public void ejbPolicyCreationEnded(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "ejbpolicy.policyCreationEnded", appName);
    }

    @ProbeListener("glassfish:security:ejbpolicy:policyCreationEvent")
    public void ejbPolicyCreation(@ProbeParam("contextId") String contextId) {
        Recorder.record(NAME, "ejbpolicy.policyCreation", contextId);
    }

    @ProbeListener("glassfish:security:web:policyCreationStartedEvent")
    public void webPolicyCreationStarted(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "web.policyCreationStarted", appName);
    }

    @ProbeListener("glassfish:security:web:policyCreationEndedEvent")
    public void webPolicyCreationEnded(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "web.policyCreationEnded", appName);
    }

    @ProbeListener("glassfish:security:web:policyCreationEvent")
    public void webPolicyCreation(@ProbeParam("contextId") String contextId) {
        Recorder.record(NAME, "web.policyCreation", contextId);
    }

    @ProbeListener("glassfish:security:web:securityManagerCreationEvent")
    public void webSecurityManagerCreation(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "web.securityManagerCreation", appName);
    }

    @ProbeListener("glassfish:security:web:policyDestructionEvent")
    public void webPolicyDestruction(@ProbeParam("contextId") String contextId) {
        Recorder.record(NAME, "web.policyDestruction", contextId);
    }

    @ProbeListener("glassfish:security:web:securityManagerDestructionEvent")
    public void webSecurityManagerDestruction(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "web.securityManagerDestruction", appName);
    }

    @ProbeListener("glassfish:security:ejb:securityManagerCreationEvent")
    public void ejbSecurityManagerCreation(@ProbeParam("appName") String appName) {
        Recorder.record(NAME, "ejb.securityManagerCreation", appName);
    }

    @ProbeListener("glassfish:security:ejb:policyDestructionEvent")
    public void ejbPolicyDestruction(@ProbeParam("contextId") String contextId) {
        Recorder.record(NAME, "ejb.policyDestruction", contextId);
    }
}
