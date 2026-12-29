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
 * Plain client listener for the EJB probes: the method, bean and timer events of the bean provider ({@code bean})
 * and the timer provider ({@code timers}). Two provider interfaces, so two handles. It is registered without a
 * key, so it sees the events of every bean of the server.
 */
public class EjbListener {

    public static final String NAME = "EjbListener";

    @ProbeListener("glassfish:ejb:bean:methodStartEvent")
    public void methodStart(@ProbeParam("beanId") long beanId, @ProbeParam("appName") String appName,
            @ProbeParam("modName") String modName, @ProbeParam("ejbName") String ejbName,
            @ProbeParam("method") String method) {
        Recorder.record(NAME, "methodStart", ejbName, method, modName);
    }

    @ProbeListener("glassfish:ejb:bean:methodEndEvent")
    public void methodEnd(@ProbeParam("beanId") long beanId, @ProbeParam("appName") String appName,
            @ProbeParam("modName") String modName, @ProbeParam("ejbName") String ejbName,
            @ProbeParam("exception") Throwable exception, @ProbeParam("method") String method) {
        Recorder.record(NAME, "methodEnd", ejbName, method, exception, modName);
    }

    @ProbeListener("glassfish:ejb:bean:beanCreatedEvent")
    public void beanCreated(@ProbeParam("beanId") long beanId, @ProbeParam("appName") String appName,
            @ProbeParam("modName") String modName, @ProbeParam("ejbName") String ejbName) {
        Recorder.record(NAME, "beanCreated", ejbName, modName);
    }

    @ProbeListener("glassfish:ejb:bean:beanDestroyedEvent")
    public void beanDestroyed(@ProbeParam("beanId") long beanId, @ProbeParam("appName") String appName,
            @ProbeParam("modName") String modName, @ProbeParam("ejbName") String ejbName) {
        Recorder.record(NAME, "beanDestroyed", ejbName, modName);
    }

    @ProbeListener("glassfish:ejb:timers:timerCreatedEvent")
    public void timerCreated() {
        Recorder.record(NAME, "timerCreated");
    }

    @ProbeListener("glassfish:ejb:timers:timerDeliveredEvent")
    public void timerDelivered() {
        Recorder.record(NAME, "timerDelivered");
    }
}
