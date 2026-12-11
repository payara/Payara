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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.glassfish.flashlight.FlashlightLoggerInfo;

/**
 * Base class of a generated {@code <Name>_Dispatch}. The subclass implements the provider
 * interface; each interface method reads {@link #target()} once and calls it. Listeners are
 * added and removed copy-on-write under a lock; the fire path reads one volatile field.
 */
public abstract class AbstractProbeDispatch<T> {

    private static final ClassValue<AtomicBoolean> REPORTED = new ClassValue<AtomicBoolean>() {
        @Override
        protected AtomicBoolean computeValue(Class<?> type) {
            return new AtomicBoolean();
        }
    };

    private final Object lock = new Object();
    private volatile T target;
    private List<Object> listeners = Collections.emptyList(); // guarded by lock, registration order
    private Class<?> providerInterface;          // guarded by lock; null for an unkeyed dispatcher
    private String key;                          // guarded by lock; null for an unkeyed dispatcher
    private AbstractProbeDispatch<?> parent;     // guarded by lock; the unkeyed dispatcher, fired first
    private boolean released;                    // guarded by lock

    protected AbstractProbeDispatch() {
    }

    /**
     * @return {@code null}, the only listener, a {@link #pair} of two, or {@link #many} for more,
     * so the call depth stays constant whatever the number of listeners
     */
    protected final T target() {
        return target;
    }

    /**
     * @return an object that calls {@code first} and then {@code rest}, each in its own
     * try/catch that calls {@link #listenerFailed}
     */
    protected abstract T pair(T first, T rest);

    /**
     * @param listeners three or more listeners, in calling order
     * @return an object that calls each of {@code listeners} in order, each in its own try/catch
     * that calls {@link #listenerFailed}. The generated subclass loops over an array; this default,
     * for hand-written subclasses, chains {@link #pair}s and so grows the call depth per listener.
     */
    @SuppressWarnings("unchecked")
    protected T many(Object[] listeners) {
        T chain = (T) listeners[listeners.length - 1];
        for (int i = listeners.length - 2; i >= 0; i--) {
            chain = pair((T) listeners[i], chain);
        }
        return chain;
    }

    /**
     * Called by the generated code from {@code catch (Throwable)} around one listener call:
     * rethrows a {@link VirtualMachineError}, otherwise logs one WARNING per listener class.
     */
    protected static void listenerFailed(Object listener, Throwable failure) {
        reportOnce(listener.getClass(), failure);
    }

    /**
     * Adds the listener at the end. Returns {@code false} and changes nothing when an entry with
     * the same identity is present: the instance itself, or a client bridge of the same client.
     */
    boolean add(Object listener) {
        Objects.requireNonNull(listener, "listener");
        synchronized (lock) {
            if (released) {
                return false;
            }
            Object identity = identityOf(listener);
            for (Object existing : listeners) {
                if (identityOf(existing) == identity) {
                    return false;
                }
            }
            List<Object> next = new ArrayList<>(listeners.size() + 1);
            next.addAll(listeners);
            next.add(listener);
            publish(next);
            return true;
        }
    }

    /** Removes exactly this object ({@code ==}); returns whether it was present. */
    boolean remove(Object listener) {
        synchronized (lock) {
            for (int i = 0; i < listeners.size(); i++) {
                if (listeners.get(i) == listener) {
                    List<Object> next = new ArrayList<>(listeners);
                    next.remove(i);
                    publish(next);
                    return true;
                }
            }
            return false;
        }
    }

    /** Makes this a keyed dispatcher; called once by ProbeDispatchers before the instance is shared. */
    void initKeyed(Class<?> providerInterface, String key, AbstractProbeDispatch<?> parent) {
        synchronized (lock) {
            this.providerInterface = providerInterface;
            this.key = key;
            this.parent = parent;
            publish(new ArrayList<>(listeners));
        }
    }

    Class<?> providerInterface() {
        synchronized (lock) {
            return providerInterface;
        }
    }

    String key() {
        synchronized (lock) {
            return key;
        }
    }

    /** Drops the listeners and the parent; later adds return false. */
    void release() {
        synchronized (lock) {
            released = true;
            parent = null;
            listeners = Collections.emptyList();
            target = null;
        }
    }

    private void publish(List<Object> next) {
        Object[] all = new Object[(parent == null ? 0 : 1) + next.size()];
        int i = 0;
        if (parent != null) {
            all[i++] = parent;
        }
        for (Object listener : next) {
            all[i++] = listener;
        }
        T published = shape(all);
        listeners = Collections.unmodifiableList(next);
        target = published;
    }

    @SuppressWarnings("unchecked")
    private T shape(Object[] all) {
        switch (all.length) {
            case 0:
                return null;
            case 1:
                return (T) all[0];
            case 2:
                return pair((T) all[0], (T) all[1]);
            default:
                return many(all);
        }
    }

    private static Object identityOf(Object listener) {
        return listener instanceof AbstractClientBridge ? ((AbstractClientBridge) listener).client : listener;
    }

    static void reportOnce(Class<?> listenerClass, Throwable failure) {
        if (failure instanceof VirtualMachineError) {
            throw (VirtualMachineError) failure;
        }
        if (REPORTED.get(listenerClass).compareAndSet(false, true)) {
            Logger logger = FlashlightLoggerInfo.getLogger();
            LogRecord record = new LogRecord(Level.WARNING, FlashlightLoggerInfo.LISTENER_FAILED);
            record.setParameters(new Object[]{listenerClass.getName(), failure.toString()});
            record.setThrown(failure);
            record.setLoggerName(logger.getName());
            record.setResourceBundle(logger.getResourceBundle());
            logger.log(record);
        }
    }
}
