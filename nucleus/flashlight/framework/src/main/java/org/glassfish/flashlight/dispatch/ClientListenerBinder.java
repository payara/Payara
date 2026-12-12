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

import com.sun.enterprise.universal.i18n.LocalStringsImpl;
import com.sun.enterprise.util.reflect.ReflectUtils;
import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.flashlight.impl.client.FlashlightProbeClientMediator;

/**
 * Binds the {@code @ProbeListener} methods of a client object to the probes of one migrated
 * provider interface, and creates the client bridge that calls the bound methods.
 *
 * <p><b>Bind contract.</b> {@link #bind} returns one {@link MethodHandle} per probe of the
 * interface, indexed like the probe catalog (the {@code @Probe} methods sorted by name, then
 * by parameter type names), and {@code null} for a probe the client does not listen to. A
 * handle has exactly the type of the interface method without the receiver, so a bridge can
 * call it with {@code invokeExact}; the client instance is already bound to it. For each
 * public method of the client class (as {@code Class.getMethods()}) with
 * {@code @ProbeListener}:
 * <ul>
 * <li>a probe string that is no probe of this interface is ignored (a binder call for the
 * interface that has it handles it, or the mediator for a probe that is not migrated);
 * <li>the method must return {@code void} and have as many parameters as the probe; its
 * parameters are mapped by {@code @ProbeParam} name to the probe parameters (any order), and
 * the type of each must equal the probe parameter type exactly. When no parameter is
 * annotated, the parameters are mapped by position. A name that the probe does not have
 * (including {@code $}-computed parameters), a missing name next to annotated ones, a count,
 * return or type mismatch throw {@link RuntimeException} ("The listener and probe methods do
 * not match: ..."), like the legacy path;
 * <li>two methods for the same probe throw {@link RuntimeException}.
 * </ul>
 * All handles are built before the method returns; on any error nothing is returned.
 *
 * <p><b>Bridge contract.</b> The bridge of an interface is the class
 * {@code <interface name>_ClientBridge} in the class loader of the interface. It implements the
 * interface and extends {@link AbstractClientBridge}, whose constructor takes the client and the
 * {@code MethodHandle[]} from {@link #bind}; each method calls the handle of its catalog index.
 */
final class ClientListenerBinder {

    private static final String BRIDGE_SUFFIX = "_ClientBridge";

    private static final LocalStringsImpl STRINGS = new LocalStringsImpl(FlashlightProbeClientMediator.class);

    private ClientListenerBinder() {
    }

    /**
     * @param providerInterface a migrated provider interface, see {@link ProbeDispatchers#isMigrated}
     * @param client the listener object
     * @return the handles in catalog order, {@code null} for probes without a listener method
     * @throws IllegalArgumentException when the interface is not migrated
     * @throws RuntimeException when a {@code @ProbeListener} method is invalid, see the class description
     */
    static MethodHandle[] bind(Class<?> providerInterface, Object client) {
        if (providerInterface == null || client == null) {
            throw new NullPointerException(providerInterface == null ? "providerInterface" : "client");
        }
        List<ProbeDescriptor> catalog = ProbeDispatchers.catalog(providerInterface);
        MethodHandle[] handles = new MethodHandle[catalog.size()];
        for (Method method : client.getClass().getMethods()) {
            ProbeListener annotation = method.getAnnotation(ProbeListener.class);
            if (annotation == null || annotation.value() == null || method.isBridge() || method.isSynthetic()) {
                continue;
            }
            String probeString = annotation.value();
            ProbeDescriptor descriptor = find(catalog, probeString);
            if (descriptor == null) {
                continue;
            }
            if (handles[descriptor.index()] != null) {
                throw new RuntimeException("More than one @ProbeListener method of " + client.getClass().getName()
                        + " listens to the probe " + probeString);
            }
            handles[descriptor.index()] = handleOf(client, method, descriptor);
        }
        return handles;
    }

    private static ProbeDescriptor find(List<ProbeDescriptor> catalog, String probeString) {
        for (ProbeDescriptor descriptor : catalog) {
            if (descriptor.probeString().equals(probeString)) {
                return descriptor;
            }
        }
        return null;
    }

    /**
     * Creates the bridge of the interface: the class {@code <interface name>_ClientBridge}, which
     * has a constructor taking the client and the {@code MethodHandle[]}.
     *
     * @param client the listener object that {@link #bind} was called with
     * @param handles the result of {@link #bind}
     * @return an instance of the interface
     * @throws IllegalStateException when the bridge class is missing or cannot be instantiated
     * @throws IllegalArgumentException when the handles do not belong to the catalog of the interface
     */
    static AbstractClientBridge newBridge(Class<?> providerInterface, Object client, MethodHandle[] handles) {
        List<ProbeDescriptor> catalog = ProbeDispatchers.catalog(providerInterface);
        if (handles.length != catalog.size()) {
            throw new IllegalArgumentException("Expected " + catalog.size() + " handles for "
                    + providerInterface.getName() + ", got " + handles.length);
        }
        for (int i = 0; i < handles.length; i++) {
            if (handles[i] != null && !handles[i].type().equals(handleType(catalog.get(i)))) {
                throw new IllegalArgumentException("The handle " + i + " has the type " + handles[i].type()
                        + ", expected " + handleType(catalog.get(i)));
            }
        }
        String className = providerInterface.getName() + BRIDGE_SUFFIX;
        Class<?> bridgeClass;
        try {
            bridgeClass = Class.forName(className, true, providerInterface.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            throw new IllegalStateException("The client bridge class " + className + " of "
                    + providerInterface.getName() + " cannot be loaded from the class loader of the interface", e);
        }
        Object bridge;
        try {
            Constructor<?> constructor = bridgeClass.getDeclaredConstructor(Object.class, MethodHandle[].class);
            constructor.setAccessible(true);
            bridge = constructor.newInstance(client, handles);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("The constructor of " + className + " failed", e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(className + " must have a constructor taking the client (Object) and a MethodHandle[]", e);
        }
        if (!providerInterface.isInstance(bridge) || !(bridge instanceof AbstractClientBridge)) {
            throw new IllegalStateException(className + " must extend AbstractClientBridge and implement "
                    + providerInterface.getName());
        }
        return (AbstractClientBridge) bridge;
    }

    private static MethodType handleType(ProbeDescriptor descriptor) {
        return MethodType.methodType(void.class, descriptor.method().getParameterTypes());
    }

    private static MethodHandle handleOf(Object client, Method method, ProbeDescriptor descriptor) {
        int[] mapping = parameterMapping(method, descriptor);
        MethodHandle handle = unreflect(method).asFixedArity();
        if (!Modifier.isStatic(method.getModifiers())) {
            handle = handle.bindTo(client);
        }
        MethodType expected = handleType(descriptor);
        if (!isIdentity(mapping)) {
            handle = MethodHandles.permuteArguments(handle, expected, mapping);
        }
        if (!handle.type().equals(expected)) {
            throw new IllegalStateException("Bound handle of " + method + " has the type " + handle.type()
                    + ", expected " + expected);
        }
        return handle;
    }

    private static MethodHandle unreflect(Method method) {
        try {
            try {
                return MethodHandles.publicLookup().unreflect(method);
            } catch (IllegalAccessException e) {
                method.setAccessible(true);
                return MethodHandles.publicLookup().unreflect(method);
            }
        } catch (IllegalAccessException | RuntimeException e) {
            throw new RuntimeException("Cannot access the @ProbeListener method " + method, e);
        }
    }

    /**
     * Validates the listener method against the probe and returns, for each listener parameter,
     * the index of the probe parameter that feeds it.
     */
    private static int[] parameterMapping(Method listener, ProbeDescriptor descriptor) {
        Method probe = descriptor.method();
        Class<?>[] listenerTypes = listener.getParameterTypes();
        Class<?>[] probeTypes = probe.getParameterTypes();
        if (listenerTypes.length != probeTypes.length || !listener.getReturnType().equals(probe.getReturnType())) {
            throw mismatch(ReflectUtils.equalSignatures(listener, probe));
        }
        String[] names = new String[listenerTypes.length];
        int annotated = 0;
        Annotation[][] annotations = listener.getParameterAnnotations();
        for (int i = 0; i < names.length; i++) {
            for (Annotation annotation : annotations[i]) {
                if (annotation instanceof ProbeParam) {
                    names[i] = ((ProbeParam) annotation).value();
                    annotated++;
                }
            }
        }
        int[] mapping = new int[names.length];
        for (int i = 0; i < mapping.length; i++) {
            if (annotated == 0) {
                mapping[i] = i;
                continue;
            }
            if (names[i] == null) {
                throw mismatch(detail(listener, probe, "parameter " + i + " has no @ProbeParam"));
            }
            mapping[i] = descriptor.paramNames().indexOf(names[i]);
            if (mapping[i] < 0) {
                throw mismatch(detail(listener, probe, "the probe has no parameter named " + names[i]
                        + ", its parameters are " + descriptor.paramNames()));
            }
        }
        for (int i = 0; i < mapping.length; i++) {
            if (!listenerTypes[i].equals(probeTypes[mapping[i]])) {
                String err = ReflectUtils.equalSignatures(listener, probe);
                throw mismatch(err != null ? err : detail(listener, probe, "parameter " + i + " is "
                        + listenerTypes[i].getName() + " but the probe parameter " + descriptor.paramNames().get(mapping[i])
                        + " is " + probeTypes[mapping[i]].getName()));
            }
        }
        return mapping;
    }

    private static boolean isIdentity(int[] mapping) {
        for (int i = 0; i < mapping.length; i++) {
            if (mapping[i] != i) {
                return false;
            }
        }
        return true;
    }

    private static String detail(Method listener, Method probe, String text) {
        return text + '\n' + listener.toGenericString() + '\n' + probe.toGenericString();
    }

    private static RuntimeException mismatch(String detail) {
        return new RuntimeException(STRINGS.get("method_mismatch", detail));
    }
}
