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

import com.sun.enterprise.v3.services.impl.monitor.probes.ConnectionQueueProbeProvider;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.client.FlashlightProbeClientMediator;
import org.glassfish.grizzly.config.dom.NetworkConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The web statistics providers, registered through the real client mediator: the registration succeeds, and a fired
 * probe changes the statistic of the provider that listens to it. The web module provider has no statistics provider
 * here; the legacy-shape test covers its interface.
 */
public class StatsProviderRegistrationTest {

    private final FlashlightProbeClientMediator mediator = new FlashlightProbeClientMediator();

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Before
    public void interfacesAreKnown() {
        FlashlightUtils.setMonitoringEnabled(true);
        assertTrue(ProbeDispatchers.isMigrated(JspProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(ServletProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(SessionProbeProvider.class));
    }

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
        handles.clear();
    }

    @Test
    public void jspLoadedProbeChangesTheTotalJspCount() {
        JspStatsProvider stats = new JspStatsProvider("contract", "server");
        register(stats);

        ProbeDispatchers.get(JspProbeProvider.class).jspLoadedEvent("/index.jsp", "contract", "server");

        assertEquals(1, stats.getTotalJspCount().getCount());
    }

    @Test
    public void servletInitializedProbeChangesTheTotalServletsLoaded() {
        ServletStatsProvider stats = new ServletStatsProvider("contract", "server");
        register(stats);

        ProbeDispatchers.get(ServletProbeProvider.class).servletInitializedEvent("servlet", "contract", "server");

        assertEquals(1, stats.getTotalServletsLoaded().getCount());
    }

    @Test
    public void servletServiceProbesCountOneRequestOfTheInstance() {
        ServletStatsProvider servlet = new ServletStatsProvider("contract", "server");
        ServletInstanceStatsProvider stats = new ServletInstanceStatsProvider("servlet", "contract", "server", servlet);
        register(stats);

        ServletProbeProvider probes = ProbeDispatchers.get(ServletProbeProvider.class);
        probes.beforeServiceEvent("servlet", "contract", "server");
        probes.afterServiceEvent("servlet", 200, "contract", "server");

        assertEquals(1, stats.getCount().getCount());
    }

    @Test
    public void sessionCreatedProbeChangesTheSessionsTotal() {
        SessionStatsProvider stats = new SessionStatsProvider("contract", "server");
        register(stats);

        ProbeDispatchers.get(SessionProbeProvider.class).sessionCreatedEvent("session-1", "contract", "server");

        assertEquals(1, stats.getSessionsTotal().getCount());
    }

    @Test
    public void connectionProbesChangeTheOpenConnections() {
        HttpServiceStatsProvider stats = new HttpServiceStatsProvider("host", "http-listener-1", networkConfigWithoutListeners());
        register(stats);

        ConnectionQueueProbeProvider connections = ProbeDispatchers.get(ConnectionQueueProbeProvider.class);
        connections.connectionAcceptedEvent("http-listener-1", 1, "127.0.0.1");
        assertEquals(1, stats.getCountOpenConnections().getCount());

        connections.connectionClosedEvent("http-listener-1", 1);
        assertEquals(0, stats.getCountOpenConnections().getCount());
    }

    @Test
    public void requestProbesCountOneRequestOfTheVirtualServer() {
        HttpServiceStatsProvider stats = new HttpServiceStatsProvider("host", "http-listener-1", networkConfigWithoutListeners());
        register(stats);

        RequestProbeProvider requests = ProbeDispatchers.get(RequestProbeProvider.class);
        requests.requestStartEvent("app", "host", "server", 8080, "/ctx", "/servlet");
        requests.requestEndEvent("app", "host", "server", 8080, "/ctx", "/servlet", 200, "GET", "/uri");

        assertEquals(1, stats.getCountRequests().getCount());
        assertEquals(1, stats.getCount200().getCount());
    }

    private static NetworkConfig networkConfigWithoutListeners() {
        return (NetworkConfig) Proxy.newProxyInstance(NetworkConfig.class.getClassLoader(),
                new Class<?>[] {NetworkConfig.class}, (proxy, method, args) -> null);
    }

    private Collection<ProbeClientMethodHandle> register(Object listener) {
        Collection<ProbeClientMethodHandle> bound = mediator.registerListener(listener);
        handles.addAll(bound);
        return bound;
    }
}
