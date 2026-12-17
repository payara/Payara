/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *    Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *     The contents of this file are subject to the terms of either the GNU
 *     General Public License Version 2 only ("GPL") or the Common Development
 *     and Distribution License("CDDL") (collectively, the "License").  You
 *     may not use this file except in compliance with the License.  You can
 *     obtain a copy of the License at
 *     https://github.com/payara/Payara/blob/main/LICENSE.txt
 *     See the License for the specific
 *     language governing permissions and limitations under the License.
 *
 *     When distributing the software, include this License Header Notice in each
 *     file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *     GPL Classpath Exception:
 *     The Payara Foundation designates this particular file as subject to the "Classpath"
 *     exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *     file that accompanied this code.
 *
 *     Modifications:
 *     If applicable, add the following below the License Header, with the fields
 *     enclosed by brackets [] replaced by your own identifying information:
 *     "Portions Copyright [year] [name of copyright owner]"
 *
 *     Contributor(s):
 *     If you wish your version of this file to be governed by only the CDDL or
 *     only the GPL Version 2, indicate your decision by adding "[Contributor]
 *     elects to include this software in this distribution under the [CDDL or GPL
 *     Version 2] license."  If you don't indicate a single choice of license, a
 *     recipient has the option to distribute your version of this file under
 *     either the CDDL, the GPL Version 2 or to extend the choice of license to
 *     its licensees as provided above.  However, if you add GPL Version 2 code
 *     and therefore, elected the GPL Version 2 license, then the option applies
 *     only if the new code is made subject to such option by the copyright
 *     holder.
 */
package fish.payara.opentracing;

import fish.payara.nucleus.requesttracing.RequestTracingService;
import fish.payara.telemetry.service.OpenTelemetryBootstrap;
import fish.payara.telemetry.service.PayaraTelemetryConstants;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigurationException;
import org.eclipse.microprofile.config.Config;
import org.glassfish.api.invocation.ComponentInvocation;
import org.glassfish.api.invocation.InvocationManager;
import org.glassfish.hk2.api.ServiceHandle;
import org.glassfish.hk2.api.ServiceLocator;
import org.junit.After;
import org.junit.Test;

import java.util.Optional;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class OpenTelemetryServiceContextTest {

    private OpenTelemetryService service;

    @After
    public void tearDown() {
        if (service != null) {
            service.stopAll();
        }
    }

    @Test
    public void runtimeModeUsesServerConfigAndDoesNotTouchInvocationManager() {
        OpenTelemetrySdk runtimeSdk = OpenTelemetrySdk.builder().build();
        Config serverConfig = config(MapEntry.of("payara.telemetry.jdbc.enabled", false));

        OpenTelemetryBootstrap bootstrap = mock(OpenTelemetryBootstrap.class);
        when(bootstrap.getRuntimeSdk()).thenReturn(runtimeSdk);
        when(bootstrap.serverConfig()).thenReturn(serverConfig);

        InvocationManager invocationManager = mock(InvocationManager.class);
        service = newService(bootstrap, invocationManager);
        service.postConstruct();

        TelemetryContext ctx = service.getCurrentContext();
        assertNotNull(ctx);
        assertSame(runtimeSdk, ctx.sdk());
        assertNotNull(ctx.tracer());
        assertNotNull(ctx.meter());
        assertFalse(ctx.config().isEnabled("jdbc"));
        assertTrue(ctx.config().getBoolean("jdbc", "query-text", true));
        verifyNoInteractions(invocationManager);
    }

    @Test
    public void applicationModeResolvesPerAppContextAndConfig() {
        OpenTelemetrySdk appASdk = OpenTelemetrySdk.builder().build();
        OpenTelemetrySdk appBSdk = OpenTelemetrySdk.builder().build();
        Config appAConfig = enabledAppConfig(MapEntry.of("payara.telemetry.jdbc.query-text", false));
        Config appBConfig = enabledAppConfig(MapEntry.of("payara.telemetry.jdbc.enabled", false));

        OpenTelemetryBootstrap bootstrap = mock(OpenTelemetryBootstrap.class);
        when(bootstrap.getRuntimeSdk()).thenReturn(null);
        when(bootstrap.buildApplicationSdk(eq("appA"), eq(appAConfig), isNull())).thenReturn(appASdk);
        when(bootstrap.buildApplicationSdk(eq("appB"), eq(appBConfig), isNull())).thenReturn(appBSdk);

        InvocationManager invocationManager = mock(InvocationManager.class);
        service = newService(bootstrap, invocationManager);
        service.postConstruct();

        assertNull("no apps registered yet", service.getCurrentContext());

        setCurrentApp(invocationManager, "appA");
        service.initializeCurrentApplication(appAConfig);
        setCurrentApp(invocationManager, "appB");
        service.initializeCurrentApplication(appBConfig);

        setCurrentApp(invocationManager, "appA");
        TelemetryContext ctxA = service.getCurrentContext();
        assertNotNull(ctxA);
        assertSame(appASdk, ctxA.sdk());
        assertTrue(ctxA.config().isEnabled("jdbc"));
        assertFalse(ctxA.config().getBoolean("jdbc", "query-text", true));

        setCurrentApp(invocationManager, "appB");
        TelemetryContext ctxB = service.getCurrentContext();
        assertNotNull(ctxB);
        assertSame(appBSdk, ctxB.sdk());
        assertFalse(ctxB.config().isEnabled("jdbc"));

        when(invocationManager.getCurrentInvocation()).thenReturn(null);
        assertNull("no active invocation returns null quietly", service.getCurrentContext());

        setCurrentApp(invocationManager, "appA");
        service.shutdownCurrentApplication();
        assertNull("unloaded app has no context", service.getCurrentContext());
    }

    @Test
    public void noopFallbackOnConfigurationExceptionReturnsNullContext() {
        Config brokenAppConfig = enabledAppConfig();
        OpenTelemetryBootstrap bootstrap = mock(OpenTelemetryBootstrap.class);
        when(bootstrap.getRuntimeSdk()).thenReturn(null);
        when(bootstrap.buildApplicationSdk(eq("brokenApp"), eq(brokenAppConfig), isNull()))
                .thenThrow(new ConfigurationException("bad exporter"));

        InvocationManager invocationManager = mock(InvocationManager.class);
        service = newService(bootstrap, invocationManager);
        service.postConstruct();

        setCurrentApp(invocationManager, "brokenApp");
        service.initializeCurrentApplication(brokenAppConfig);

        assertNull("no-op fallback SDK is not registered as an active TelemetryContext", service.getCurrentContext());
        assertFalse(service.isEnabled());
        assertSame("getCurrentSdk() stays OpenTelemetry.noop() when initialization failed",
                OpenTelemetry.noop(), service.getCurrentSdk());

        // Fast path preserved: no entry in appTelemetries, so InvocationManager is not queried again
        org.mockito.Mockito.reset(invocationManager);
        assertNull(service.getCurrentContext());
        verifyNoInteractions(invocationManager);
    }

    @Test
    public void applicationDecidesWithOtelSdkDisabledWhenItSaysSo() {
        service = newService(mock(OpenTelemetryBootstrap.class), mock(InvocationManager.class));
        requestTracing(true);
        assertTrue(service.isApplicationTelemetryEnabled(enabledAppConfig()));
        assertFalse("an explicit opt-out wins over Request Tracing",
                service.isApplicationTelemetryEnabled(disabledAppConfig()));
        requestTracing(false);
        assertTrue(service.isApplicationTelemetryEnabled(enabledAppConfig()));
        assertFalse(service.isApplicationTelemetryEnabled(disabledAppConfig()));
    }

    @Test
    public void applicationThatSaysNothingGetsTelemetryWhenRequestTracingIsEnabled() {
        service = newService(mock(OpenTelemetryBootstrap.class), mock(InvocationManager.class));
        requestTracing(true);
        assertTrue(service.isApplicationTelemetryEnabled(config()));
        assertTrue(service.isApplicationTelemetryEnabled(null));
        requestTracing(false);
        assertFalse(service.isApplicationTelemetryEnabled(config()));
        assertFalse(service.isApplicationTelemetryEnabled(null));
    }

    @Test
    public void withoutARequestTracingServiceAnApplicationThatSaysNothingGetsNoTelemetry() {
        service = newService(mock(OpenTelemetryBootstrap.class), mock(InvocationManager.class));
        assertFalse(service.isApplicationTelemetryEnabled(config()));
    }

    @Test
    public void anInactiveRequestTracingServiceIsNotActivatedJustToAskIt() {
        service = newService(mock(OpenTelemetryBootstrap.class), mock(InvocationManager.class));
        @SuppressWarnings("unchecked")
        ServiceHandle<RequestTracingService> handle = mock(ServiceHandle.class);
        when(handle.isActive()).thenReturn(false);
        when(service.locator.getServiceHandle(RequestTracingService.class)).thenReturn(handle);

        assertFalse(service.isApplicationTelemetryEnabled(config()));

        verify(handle, never()).getService();
    }

    @Test
    public void explicitlyDisabledApplicationIsNotInitializedEvenWhenRequestTracingIsEnabled() {
        OpenTelemetryBootstrap bootstrap = mock(OpenTelemetryBootstrap.class);
        when(bootstrap.getRuntimeSdk()).thenReturn(null);
        InvocationManager invocationManager = mock(InvocationManager.class);
        service = newService(bootstrap, invocationManager);
        service.postConstruct();
        requestTracing(true);

        setCurrentApp(invocationManager, "appOff");
        service.initializeCurrentApplication(disabledAppConfig());

        verify(bootstrap, never()).buildApplicationSdk(anyString(), any(), any());
        assertNull(service.getCurrentContext());
    }

    private void requestTracing(boolean enabled) {
        RequestTracingService rt = mock(RequestTracingService.class);
        when(rt.isRequestTracingEnabled()).thenReturn(enabled);
        @SuppressWarnings("unchecked")
        ServiceHandle<RequestTracingService> handle = mock(ServiceHandle.class);
        when(handle.isActive()).thenReturn(true);
        when(handle.getService()).thenReturn(rt);
        when(service.locator.getServiceHandle(RequestTracingService.class)).thenReturn(handle);
    }

    private static Config disabledAppConfig() {
        Config cfg = config();
        when(cfg.getOptionalValue(PayaraTelemetryConstants.OTEL_SDK_DISABLED, Boolean.class))
                .thenReturn(Optional.of(true));
        return cfg;
    }

    private static OpenTelemetryService newService(OpenTelemetryBootstrap bootstrap, InvocationManager invocationManager) {
        OpenTelemetryService s = new OpenTelemetryService();
        s.openTelemetryBootstrap = bootstrap;
        s.invocationManager = invocationManager;
        s.locator = mock(ServiceLocator.class);
        return s;
    }

    private static void setCurrentApp(InvocationManager invocationManager, String appName) {
        ComponentInvocation invocation = mock(ComponentInvocation.class);
        when(invocation.getAppName()).thenReturn(appName);
        when(invocationManager.getCurrentInvocation()).thenReturn(invocation);
    }

    private static Config enabledAppConfig(MapEntry... extras) {
        Config cfg = config(extras);
        when(cfg.getOptionalValue(PayaraTelemetryConstants.OTEL_SDK_DISABLED, Boolean.class))
                .thenReturn(Optional.of(false));
        return cfg;
    }

    private static Config config(MapEntry... entries) {
        Config cfg = mock(Config.class);
        when(cfg.getOptionalValue(anyString(), any())).thenReturn(Optional.empty());
        for (MapEntry e : entries) {
            when(cfg.getOptionalValue(e.key, Boolean.class)).thenReturn(Optional.of(e.value));
        }
        return cfg;
    }

    private record MapEntry(String key, boolean value) {
        static MapEntry of(String key, boolean value) {
            return new MapEntry(key, value);
        }
    }
}
