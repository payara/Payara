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
 */
package org.glassfish.webservices;

import com.sun.xml.ws.api.client.ServiceInterceptor;
import com.sun.xml.ws.developer.WSBindingProvider;
import jakarta.xml.ws.Binding;
import jakarta.xml.ws.handler.Handler;
import jakarta.xml.ws.http.HTTPBinding;
import jakarta.xml.ws.soap.SOAPBinding;
import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class JaxWsTelemetryServiceInterceptorFactoryTest {

    @Test
    public void attachesTelemetryHandlerToSoapProxyAndDispatch() {
        ServiceInterceptor interceptor = new JaxWsTelemetryServiceInterceptorFactory().create(null);
        Handler existing = (Handler) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {Handler.class}, (p, m, a) -> null);

        List<Handler> proxyChain = new ArrayList<>(List.of(existing));
        interceptor.postCreateProxy(provider(binding(SOAPBinding.class, proxyChain)), Object.class);
        Assert.assertEquals(2, proxyChain.size());
        Assert.assertSame(existing, proxyChain.get(0));
        Assert.assertTrue(proxyChain.get(1) instanceof JaxWsClientTelemetryHandler);

        List<Handler> dispatchChain = new ArrayList<>();
        interceptor.postCreateDispatch(provider(binding(SOAPBinding.class, dispatchChain)));
        Assert.assertEquals(1, dispatchChain.size());
        Assert.assertTrue(dispatchChain.get(0) instanceof JaxWsClientTelemetryHandler);
    }

    @Test
    public void leavesHttpBindingUntouched() {
        ServiceInterceptor interceptor = new JaxWsTelemetryServiceInterceptorFactory().create(null);
        List<Handler> httpChain = new ArrayList<>();
        WSBindingProvider bp = provider(binding(HTTPBinding.class, httpChain));

        interceptor.postCreateProxy(bp, Object.class);
        interceptor.postCreateDispatch(bp);

        Assert.assertTrue(httpChain.isEmpty());
    }

    private static WSBindingProvider provider(Binding binding) {
        return (WSBindingProvider) Proxy.newProxyInstance(
                WSBindingProvider.class.getClassLoader(),
                new Class<?>[] {WSBindingProvider.class},
                (p, m, a) -> "getBinding".equals(m.getName()) ? binding : null);
    }

    @SuppressWarnings("unchecked")
    private static Binding binding(Class<?> type, List<Handler> chain) {
        return (Binding) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[] {type},
                (p, m, a) -> {
                    if ("getHandlerChain".equals(m.getName())) {
                        return Collections.unmodifiableList(new ArrayList<>(chain));
                    }
                    if ("setHandlerChain".equals(m.getName())) {
                        chain.clear();
                        chain.addAll((List<Handler>) a[0]);
                    }
                    return null;
                });
    }
}
