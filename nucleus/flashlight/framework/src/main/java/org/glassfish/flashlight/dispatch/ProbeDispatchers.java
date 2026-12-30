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
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;
import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.impl.dispatch.KeyedDispatch;

public final class ProbeDispatchers {

    private static final String DISPATCH_SUFFIX = "_Dispatch";

    private static final ClassValue<Boolean> MIGRATED = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (!type.isInterface() || !type.isAnnotationPresent(ProbeProvider.class)) {
                return Boolean.FALSE;
            }
            try {
                Class.forName(type.getName() + DISPATCH_SUFFIX, false, type.getClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                return Boolean.FALSE;
            }
            CATALOG.get(type);
            return Boolean.TRUE;
        }
    };

    private static final ClassValue<List<ProbeDescriptor>> CATALOG = new ClassValue<List<ProbeDescriptor>>() {
        @Override
        protected List<ProbeDescriptor> computeValue(Class<?> type) {
            List<ProbeDescriptor> catalog = buildCatalog(type);
            for (ProbeDescriptor descriptor : catalog) {
                List<WeakReference<ProbeDescriptor>> copies =
                        INDEX.computeIfAbsent(descriptor.probeString(), k -> new CopyOnWriteArrayList<>());
                if (!containsInterface(copies, type)) {
                    copies.add(new WeakReference<>(descriptor));
                }
            }
            return catalog;
        }
    };

    /**
     * Probe string to the descriptors of every live copy of the interface (the same provider
     * loaded by several class loaders); weak, so that no provider class is kept reachable.
     */
    private static final ConcurrentHashMap<String, CopyOnWriteArrayList<WeakReference<ProbeDescriptor>>> INDEX =
            new ConcurrentHashMap<>();

    /** Set once per interface class, when the listeners that are already enabled were offered the new copy. */
    private static final ClassValue<AtomicBoolean> ANNOUNCED = new ClassValue<AtomicBoolean>() {
        @Override
        protected AtomicBoolean computeValue(Class<?> type) {
            return new AtomicBoolean();
        }
    };

    /** Provider (probe string without the probe name) to the enabled listener handles that span copies. */
    private static final ConcurrentHashMap<String, Set<BridgedListenerHandle>> ENABLED = new ConcurrentHashMap<>();

    /** One dispatcher per migrated interface, created on first use by the naming convention. */
    private static final ClassValue<AbstractProbeDispatch<?>> DISPATCHERS = new ClassValue<AbstractProbeDispatch<?>>() {
        @Override
        protected AbstractProbeDispatch<?> computeValue(Class<?> type) {
            return createByConvention(type);
        }
    };

    /** Keyed dispatchers per migrated interface and key, created on first use. */
    private static final ClassValue<ConcurrentHashMap<String, AbstractProbeDispatch<?>>> KEYED =
            new ClassValue<ConcurrentHashMap<String, AbstractProbeDispatch<?>>>() {
                @Override
                protected ConcurrentHashMap<String, AbstractProbeDispatch<?>> computeValue(Class<?> type) {
                    return new ConcurrentHashMap<>();
                }
            };

    private static final ClassValue<AtomicBoolean> SKIPPED_METHODS_WARNED = new ClassValue<AtomicBoolean>() {
        @Override
        protected AtomicBoolean computeValue(Class<?> type) {
            return new AtomicBoolean();
        }
    };

    static {
        KeyedDispatch.install(new KeyedDispatch.Access() {
            @Override
            public <T> T get(Class<T> providerInterface, String key) {
                return getKeyed(providerInterface, key);
            }

            @Override
            public void release(Object dispatcher) {
                releaseKeyed(dispatcher);
            }

            @Override
            public List<ProbeClientMethodHandle> bindListener(Object listener, String key) {
                return bind(listener, Objects.requireNonNull(key, "key"));
            }
        });
    }

    private ProbeDispatchers() {
    }

    /**
     * @return the dispatcher of the migrated provider interface; it implements the interface.
     * The same instance for the life of the interface class.
     * @throws IllegalStateException when {@code <interface name>_Dispatch} cannot be loaded,
     * instantiated, or does not extend AbstractProbeDispatch and implement the interface
     */
    public static <T> T get(Class<T> providerInterface) {
        Objects.requireNonNull(providerInterface, "providerInterface");
        return providerInterface.cast(DISPATCHERS.get(providerInterface));
    }

    static <T> T getKeyed(Class<T> providerInterface, String key) {
        Objects.requireNonNull(providerInterface, "providerInterface");
        Objects.requireNonNull(key, "key");
        AbstractProbeDispatch<?> dispatcher = KEYED.get(providerInterface).computeIfAbsent(key, k -> {
            AbstractProbeDispatch<?> created = createByConvention(providerInterface);
            created.initKeyed(providerInterface, k, DISPATCHERS.get(providerInterface));
            return created;
        });
        return providerInterface.cast(dispatcher);
    }

    static void releaseKeyed(Object dispatcher) {
        if (!(dispatcher instanceof AbstractProbeDispatch)) {
            return;
        }
        AbstractProbeDispatch<?> d = (AbstractProbeDispatch<?>) dispatcher;
        String key = d.key();
        if (key == null) {
            return;
        }
        KEYED.get(d.providerInterface()).remove(key, d);
        d.release();
    }

    static AbstractProbeDispatch<?> dispatcherFor(Class<?> providerInterface, String key) {
        return key == null ? DISPATCHERS.get(providerInterface)
                : (AbstractProbeDispatch<?>) getKeyed(providerInterface, key);
    }

    /**
     * A provider type is migrated when it is an interface annotated with {@link ProbeProvider}
     * and a class named {@code <interface name>_Dispatch} can be loaded through the class
     * loader of the interface. The answer, positive or negative, is computed once per class and
     * cached in a {@link ClassValue}, so it goes away with the class.
     */
    public static boolean isMigrated(Class<?> cls) {
        if (cls == null || !MIGRATED.get(cls)) {
            return false;
        }
        if (ANNOUNCED.get(cls).compareAndSet(false, true)) {
            attachToEnabledListeners(cls);
        }
        return true;
    }

    /** A copy of a provider interface that becomes known later gets the listeners that are enabled already. */
    private static void attachToEnabledListeners(Class<?> copy) {
        List<ProbeDescriptor> catalog = CATALOG.get(copy);
        if (catalog.isEmpty()) {
            return;
        }
        Set<BridgedListenerHandle> handles = ENABLED.get(providerOf(catalog.get(0).probeString()));
        if (handles == null) {
            return;
        }
        for (BridgedListenerHandle handle : handles) {
            try {
                handle.attach(copy);
            } catch (RuntimeException e) {
                FlashlightLoggerInfo.getLogger().log(Level.WARNING,
                        "Cannot bind an enabled probe listener to " + copy.getName(), e);
            }
        }
    }

    /**
     * @return whether the probe string belongs to a migrated interface that was already seen by
     * {@link #isMigrated}
     */
    public static boolean isMigratedProbe(String probeString) {
        return resolve(probeString) != null;
    }

    /**
     * Validates the listener for every migrated provider interface it touches and returns one
     * handle per interface, NOT enabled. Direct route: each migrated interface the class
     * implements (its @ProbeListener methods for that interface are skipped, one WARNING per class).
     * Bridge route: one handle per migrated provider with @ProbeListener methods; it bridges the
     * listener to every live copy of the provider's interface (see {@link #resolveAll}). Probes that
     * are not migrated are ignored here (the mediator handles them). No listener is added anywhere.
     *
     * @throws RuntimeException when a @ProbeListener method of a migrated probe is invalid
     */
    public static List<ProbeClientMethodHandle> bindListener(Object listener) {
        return bind(listener, null);
    }

    private static List<ProbeClientMethodHandle> bind(Object listener, String key) {
        Objects.requireNonNull(listener, "listener");
        Class<?> listenerClass = listener.getClass();
        Set<Class<?>> direct = new LinkedHashSet<>();
        collectMigratedInterfaces(listenerClass, direct, new HashSet<Class<?>>());
        Map<String, Set<String>> bridged = new LinkedHashMap<>();
        Set<String> skippedInterfaces = new LinkedHashSet<>();
        List<String> skippedMethods = new ArrayList<>();
        for (Method method : listenerClass.getMethods()) {
            ProbeListener annotation = method.getAnnotation(ProbeListener.class);
            if (annotation == null || annotation.value() == null || method.isBridge() || method.isSynthetic()) {
                continue;
            }
            List<ProbeDescriptor> descriptors = resolveAll(annotation.value());
            if (descriptors.isEmpty()) {
                continue;
            }
            boolean implemented = false;
            for (ProbeDescriptor descriptor : descriptors) {
                if (direct.contains(descriptor.providerInterface())) {
                    implemented = true;
                    skippedInterfaces.add(descriptor.providerInterface().getName());
                }
            }
            if (implemented) {
                skippedMethods.add(method.getName());
            } else {
                bridged.computeIfAbsent(providerOf(annotation.value()), k -> new LinkedHashSet<>())
                        .add(annotation.value());
            }
        }
        List<ProbeClientMethodHandle> handles = new ArrayList<>(direct.size() + bridged.size());
        for (Class<?> providerInterface : direct) {
            handles.add(new DispatchListenerHandle(dispatcherFor(providerInterface, key), listener));
        }
        for (Map.Entry<String, Set<String>> entry : bridged.entrySet()) {
            BridgedListenerHandle handle = new BridgedListenerHandle(entry.getKey(), entry.getValue(), listener, key);
            for (Class<?> copy : handle.copies()) {
                ClientListenerBinder.bind(copy, listener);
            }
            handles.add(handle);
        }
        if (!skippedMethods.isEmpty() && SKIPPED_METHODS_WARNED.get(listenerClass).compareAndSet(false, true)) {
            FlashlightLoggerInfo.getLogger().log(Level.WARNING, FlashlightLoggerInfo.LISTENER_METHODS_SKIPPED,
                    new Object[]{listenerClass.getName(), String.join(", ", skippedInterfaces),
                            String.join(", ", skippedMethods)});
        }
        return handles;
    }

    /**
     * Looks up the probe of a migrated provider interface by its probe string
     * ({@code moduleProviderName:moduleName:probeProviderName:probeName}). The probe is known
     * once its interface was found migrated by {@link #isMigrated(Class)} or by a binder call.
     * The same provider can be loaded by several class loaders (for example the JDBC resource
     * adapters); then every live copy is returned, in the order the copies became known.
     *
     * @return the descriptors, empty when the probe is unknown
     */
    static List<ProbeDescriptor> resolveAll(String probeString) {
        CopyOnWriteArrayList<WeakReference<ProbeDescriptor>> copies =
                probeString == null ? null : INDEX.get(probeString);
        if (copies == null) {
            return Collections.emptyList();
        }
        List<ProbeDescriptor> live = new ArrayList<>(copies.size());
        for (WeakReference<ProbeDescriptor> reference : copies) {
            ProbeDescriptor descriptor = reference.get();
            if (descriptor == null) {
                copies.remove(reference);
            } else {
                live.add(descriptor);
            }
        }
        return live;
    }

    /** @return a descriptor of the probe, or {@code null} when the probe is unknown */
    static ProbeDescriptor resolve(String probeString) {
        List<ProbeDescriptor> descriptors = resolveAll(probeString);
        return descriptors.isEmpty() ? null : descriptors.get(0);
    }

    private static boolean containsInterface(List<WeakReference<ProbeDescriptor>> copies, Class<?> type) {
        for (WeakReference<ProbeDescriptor> reference : copies) {
            ProbeDescriptor descriptor = reference.get();
            if (descriptor != null && descriptor.providerInterface() == type) {
                return true;
            }
        }
        return false;
    }

    /** @return the probe string without the probe name: the provider that all copies of an interface share */
    static String providerOf(String probeString) {
        int colon = probeString.lastIndexOf(':');
        return colon < 0 ? probeString : probeString.substring(0, colon);
    }

    static void enabled(BridgedListenerHandle handle) {
        ENABLED.computeIfAbsent(handle.provider(), k -> ConcurrentHashMap.newKeySet()).add(handle);
    }

    static void disabled(BridgedListenerHandle handle) {
        Set<BridgedListenerHandle> handles = ENABLED.get(handle.provider());
        if (handles != null) {
            handles.remove(handle);
        }
    }

    /**
     * The probe catalog of a migrated interface, in catalog order: the {@code @Probe} methods
     * sorted by method name, then by parameter type names. The order does not depend on the
     * JVM and is the index of the handle arrays of {@link ClientListenerBinder}.
     *
     * @throws IllegalArgumentException when the interface is not migrated
     */
    static List<ProbeDescriptor> catalog(Class<?> providerInterface) {
        if (!isMigrated(providerInterface)) {
            throw new IllegalArgumentException(providerInterface + " is not a migrated probe provider interface");
        }
        return CATALOG.get(providerInterface);
    }

    private static List<ProbeDescriptor> buildCatalog(Class<?> type) {
        ProbeProvider annotation = type.getAnnotation(ProbeProvider.class);
        String moduleProviderName = orDefault(annotation.moduleProviderName(), type.getName());
        String moduleName = orDefault(annotation.moduleName(), type.getName());
        String probeProviderName = orDefault(annotation.probeProviderName(), type.getSimpleName());
        List<Method> methods = new ArrayList<>();
        for (Method method : type.getMethods()) {
            if (method.isAnnotationPresent(Probe.class) && !Modifier.isStatic(method.getModifiers())
                    && !method.isSynthetic()) {
                methods.add(method);
            }
        }
        methods.sort(Comparator.comparing(Method::getName).thenComparing(ProbeDispatchers::parameterTypeNames));
        List<ProbeDescriptor> catalog = new ArrayList<>(methods.size());
        Set<String> seen = new HashSet<>();
        for (Method method : methods) {
            String probeName = orDefault(method.getAnnotation(Probe.class).name(), method.getName());
            String probeString = moduleProviderName + ":" + moduleName + ":" + probeProviderName + ":" + probeName;
            if (!seen.add(probeString)) {
                throw new IllegalStateException("Probe " + probeString + " is declared twice in " + type.getName());
            }
            List<String> paramNames = Collections.unmodifiableList(
                    Arrays.asList(FlashlightUtils.getParamNames(method)));
            catalog.add(new ProbeDescriptor(probeString, method, paramNames, type, catalog.size()));
        }
        return Collections.unmodifiableList(catalog);
    }

    private static String parameterTypeNames(Method method) {
        StringBuilder names = new StringBuilder();
        for (Class<?> parameterType : method.getParameterTypes()) {
            names.append(parameterType.getName()).append(',');
        }
        return names.toString();
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    /** The migrated provider interfaces among the interfaces of the class, its superclasses and superinterfaces. */
    private static void collectMigratedInterfaces(Class<?> type, Set<Class<?>> migrated, Set<Class<?>> seen) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Class<?> iface : c.getInterfaces()) {
                if (seen.add(iface)) {
                    if (isMigrated(iface)) {
                        migrated.add(iface);
                    }
                    collectMigratedInterfaces(iface, migrated, seen);
                }
            }
        }
    }

    private static AbstractProbeDispatch<?> createByConvention(Class<?> providerInterface) {
        String className = providerInterface.getName() + DISPATCH_SUFFIX;
        Class<?> dispatchClass;
        try {
            dispatchClass = Class.forName(className, true, providerInterface.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            throw new IllegalStateException("The probe dispatcher class " + className + " of "
                    + providerInterface.getName() + " cannot be loaded from the class loader of the interface", e);
        }
        if (!AbstractProbeDispatch.class.isAssignableFrom(dispatchClass) || !providerInterface.isAssignableFrom(dispatchClass)) {
            throw new IllegalStateException(className + " must extend " + AbstractProbeDispatch.class.getName()
                    + " and implement " + providerInterface.getName());
        }
        try {
            Constructor<?> constructor = dispatchClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            return (AbstractProbeDispatch<?>) constructor.newInstance();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("The constructor of " + className + " failed", e.getCause());
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException(className + " must have a constructor without parameters", e);
        }
    }
}
