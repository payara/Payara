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

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;

/**
 * Handle of one listener (or client bridge) on one dispatcher. {@code enable} adds it,
 * {@code disable} removes it. When the dispatcher already holds the same instance (another
 * registration), {@code enable} adds nothing and this handle does not own the entry, so its
 * {@code disable} never removes the entry of the other registration.
 */
final class DispatchListenerHandle implements ProbeClientMethodHandle {

    /** Counts down, so the ids never clash with the legacy invoker ids. */
    private static final AtomicInteger IDS = new AtomicInteger();

    static int nextId() {
        return IDS.decrementAndGet();
    }

    private final AbstractProbeDispatch<?> dispatcher;
    private final Object listener;
    private final int id = nextId();
    private final Object lock = new Object();
    private boolean enabled;   // guarded by lock
    private boolean owner;     // guarded by lock: true when this handle's enable added the entry

    DispatchListenerHandle(AbstractProbeDispatch<?> dispatcher, Object listener) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.listener = Objects.requireNonNull(listener, "listener");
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
            if (!enabled) {
                owner = dispatcher.add(listener);
                enabled = true;
            }
        }
    }

    @Override
    public void disable() {
        synchronized (lock) {
            if (enabled) {
                if (owner) {
                    dispatcher.remove(listener);
                }
                owner = false;
                enabled = false;
            }
        }
    }
}
