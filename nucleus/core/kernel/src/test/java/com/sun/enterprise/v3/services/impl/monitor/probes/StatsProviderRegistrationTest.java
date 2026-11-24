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

package com.sun.enterprise.v3.services.impl.monitor.probes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.sun.enterprise.v3.services.impl.monitor.stats.ConnectionQueueStatsProvider;
import com.sun.enterprise.v3.services.impl.monitor.stats.ConnectionQueueStatsProviderGlobal;
import com.sun.enterprise.v3.services.impl.monitor.stats.FileCacheStatsProvider;
import com.sun.enterprise.v3.services.impl.monitor.stats.FileCacheStatsProviderGlobal;
import com.sun.enterprise.v3.services.impl.monitor.stats.KeepAliveStatsProvider;
import com.sun.enterprise.v3.services.impl.monitor.stats.KeepAliveStatsProviderGlobal;
import com.sun.enterprise.v3.services.impl.monitor.stats.ThreadPoolStatsProvider;
import com.sun.enterprise.v3.services.impl.monitor.stats.ThreadPoolStatsProviderGlobal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.client.FlashlightProbeClientMediator;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The connection queue, file cache, keep-alive and thread pool statistics providers, registered through the real
 * client mediator: the registration succeeds, and a fired probe changes the statistic of the provider that listens
 * to it.
 */
public class StatsProviderRegistrationTest {

    private final FlashlightProbeClientMediator mediator = new FlashlightProbeClientMediator();

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Before
    public void interfacesAreKnown() {
        FlashlightUtils.setMonitoringEnabled(true);
        assertTrue(ProbeDispatchers.isMigrated(ConnectionQueueProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(FileCacheProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(KeepAliveProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(ThreadPoolProbeProvider.class));
    }

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
        handles.clear();
    }

    @Test
    public void connectionAcceptedProbeChangesTheTotalConnectionsCount() {
        ConnectionQueueStatsProvider stats = new ConnectionQueueStatsProvider("contract");
        register(stats);

        ProbeDispatchers.get(ConnectionQueueProbeProvider.class).connectionAcceptedEvent("contract", 7, "127.0.0.1");

        assertEquals(1, stats.getTotalConnectionsCount().getCount());
    }

    @Test
    public void fileCacheHeapProbeChangesTheHeapSizeByTheFiredSize() {
        FileCacheStatsProvider stats = new FileCacheStatsProvider("contract");
        register(stats);

        ProbeDispatchers.get(FileCacheProbeProvider.class).addHeapSizeEvent("contract", 42L);

        assertEquals(42, stats.getHeapSize().getCount());
    }

    @Test
    public void keepAliveHitProbeChangesTheHitsCount() {
        KeepAliveStatsProvider stats = new KeepAliveStatsProvider("contract");
        register(stats);

        ProbeDispatchers.get(KeepAliveProbeProvider.class).incrementCountHitsEvent("contract");

        assertEquals(1, stats.getHitsCount().getCount());
    }

    @Test
    public void threadDispatchedProbeChangesTheBusyThreadsCount() {
        ThreadPoolStatsProvider stats = new ThreadPoolStatsProvider("contract");
        register(stats);

        ProbeDispatchers.get(ThreadPoolProbeProvider.class).threadDispatchedFromPoolEvent("contract", 9L);

        assertEquals(1, stats.getCurrentThreadsBusy().getCount());
    }

    /**
     * With the monitoring gate closed a bridge-route listener receives nothing, so a delivery here can only come
     * through the direct route: the dispatcher calls the provider through its interface.
     */
    @Test
    public void everyStatsProviderReceivesEachEventOnceThroughItsInterface() {
        ConnectionQueueStatsProvider connections = new ConnectionQueueStatsProvider("contract");
        ConnectionQueueStatsProviderGlobal globalConnections = new ConnectionQueueStatsProviderGlobal("");
        FileCacheStatsProvider fileCache = new FileCacheStatsProvider("contract");
        FileCacheStatsProviderGlobal globalFileCache = new FileCacheStatsProviderGlobal("");
        KeepAliveStatsProvider keepAlive = new KeepAliveStatsProvider("contract");
        KeepAliveStatsProviderGlobal globalKeepAlive = new KeepAliveStatsProviderGlobal("");
        ThreadPoolStatsProvider threadPool = new ThreadPoolStatsProvider("contract");
        ThreadPoolStatsProviderGlobal globalThreadPool = new ThreadPoolStatsProviderGlobal("");
        for (Object stats : List.of(connections, globalConnections, fileCache, globalFileCache, keepAlive,
                globalKeepAlive, threadPool, globalThreadPool)) {
            register(stats);
        }
        FlashlightUtils.setMonitoringEnabled(false);
        try {
            ProbeDispatchers.get(ConnectionQueueProbeProvider.class).connectionAcceptedEvent("contract", 7, "127.0.0.1");
            ProbeDispatchers.get(FileCacheProbeProvider.class).countHitEvent("contract");
            ProbeDispatchers.get(KeepAliveProbeProvider.class).incrementCountHitsEvent("contract");
            ProbeDispatchers.get(ThreadPoolProbeProvider.class).threadDispatchedFromPoolEvent("contract", 9L);
        } finally {
            FlashlightUtils.setMonitoringEnabled(true);
        }

        assertEquals(1, connections.getTotalConnectionsCount().getCount());
        assertEquals(1, globalConnections.getTotalConnectionsCount().getCount());
        assertEquals(1, fileCache.getHitsCount().getCount());
        assertEquals(1, globalFileCache.getHitsCount().getCount());
        assertEquals(1, keepAlive.getHitsCount().getCount());
        assertEquals(1, globalKeepAlive.getHitsCount().getCount());
        assertEquals(1, threadPool.getCurrentThreadsBusy().getCount());
        assertEquals(1, globalThreadPool.getCurrentThreadsBusy().getCount());
    }

    private Collection<ProbeClientMethodHandle> register(Object listener) {
        Collection<ProbeClientMethodHandle> bound = mediator.registerListener(listener);
        handles.addAll(bound);
        return bound;
    }
}
