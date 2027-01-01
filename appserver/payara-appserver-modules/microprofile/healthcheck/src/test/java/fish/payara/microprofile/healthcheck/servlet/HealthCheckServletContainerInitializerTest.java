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
package fish.payara.microprofile.healthcheck.servlet;

import static java.util.Collections.emptyMap;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import fish.payara.microprofile.healthcheck.config.MicroprofileHealthCheckConfiguration;
import jakarta.servlet.Servlet;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.internal.api.DefaultWebModule;
import org.glassfish.internal.api.Globals;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The health endpoint is served at the root of the server. It is normally
 * registered on the root context, but when an application is configured as the
 * {@code default-web-module} of the virtual server the root context no longer
 * exists and "/health" is resolved inside that application instead. The
 * initializer must therefore register the endpoint in the default web module
 * too, otherwise "/health" returns 404.
 */
public class HealthCheckServletContainerInitializerTest {

    private ServiceLocator originalHabitat;
    private MicroprofileHealthCheckConfiguration configuration;
    private ServletContext context;
    private ServletRegistration.Dynamic registration;

    @Before
    public void setUp() {
        originalHabitat = Globals.getDefaultHabitat();

        configuration = mock(MicroprofileHealthCheckConfiguration.class);
        when(configuration.getEnabled()).thenReturn("true");
        when(configuration.getEndpoint()).thenReturn("health");
        when(configuration.getVirtualServers()).thenReturn("");
        when(configuration.getSecurityEnabled()).thenReturn("false");

        ServiceLocator locator = mock(ServiceLocator.class);
        when(locator.getService(MicroprofileHealthCheckConfiguration.class)).thenReturn(configuration);
        Globals.setDefaultHabitat(locator);

        registration = mock(ServletRegistration.Dynamic.class);
        context = mock(ServletContext.class);
        when(context.getVirtualServerName()).thenReturn("server");
        doReturn(emptyMap()).when(context).getServletRegistrations();
        when(context.addServlet(anyString(), anyServletClass())).thenReturn(registration);
    }

    @After
    public void tearDown() {
        Globals.setDefaultHabitat(originalHabitat);
    }

    @Test
    public void registersEndpointOnRootContext() throws Exception {
        when(context.getContextPath()).thenReturn("");

        new HealthCheckServletContainerInitializer().onStartup(null, context);

        verify(registration).addMapping("/health/*");
    }

    @Test
    public void registersEndpointOnDefaultWebModuleWithNonRootContextPath() throws Exception {
        when(context.getContextPath()).thenReturn("/clusterjsp");
        when(context.getAttribute(DefaultWebModule.ATTRIBUTE)).thenReturn(Boolean.TRUE);

        new HealthCheckServletContainerInitializer().onStartup(null, context);

        verify(registration).addMapping("/health/*");
    }

    @Test
    public void doesNotRegisterEndpointOnNonDefaultWebModuleWithNonRootContextPath() throws Exception {
        when(context.getContextPath()).thenReturn("/clusterjsp");

        new HealthCheckServletContainerInitializer().onStartup(null, context);

        verify(context, never()).addServlet(anyString(), anyServletClass());
    }

    @Test
    public void doesNotRegisterEndpointOnDefaultWebModuleWhenHealthCheckDisabled() throws Exception {
        when(configuration.getEnabled()).thenReturn("false");
        when(context.getContextPath()).thenReturn("/clusterjsp");
        when(context.getAttribute(DefaultWebModule.ATTRIBUTE)).thenReturn(Boolean.TRUE);

        new HealthCheckServletContainerInitializer().onStartup(null, context);

        verify(context, never()).addServlet(anyString(), anyServletClass());
    }

    @Test
    public void doesNotRegisterEndpointOnDefaultWebModuleOfOtherVirtualServer() throws Exception {
        when(configuration.getVirtualServers()).thenReturn("other-vs");
        when(context.getContextPath()).thenReturn("/clusterjsp");
        when(context.getAttribute(DefaultWebModule.ATTRIBUTE)).thenReturn(Boolean.TRUE);

        new HealthCheckServletContainerInitializer().onStartup(null, context);

        verify(context, never()).addServlet(anyString(), anyServletClass());
    }

    /** Disambiguates the {@code addServlet} overloads for Mockito matchers. */
    private static Class<? extends Servlet> anyServletClass() {
        return any();
    }
}
