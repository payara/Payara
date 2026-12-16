/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 1997-2013 Oracle and/or its affiliates. All rights reserved.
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
 * Oracle designates this particular file as subject to the "Classpath"
 * exception as provided by Oracle in the GPL Version 2 section of the License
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
// Portions Copyright 2019-2026 Payara Foundation and/or its affiliates

package org.glassfish.flashlight.impl.provider;

import com.sun.enterprise.config.serverbeans.MonitoringService;
import com.sun.enterprise.util.ObjectAnalyzer;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.dispatch.AbstractProbeDispatch;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.dispatch.KeyedDispatch;
import org.glassfish.flashlight.provider.ProbeProviderEventListener;
import org.glassfish.flashlight.provider.ProbeProviderFactory;
import org.jvnet.hk2.annotations.Service;

import org.glassfish.hk2.api.PostConstruct;
import org.glassfish.hk2.api.ServiceLocator;

import jakarta.inject.Inject;

/**
 * Hands out the generated dispatchers of the probe provider interfaces.
 *
 * @author Mahesh Kannan
 * @author Byron Nevins
 * @author Prashanth Abbagani
 */
@Service
public class FlashlightProbeProviderFactory
        implements ProbeProviderFactory, PostConstruct {
    @Inject
    //Named(ServerEnvironment.DEFAULT_INSTANCE_NAME)
    MonitoringService monitoringServiceConfig;

    @Inject
    ServiceLocator habitat;

    private List<ProbeProviderEventListener> listeners = new ArrayList<ProbeProviderEventListener>();

    private static final Logger logger = FlashlightLoggerInfo.getLogger();

    public void postConstruct() {
        FlashlightUtils.initialize(habitat, monitoringServiceConfig);
    }

    public void monitoringEnabledChanged(boolean newValue) {
        FlashlightUtils.setMonitoringEnabled(newValue);
    }

    public <T> T getProbeProvider(Class<T> providerClazz)
            throws InstantiationException, IllegalAccessException {
        return getProbeProvider(providerClazz, null);
    }

    /**
     * @return the dispatcher of the generated probe provider interface, the keyed one when
     * {@code invokerId} is given
     * @throws IllegalArgumentException when the class has no generated dispatcher: a probe
     * provider must be an interface compiled with the flashlight-dispatch-generator annotation
     * processor, probe provider classes are not supported any more
     */
    public <T> T getProbeProvider(Class<T> providerClazz, String invokerId)
            throws InstantiationException, IllegalAccessException {

        if (providerClazz == null) {
            throw new NullPointerException("providerClazz cannot be null");
        }

        if (!ProbeDispatchers.isMigrated(providerClazz)) {
            throw new IllegalArgumentException(providerClazz.getName()
                    + " is not a generated probe provider: it needs a generated dispatcher class "
                    + providerClazz.getName() + "_Dispatch. Declare the probe provider as a top-level interface"
                    + " annotated with @ProbeProvider and compile it with the flashlight-dispatch-generator"
                    + " annotation processor; probe provider classes are not supported because the Flashlight"
                    + " agent that served them was removed");
        }
        return migratedProvider(providerClazz, invokerId);
    }

    public <T> T getProbeProvider(String moduleName, String providerName, String appName,
                                  Class<T> clazz)
            throws InstantiationException, IllegalAccessException {

        return getProbeProvider(clazz, null);
    }

    /**
     * The probes of a migrated provider are in the dispatcher catalog (built by the isMigrated
     * call), and the caller gets the dispatcher, which implements the provider interface.
     */
    private <T> T migratedProvider(Class<T> providerClazz, String invokerId) {
        if (logger.isLoggable(Level.FINE)) {
            logger.log(Level.FINE, "Probe provider {0} is migrated, returning its dispatcher (keyed: {1})",
                    new Object[]{providerClazz.getName(), invokerId != null});
        }
        return invokerId == null ? ProbeDispatchers.get(providerClazz) : KeyedDispatch.get(providerClazz, invokerId);
    }

    public void unregisterProbeProvider(Object probeProvider) {
        if (probeProvider instanceof AbstractProbeDispatch) {
            KeyedDispatch.release(probeProvider);
        }
    }

    @Override
    public void addProbeProviderEventListener(ProbeProviderEventListener listener) {
        listeners.add(listener);
    }

    @Override
    public void removeProbeProviderEventListener(ProbeProviderEventListener listener) {
        listeners.remove(listener);
    }

    @Override
	public String toString() {
		return ObjectAnalyzer.toString(this);
	}
}
