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

package org.glassfish.flashlight.dispatch;

import java.lang.invoke.MethodHandle;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;

/**
 * Handle of one client object on one provider, for the bridge route. The same provider can be
 * loaded by several class loaders (the four JDBC resource adapters each carry their own copy of
 * the probe interfaces), and each copy fires its own events, so the client is bridged to every
 * live copy: those known at {@code enable}, and each copy that becomes known later
 * ({@link ProbeDispatchers#isMigrated}). {@code disable} removes the bridges that this handle
 * added. A copy that goes away with its class loader takes its dispatcher and bridge with it:
 * this handle holds them only weakly and does not pin the loader.
 */
final class BridgedListenerHandle implements ProbeClientMethodHandle {

    private static final class Attachment {
        private final WeakReference<AbstractProbeDispatch<?>> dispatcher;
        private final WeakReference<Object> bridge;

        Attachment(AbstractProbeDispatch<?> dispatcher, Object bridge) {
            this.dispatcher = new WeakReference<>(dispatcher);
            this.bridge = new WeakReference<>(bridge);
        }
    }

    private final String provider;
    private final Set<String> probeStrings;
    private final Object listener;
    private final String key;
    private final int id = DispatchListenerHandle.nextId();
    private final Object lock = new Object();
    private boolean enabled;   // guarded by lock
    // guarded by lock: the bridges this handle added, by interface copy
    private final Map<Class<?>, Attachment> attached = new WeakHashMap<>();

    /**
     * @param provider the probe strings of the client without the probe name, see {@link ProbeDispatchers#providerOf}
     * @param probeStrings the probes of this provider that the client listens to
     * @param key the dispatcher key, or {@code null} for the unkeyed dispatchers
     */
    BridgedListenerHandle(String provider, Set<String> probeStrings, Object listener, String key) {
        this.provider = provider;
        this.probeStrings = probeStrings;
        this.listener = listener;
        this.key = key;
    }

    String provider() {
        return provider;
    }

    /** @return the live interface copies that have one of the probes of the client */
    List<Class<?>> copies() {
        Set<Class<?>> copies = new LinkedHashSet<>();
        for (String probeString : probeStrings) {
            for (ProbeDescriptor descriptor : ProbeDispatchers.resolveAll(probeString)) {
                copies.add(descriptor.providerInterface());
            }
        }
        return new ArrayList<>(copies);
    }

    @Override
    public int getId() {
        return id;
    }

    @Override
    public boolean isEnabled() {
        synchronized (lock) {
            return enabled;
        }
    }

    @Override
    public void enable() {
        synchronized (lock) {
            if (enabled) {
                return;
            }
            enabled = true;
            ProbeDispatchers.enabled(this);
            try {
                for (Class<?> copy : copies()) {
                    attachLocked(copy);
                }
            } catch (RuntimeException | Error e) {
                disableLocked();
                throw e;
            }
        }
    }

    @Override
    public void disable() {
        synchronized (lock) {
            disableLocked();
        }
    }

    /** Bridges the client to a copy that became known after {@code enable}; does nothing when disabled or attached. */
    void attach(Class<?> copy) {
        synchronized (lock) {
            if (enabled) {
                attachLocked(copy);
            }
        }
    }

    private void attachLocked(Class<?> copy) {
        if (attached.containsKey(copy)) {
            return;
        }
        MethodHandle[] bound = ClientListenerBinder.bind(copy, listener);
        boolean listens = false;
        for (MethodHandle handle : bound) {
            listens |= handle != null;
        }
        if (!listens) {
            return;
        }
        AbstractClientBridge bridge = ClientListenerBinder.newBridge(copy, listener, bound);
        AbstractProbeDispatch<?> dispatcher = ProbeDispatchers.dispatcherFor(copy, key);
        if (dispatcher.add(bridge)) {
            attached.put(copy, new Attachment(dispatcher, bridge));
        }
    }

    private void disableLocked() {
        if (!enabled) {
            return;
        }
        enabled = false;
        ProbeDispatchers.disabled(this);
        for (Attachment attachment : attached.values()) {
            AbstractProbeDispatch<?> dispatcher = attachment.dispatcher.get();
            Object bridge = attachment.bridge.get();
            if (dispatcher != null && bridge != null) {
                dispatcher.remove(bridge);
            }
        }
        attached.clear();
    }
}
