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

package org.glassfish.web.admin.monitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Delivery of the four probes of the real {@link RequestProbeProvider} through the {@code _Dispatch} and
 * {@code _ClientBridge} classes that the build generates for it: to listeners that implement the interface
 * and to a client that only carries {@code @ProbeListener} methods.
 */
public class RequestProbeProviderDeliveryTest {

    private static final List<String> FIRED = Arrays.asList(
            "start app host server 8080 /ctx /servlet",
            "end app host server 8080 /ctx /servlet 200 GET /uri",
            "received 12 host",
            "sent 34 host");

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    /** The bind of a client only resolves the probes of an interface that was seen by {@code isMigrated}. */
    @BeforeClass
    public static void initializeFlashlight() {
        FlashlightUtils.setMonitoringEnabled(true);
        assertTrue(ProbeDispatchers.isMigrated(RequestProbeProvider.class));
    }

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
    }

    @Test
    public void twoListenersReceiveEveryProbeInRegistrationOrder() {
        List<String> log = new ArrayList<>();
        listen(new Listener("a", log));
        listen(new Listener("b", log));

        fire();

        List<String> expected = new ArrayList<>();
        for (String event : FIRED) {
            expected.add("a " + event);
            expected.add("b " + event);
        }
        assertEquals(expected, log);
    }

    @Test
    public void clientBridgeReceivesEveryProbeByParameterName() {
        List<String> log = new ArrayList<>();
        listen(new Client(log));

        fire();

        assertEquals(FIRED, log);
    }

    @Test
    public void listenerAndClientReceiveTheSameEvents() {
        List<String> listenerLog = new ArrayList<>();
        List<String> clientLog = new ArrayList<>();
        listen(new Listener("a", listenerLog));
        listen(new Client(clientLog));

        fire();

        assertEquals(FIRED.size(), listenerLog.size());
        assertEquals(FIRED, clientLog);
    }

    private void listen(Object listener) {
        List<ProbeClientMethodHandle> bound = ProbeDispatchers.bindListener(listener);
        for (ProbeClientMethodHandle handle : bound) {
            handle.enable();
            handles.add(handle);
        }
    }

    private static void fire() {
        RequestProbeProvider dispatch = ProbeDispatchers.get(RequestProbeProvider.class);
        dispatch.requestStartEvent("app", "host", "server", 8080, "/ctx", "/servlet");
        dispatch.requestEndEvent("app", "host", "server", 8080, "/ctx", "/servlet", 200, "GET", "/uri");
        dispatch.dataReceivedEvent(12, "host");
        dispatch.dataSentEvent(34L, "host");
    }

    public static final class Listener implements RequestProbeProvider {

        private final String name;
        private final List<String> log;

        Listener(String name, List<String> log) {
            this.name = name;
            this.log = log;
        }

        @Override
        public void requestStartEvent(String appName, String hostName, String serverName, int serverPort,
                String contextPath, String servletPath) {
            log.add(name + " start " + appName + " " + hostName + " " + serverName + " " + serverPort + " "
                    + contextPath + " " + servletPath);
        }

        @Override
        public void requestEndEvent(String appName, String hostName, String serverName, int serverPort,
                String contextPath, String servletPath, int statusCode, String method, String uri) {
            log.add(name + " end " + appName + " " + hostName + " " + serverName + " " + serverPort + " "
                    + contextPath + " " + servletPath + " " + statusCode + " " + method + " " + uri);
        }

        @Override
        public void dataReceivedEvent(int size, String hostName) {
            log.add(name + " received " + size + " " + hostName);
        }

        @Override
        public void dataSentEvent(long size, String hostName) {
            log.add(name + " sent " + size + " " + hostName);
        }
    }

    /** Does not implement the interface: its methods are bound by probe string and parameter name. */
    public static final class Client {

        private final List<String> log;

        Client(List<String> log) {
            this.log = log;
        }

        @ProbeListener("glassfish:web:http-service:requestStartEvent")
        public void start(@ProbeParam("servletPath") String servletPath, @ProbeParam("serverPort") int serverPort,
                @ProbeParam("appName") String appName, @ProbeParam("hostName") String hostName,
                @ProbeParam("serverName") String serverName, @ProbeParam("contextPath") String contextPath) {
            log.add("start " + appName + " " + hostName + " " + serverName + " " + serverPort + " "
                    + contextPath + " " + servletPath);
        }

        @ProbeListener("glassfish:web:http-service:requestEndEvent")
        public void end(@ProbeParam("uri") String uri, @ProbeParam("method") String method,
                @ProbeParam("statusCode") int statusCode, @ProbeParam("servletPath") String servletPath,
                @ProbeParam("contextPath") String contextPath, @ProbeParam("serverPort") int serverPort,
                @ProbeParam("serverName") String serverName, @ProbeParam("hostName") String hostName,
                @ProbeParam("appName") String appName) {
            log.add("end " + appName + " " + hostName + " " + serverName + " " + serverPort + " "
                    + contextPath + " " + servletPath + " " + statusCode + " " + method + " " + uri);
        }

        @ProbeListener("glassfish:web:http-service:dataReceivedEvent")
        public void received(@ProbeParam("hostName") String hostName, @ProbeParam("size") int size) {
            log.add("received " + size + " " + hostName);
        }

        @ProbeListener("glassfish:web:http-service:dataSentEvent")
        public void sent(@ProbeParam("hostName") String hostName, @ProbeParam("size") long size) {
            log.add("sent " + size + " " + hostName);
        }
    }
}
