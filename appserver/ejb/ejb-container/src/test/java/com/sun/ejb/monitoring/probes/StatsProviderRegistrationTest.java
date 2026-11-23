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

package com.sun.ejb.monitoring.probes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import com.sun.ejb.containers.StatefulSessionContainer;
import com.sun.ejb.containers.StatelessSessionContainer;
import com.sun.ejb.containers.util.pool.AbstractPool;
import com.sun.ejb.monitoring.stats.EjbCacheStatsProvider;
import com.sun.ejb.monitoring.stats.EjbCacheStatsProviderDelegate;
import com.sun.ejb.monitoring.stats.EjbPoolStatsProvider;
import com.sun.ejb.monitoring.stats.EjbTimedObjectStatsProvider;
import com.sun.ejb.monitoring.stats.SingletonBeanStatsProvider;
import com.sun.ejb.monitoring.stats.StatefulSessionBeanStatsProvider;
import com.sun.ejb.monitoring.stats.StatelessSessionBeanStatsProvider;
import com.sun.enterprise.security.EjbSecurityPolicyProbeProvider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.glassfish.ejb.security.application.EjbSecurityProbeProvider;
import org.glassfish.ejb.security.application.EjbSecurityStatsProvider;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.client.FlashlightProbeClientMediator;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The EJB statistics providers, registered through the real client mediator: the registration succeeds, and a
 * fired probe changes the statistic of the provider that listens to it.
 */
public class StatsProviderRegistrationTest {

    private static final long BEAN_ID = 1;

    private static final String INVOKER = "key";

    private static final String APP = "app";

    private static final String MODULE = "mod";

    private static final String BEAN = "bean";

    private final FlashlightProbeClientMediator mediator = new FlashlightProbeClientMediator();

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Before
    public void interfacesAreKnown() {
        FlashlightUtils.setMonitoringEnabled(true);
        assertTrue(ProbeDispatchers.isMigrated(EjbMonitoringProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(EjbCacheProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(EjbPoolProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(EjbTimedObjectProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(EjbSecurityProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(EjbSecurityPolicyProbeProvider.class));
    }

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
        handles.clear();
    }

    @Test
    public void beanCreatedProbeChangesTheCreateCount() {
        SingletonBeanStatsProvider stats = new SingletonBeanStatsProvider(BEAN_ID, INVOKER, APP, MODULE, BEAN);
        register(stats);

        ProbeDispatchers.get(EjbMonitoringProbeProvider.class).ejbBeanCreatedEvent(BEAN_ID, APP, MODULE, BEAN);

        assertEquals(1, stats.getCreateCount().getCount());
    }

    @Test
    public void statelessBeanCreatedProbeChangesTheCreateCount() {
        StatelessSessionBeanStatsProvider stats = new StatelessSessionBeanStatsProvider(
                mock(StatelessSessionContainer.class), BEAN_ID, INVOKER, APP, MODULE, BEAN);
        register(stats);

        ProbeDispatchers.get(EjbMonitoringProbeProvider.class).ejbBeanCreatedEvent(BEAN_ID, APP, MODULE, BEAN);

        assertEquals(1, stats.getCreateCount().getCount());
    }

    @Test
    public void methodReadyProbeChangesTheMethodReadyCount() {
        StatefulSessionBeanStatsProvider stats = new StatefulSessionBeanStatsProvider(
                mock(StatefulSessionContainer.class), BEAN_ID, INVOKER, APP, MODULE, BEAN);
        register(stats);

        ProbeDispatchers.get(EjbMonitoringProbeProvider.class).methodReadyAddEvent(BEAN_ID, APP, MODULE, BEAN);

        assertEquals(1, stats.getMethodReadyCount().getCurrent());
    }

    @Test
    public void passivatedProbeChangesThePassiveCount() {
        StatefulSessionBeanStatsProvider stats = new StatefulSessionBeanStatsProvider(
                mock(StatefulSessionContainer.class), BEAN_ID, INVOKER, APP, MODULE, BEAN);
        register(stats);

        ProbeDispatchers.get(EjbCacheProbeProvider.class).ejbBeanPassivatedEvent(BEAN_ID, APP, MODULE, BEAN, true);

        assertEquals(1, stats.getPassiveCount().getCurrent());
    }

    @Test
    public void expiredSessionsProbeChangesTheRemovedCountByTheFiredNumber() {
        EjbCacheStatsProvider stats = new EjbCacheStatsProvider(mock(EjbCacheStatsProviderDelegate.class), BEAN_ID,
                INVOKER, APP, MODULE, BEAN);
        register(stats);

        ProbeDispatchers.get(EjbCacheProbeProvider.class).ejbExpiredSessionsRemovedEvent(BEAN_ID, APP, MODULE, BEAN, 5L);

        assertEquals(5, stats.getNumExpiredSessionsRemoved().getCount());
    }

    @Test
    public void objectAddedProbeChangesTheCreatedCount() {
        EjbPoolStatsProvider stats = new EjbPoolStatsProvider(mock(AbstractPool.class), BEAN_ID, INVOKER, APP, MODULE,
                BEAN);
        register(stats);

        ProbeDispatchers.get(EjbPoolProbeProvider.class).ejbObjectAddedEvent(BEAN_ID, APP, MODULE, BEAN);

        assertEquals(1, stats.getTotalBeansCreated().getCount());
    }

    @Test
    public void timerCreatedProbeChangesTheCreatedCount() {
        EjbTimedObjectStatsProvider stats = new EjbTimedObjectStatsProvider(INVOKER, APP, MODULE, BEAN);
        register(stats);

        ProbeDispatchers.get(EjbTimedObjectProbeProvider.class).ejbTimerCreatedEvent();

        assertEquals(1, stats.getNumTimersCreated().getCount());
    }

    @Test
    public void securityManagerProbeChangesTheCountOfTheEjbInterface() {
        EjbSecurityStatsProvider stats = new EjbSecurityStatsProvider();
        register(stats);

        ProbeDispatchers.get(EjbSecurityProbeProvider.class).securityManagerCreationEvent(APP);

        assertEquals(1, stats.getSecurityManagerCount().getCount());
    }

    @Test
    public void policyCreationProbeChangesTheCountOfThePolicyInterface() {
        EjbSecurityStatsProvider stats = new EjbSecurityStatsProvider();
        register(stats);

        ProbeDispatchers.get(EjbSecurityPolicyProbeProvider.class).policyCreationEvent("ctx");

        assertEquals(1, stats.getPolicyConfigurationCount().getCount());
    }

    private Collection<ProbeClientMethodHandle> register(Object listener) {
        Collection<ProbeClientMethodHandle> bound = mediator.registerListener(listener);
        handles.addAll(bound);
        return bound;
    }
}
