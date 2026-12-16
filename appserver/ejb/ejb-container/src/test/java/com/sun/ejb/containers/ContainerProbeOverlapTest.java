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

package com.sun.ejb.containers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import com.sun.ejb.monitoring.probes.EjbMonitoringProbeProvider;
import com.sun.ejb.monitoring.probes.EjbTimedObjectProbeProvider;
import com.sun.ejb.monitoring.stats.EjbMonitoringStatsProvider;
import com.sun.ejb.monitoring.stats.EjbMonitoringUtils;
import com.sun.ejb.monitoring.stats.EjbTimedObjectStatsProvider;
import com.sun.enterprise.deployment.Application;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.glassfish.deployment.common.ModuleDescriptor;
import org.glassfish.ejb.deployment.descriptor.EjbBundleDescriptorImpl;
import org.glassfish.ejb.deployment.descriptor.EjbDescriptor;
import org.glassfish.external.probe.provider.StatsProviderInfo;
import org.glassfish.external.probe.provider.StatsProviderManager;
import org.glassfish.external.probe.provider.StatsProviderManagerDelegate;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.dispatch.KeyedDispatch;
import org.glassfish.flashlight.impl.provider.FlashlightProbeProviderFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Redeploy at container level: the monitoring of a second container of the same bean registers its
 * listeners while the first container is still registered, and the first container is released
 * afterwards. The container code is the real one (key, registration, release); only the container
 * itself is not constructed. Both containers have the same unique id, as a bean has after a redeploy.
 */
public class ContainerProbeOverlapTest {

    private static final long UNIQUE_ID = 4711;

    private final List<BaseContainer> containers = new ArrayList<>();
    private final KeyedDelegate delegate = new KeyedDelegate();

    @BeforeClass
    public static void initializeFlashlight() {
        FlashlightUtils.setMonitoringEnabled(true);
    }

    @Before
    public void installTheDelegate() {
        StatsProviderManager.setStatsProviderManagerDelegate(delegate);
        ProbeDispatchers.isMigrated(EjbMonitoringProbeProvider.class);
        ProbeDispatchers.isMigrated(EjbTimedObjectProbeProvider.class);
    }

    @After
    public void releaseEverything() {
        for (BaseContainer container : containers) {
            container.unregisterProbeListeners();
        }
        containers.clear();
        delegate.disableAll();
    }

    @Test
    public void listenersOfTheNewContainerStillReceiveEventsWhenTheOldContainerIsReleasedAfterwards() throws Exception {
        BaseContainer old = register(EjbMonitoringUtils.nextDeploymentToken());
        BaseContainer replacement = register(EjbMonitoringUtils.nextDeploymentToken());

        old.unregisterProbeListeners();

        fireBeanCreated(replacement);
        fireTimerCreated(replacement);
        fireBeanCreated(replacement);
        assertEquals(2, beanCreated(replacement));
        assertEquals(1, timersCreated(replacement));
    }

    @Test
    public void eachContainerCountsOnlyItsOwnEvents() throws Exception {
        BaseContainer first = register(EjbMonitoringUtils.nextDeploymentToken());
        BaseContainer second = register(EjbMonitoringUtils.nextDeploymentToken());

        fireBeanCreated(first);
        fireTimerCreated(first);
        fireBeanCreated(second);
        fireBeanCreated(second);

        assertEquals(1, beanCreated(first));
        assertEquals(1, timersCreated(first));
        assertEquals(2, beanCreated(second));
        assertEquals(0, timersCreated(second));
    }

    @Test
    public void theReleasedContainerStopsCountingAndItsDispatcherIsGone() throws Exception {
        BaseContainer old = register(EjbMonitoringUtils.nextDeploymentToken());
        fireBeanCreated(old);
        EjbMonitoringProbeProvider oldNotifier = old.ejbProbeNotifier;

        old.unregisterProbeListeners();
        fireBeanCreated(old);

        assertEquals(1, beanCreated(old));
        String key = old.containerInfo.invokerId;
        Object fresh = KeyedDispatch.get(EjbMonitoringProbeProvider.class, key);
        try {
            assertNotSame("the released dispatcher must not be in the keyed registry", oldNotifier, fresh);
        } finally {
            KeyedDispatch.release(fresh);
        }
    }

    /** Why the token exists: with the same key for both containers, the old release dropped the new listeners. */
    @Test
    public void withoutTheTokenTheReleaseOfTheOldContainerWouldDropTheNewListeners() throws Exception {
        long sameToken = EjbMonitoringUtils.nextDeploymentToken();
        BaseContainer old = register(sameToken);
        BaseContainer replacement = register(sameToken);
        assertSame(old.ejbProbeNotifier, replacement.ejbProbeNotifier);

        old.unregisterProbeListeners();
        fireBeanCreated(replacement);

        assertEquals(0, beanCreated(replacement));
    }

    @Test
    public void aFailingUnregisterDoesNotSkipTheOtherReleases() throws Exception {
        BaseContainer container = register(EjbMonitoringUtils.nextDeploymentToken());
        EjbMonitoringStatsProvider failing = new EjbMonitoringStatsProvider(UNIQUE_ID, container.containerInfo.invokerId,
                "app", "mod.jar", "Bean") {
            @Override
            public void unregister() {
                throw new IllegalStateException("expected by the test");
            }
        };
        container.ejbProbeListener = failing;
        EjbTimedObjectStatsProvider timers = container.timerProbeListener;
        EjbTimedObjectProbeProvider timerNotifier = container.timerProbeNotifier;

        container.unregisterProbeListeners();

        Object freshTimer = KeyedDispatch.get(EjbTimedObjectProbeProvider.class, container.containerInfo.invokerId);
        try {
            assertNotSame("the timer dispatcher is released although the first step failed", timerNotifier, freshTimer);
        } finally {
            KeyedDispatch.release(freshTimer);
        }
        timerNotifier.ejbTimerCreatedEvent();
        assertEquals(0, timers.getNumTimersCreated().getCount());
    }

    @Test
    public void aContainerThatRegisteredNothingOrOnlyPartCanBeReleasedRepeatedly() throws Exception {
        BaseContainer nothing = newContainer(EjbMonitoringUtils.nextDeploymentToken());
        nothing.unregisterProbeListeners();
        nothing.unregisterProbeListeners();

        BaseContainer part = newContainer(EjbMonitoringUtils.nextDeploymentToken());
        part.createMonitoringRegistry();
        part.unregisterProbeListeners();
        part.unregisterProbeListeners();
        part.ejbProbeNotifier.ejbBeanCreatedEvent(UNIQUE_ID, "app", "mod.jar", "Bean");
        assertEquals(0, beanCreated(part));
    }

    private BaseContainer register(long token) throws Exception {
        BaseContainer container = newContainer(token);
        container.createMonitoringRegistry();
        container.registerTimerMonitorableComponent();
        return container;
    }

    private BaseContainer newContainer(long token) throws Exception {
        BMCSingletonContainer container = mock(BMCSingletonContainer.class, CALLS_REAL_METHODS);

        Application application = mock(Application.class);
        doReturn(false).when(application).isVirtual();
        doReturn("app").when(application).getRegistrationName();
        ModuleDescriptor<?> module = mock(ModuleDescriptor.class);
        doReturn("mod.jar").when(module).getArchiveUri();
        EjbBundleDescriptorImpl bundle = mock(EjbBundleDescriptorImpl.class);
        doReturn(module).when(bundle).getModuleDescriptor();
        EjbDescriptor descriptor = mock(EjbDescriptor.class);
        doReturn(application).when(descriptor).getApplication();
        doReturn(bundle).when(descriptor).getEjbBundleDescriptor();
        doReturn("Bean").when(descriptor).getName();
        doReturn(UNIQUE_ID).when(descriptor).getUniqueId();

        EjbContainerUtil util = mock(EjbContainerUtil.class);
        doReturn(new FlashlightProbeProviderFactory()).when(util).getProbeProviderFactory();

        set(container, "ejbDescriptor", descriptor);
        set(container, "ejbContainerUtilImpl", util);
        set(container, "deploymentToken", token);
        set(container, "isTimedObject_", true);
        doReturn(new String[] {"method"}).when(container).getMonitoringMethodsArray();
        containers.add(container);
        return container;
    }

    private static void set(BaseContainer container, String name, Object value) throws Exception {
        Field field = BaseContainer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(container, value);
    }

    private static void fireBeanCreated(BaseContainer container) {
        container.ejbProbeNotifier.ejbBeanCreatedEvent(UNIQUE_ID, "app", "mod.jar", "Bean");
    }

    private static void fireTimerCreated(BaseContainer container) {
        container.timerProbeNotifier.ejbTimerCreatedEvent();
    }

    private static long beanCreated(BaseContainer container) {
        return container.ejbProbeListener.getCreateCount().getCount();
    }

    private static long timersCreated(BaseContainer container) {
        return container.timerProbeListener.getNumTimersCreated().getCount();
    }

    /** Registers a statistics provider the way the mediator does for a migrated provider: by key. */
    private static final class KeyedDelegate implements StatsProviderManagerDelegate {
        private final Map<Object, List<ProbeClientMethodHandle>> handles = new IdentityHashMap<>();

        @Override
        public synchronized void register(StatsProviderInfo info) {
            List<ProbeClientMethodHandle> bound = info.getInvokerId() == null
                    ? ProbeDispatchers.bindListener(info.getStatsProvider())
                    : KeyedDispatch.bindListener(info.getStatsProvider(), info.getInvokerId());
            bound.forEach(ProbeClientMethodHandle::enable);
            handles.computeIfAbsent(info.getStatsProvider(), k -> new ArrayList<>()).addAll(bound);
        }

        @Override
        public synchronized void unregister(Object statsProvider) {
            List<ProbeClientMethodHandle> bound = handles.remove(statsProvider);
            if (bound != null) {
                bound.forEach(ProbeClientMethodHandle::disable);
            }
        }

        @Override
        public boolean hasListeners(String probeString) {
            return false;
        }

        synchronized void disableAll() {
            handles.values().forEach(list -> list.forEach(ProbeClientMethodHandle::disable));
            handles.clear();
        }
    }
}
