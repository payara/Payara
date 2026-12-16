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
 * Plain client listener for the connector pool probes (per pool and per application) and the work management
 * probes of the resource adapters: one object over three provider interfaces.
 */
public class JcaListener {

    public static final String NAME = "JcaListener";

    @ProbeListener("glassfish:jca:connection-pool:connectionAcquiredEvent")
    public void connectionAcquiredEvent(
            @ProbeParam("poolName") String poolName,
            @ProbeParam("appName") String appName,
            @ProbeParam("moduleName") String moduleName) {
        Recorder.record(NAME, "pool.connectionAcquiredEvent", poolName, appName, moduleName);
    }

    @ProbeListener("glassfish:jca:connection-pool:connectionReleasedEvent")
    public void connectionReleasedEvent(
            @ProbeParam("poolName") String poolName,
            @ProbeParam("appName") String appName,
            @ProbeParam("moduleName") String moduleName) {
        Recorder.record(NAME, "pool.connectionReleasedEvent", poolName, appName, moduleName);
    }

    @ProbeListener("glassfish:connector-pool:applications:connectionAcquiredEvent")
    public void applicationConnectionAcquiredEvent(
            @ProbeParam("poolName") String poolName,
            @ProbeParam("appName") String appName) {
        Recorder.record(NAME, "applications.connectionAcquiredEvent", poolName, appName);
    }

    @ProbeListener("glassfish:jca:work-management:workSubmitted")
    public void workSubmitted(@ProbeParam("raName") String raName) {
        Recorder.record(NAME, "workSubmitted", raName);
    }

    @ProbeListener("glassfish:jca:work-management:workProcessed")
    public void workProcessed(@ProbeParam("raName") String raName) {
        Recorder.record(NAME, "workProcessed", raName);
    }
}
