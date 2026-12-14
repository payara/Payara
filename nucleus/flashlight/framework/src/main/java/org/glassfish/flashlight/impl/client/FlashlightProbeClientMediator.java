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
// Portions Copyright 2026 Payara Foundation and/or its affiliates
package org.glassfish.flashlight.impl.client;

/*
 * BOOBY TRAP SITTING RIGHT HERE!!! There is a ProbeListener in
 * org.glassfish.flashlight.client -- don't use that one or everything will
 * fail! Do not use this import --> import org.glassfish.flashlight.client.* -->
 * import individually instead!!
 */
import com.sun.enterprise.util.LocalStringManagerImpl;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.glassfish.flashlight.client.ProbeClientMediator;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.dispatch.KeyedDispatch;
import org.glassfish.flashlight.provider.FlashlightProbe;
import org.glassfish.hk2.api.PostConstruct;
import org.jvnet.hk2.annotations.Service;

/**
 * @author Mahesh Kannan Date: Jan 27, 2008
 * @author Byron Nevins, significant rewrite/refactor August 2009
 */
@Service
public class FlashlightProbeClientMediator
        implements ProbeClientMediator, PostConstruct {

    private static final Logger logger =
            FlashlightLoggerInfo.getLogger();
    public final static LocalStringManagerImpl localStrings =
            new LocalStringManagerImpl(FlashlightProbeClientMediator.class);
    private static FlashlightProbeClientMediator _me = new FlashlightProbeClientMediator();

    private static final ClassValue<AtomicBoolean> UNSERVED_WARNED = new ClassValue<AtomicBoolean>() {
        @Override
        protected AtomicBoolean computeValue(Class<?> type) {
            return new AtomicBoolean();
        }
    };

    @Override
    public void postConstruct() {
        FlashlightProbeClientMediator.initMe(this);
    }

    private static void initMe(FlashlightProbeClientMediator me) {
        _me = me;
    }

    public static FlashlightProbeClientMediator getInstance() {
        return _me;
    }

    @Override
    public Collection<ProbeClientMethodHandle> registerListener(Object listener) {
        return (registerListener(listener, null));
    }

    @Override
    public Collection<ProbeClientMethodHandle> registerListener(Object listener, String invokerId) {

        // Phase 1: validate everything; nothing is added to a dispatcher
        List<ProbeClientMethodHandle> handles = invokerId == null
                ? ProbeDispatchers.bindListener(listener)
                : KeyedDispatch.bindListener(listener, invokerId);
        List<String> unserved = unservedProbes(listener);
        if (!unserved.isEmpty()) {
            warnOncePerClass(listener.getClass(), unserved);
            throw new RuntimeException(localStrings.getLocalString("probeNotRegistered",
                    "Probe is not registered: {0}", unserved.get(0)));
        }

        // Phase 2: register; on failure undo what was done
        List<ProbeClientMethodHandle> pcms = new ArrayList<>(handles.size());
        try {
            for (ProbeClientMethodHandle handle : handles) {
                handle.enable();
                pcms.add(handle);
            }
        }
        catch (RuntimeException ex) {
            for (ProbeClientMethodHandle handle : pcms) {
                try {
                    handle.disable();
                }
                catch (RuntimeException ignored) {
                    // best effort, the original failure is the one to report
                }
            }
            throw ex;
        }
        return pcms;
    }

    /**
     * The probe strings of the @ProbeListener methods that no generated provider serves: the
     * probe belongs to a provider that is no generated interface, or that is not known yet.
     */
    private static List<String> unservedProbes(Object listener) {
        Set<String> result = new TreeSet<>();
        for (Method method : listener.getClass().getMethods()) {
            ProbeListener probeAnn = method.getAnnotation(ProbeListener.class);
            if (probeAnn == null || method.isBridge() || method.isSynthetic()) {
                continue;
            }
            String probeString = probeAnn.value();
            if (probeString != null && !ProbeDispatchers.isMigratedProbe(probeString)) {
                result.add(probeString);
            }
        }
        return new ArrayList<>(result);
    }

    private static void warnOncePerClass(Class<?> listenerClass, List<String> probes) {
        if (UNSERVED_WARNED.get(listenerClass).compareAndSet(false, true)) {
            logger.log(Level.WARNING, FlashlightLoggerInfo.LISTENER_PROBES_NOT_SERVED,
                    new Object[]{listenerClass.getName(), String.join(", ", probes)});
        }
    }

    /**
     * Kept for source compatibility. Probes are delivered by generated dispatchers, no class is
     * transformed any more.
     */
    @Override
    public void transformProbes(Object listener, List<FlashlightProbe> probes) {
    }
}
