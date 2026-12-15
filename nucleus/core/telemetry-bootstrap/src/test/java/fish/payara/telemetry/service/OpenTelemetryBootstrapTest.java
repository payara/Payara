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
package fish.payara.telemetry.service;

import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter;
import io.opentelemetry.exporter.otlp.metrics.OtlpGrpcMetricExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizer;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.glassfish.api.admin.RuntimeType;
import org.glassfish.api.admin.ServerEnvironment;
import org.glassfish.hk2.api.IterableProvider;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class OpenTelemetryBootstrapTest {

    private OpenTelemetryBootstrap bootstrap;

    @Before
    public void setUp() {
        bootstrap = new OpenTelemetryBootstrap();
        bootstrap.serverEnvironment = serverEnvironment();
        bootstrap.serverCustomizations = emptyProvider();
        bootstrap.sdkListeners = emptyProvider();
    }

    @Test
    public void defaultExportersAreWrappedByEndpointGating() {
        CapturedExporters captured = new CapturedExporters();
        OpenTelemetrySdk sdk = bootstrap.buildApplicationSdk("test-app", null, captured);
        try {
            assertTrue(captured.span instanceof GatingOtlpExporters.GatingSpanExporter);
            assertTrue(captured.metric instanceof GatingOtlpExporters.GatingMetricExporter);
            assertTrue(captured.log instanceof GatingOtlpExporters.GatingLogRecordExporter);
        } finally {
            sdk.close();
        }
    }

    @Test
    public void noneExportersAreNotWrapped() {
        Consumer<AutoConfigurationCustomizer> customizer = b -> b.addPropertiesCustomizer(config -> Map.of(
                "otel.traces.exporter", "none",
                "otel.metrics.exporter", "none",
                "otel.logs.exporter", "none"));
        CapturedExporters captured = new CapturedExporters();
        OpenTelemetrySdk sdk = bootstrap.buildApplicationSdk("test-app", null, customizer.andThen(captured));
        try {
            assertNull(captured.span);
            assertNull(captured.metric);
            assertNull(captured.log);
        } finally {
            sdk.close();
        }
    }

    @Test
    public void explicitEndpointKeepsOtlpExportersUnwrapped() {
        Consumer<AutoConfigurationCustomizer> customizer = b -> b.addPropertiesCustomizer(config -> Map.of(
                "otel.exporter.otlp.endpoint", "http://localhost:14317"));
        CapturedExporters captured = new CapturedExporters();
        OpenTelemetrySdk sdk = bootstrap.buildApplicationSdk("test-app", null, customizer.andThen(captured));
        try {
            assertTrue(captured.span instanceof OtlpGrpcSpanExporter);
            assertTrue(captured.metric instanceof OtlpGrpcMetricExporter);
            assertTrue(captured.log instanceof OtlpGrpcLogRecordExporter);
        } finally {
            sdk.close();
        }
    }

    @Test
    public void defaultMetricExportDoesNotEmitWarningOrSevereLogsWhenUnreachable() throws InterruptedException {
        List<LogRecord> published = Collections.synchronizedList(new ArrayList<>());
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                published.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger metricLogger = Logger.getLogger("io.opentelemetry.sdk.metrics.export.PeriodicMetricReader");
        Logger grpcLogger = Logger.getLogger("io.opentelemetry.exporter.otlp.internal.GrpcExporter");
        metricLogger.addHandler(handler);
        grpcLogger.addHandler(handler);
        try {
            OpenTelemetrySdk sdk = bootstrap.buildApplicationSdk("test-app", null,
                    b -> b.addPropertiesCustomizer(c -> Map.of("otel.metric.export.interval", "25ms")));
            try {
                sdk.getMeter("test").counterBuilder("test.counter").build().add(1);
                sdk.getSdkMeterProvider().forceFlush().join(5, TimeUnit.SECONDS);
                Thread.sleep(100);
            } finally {
                sdk.close();
            }
        } finally {
            metricLogger.removeHandler(handler);
            grpcLogger.removeHandler(handler);
        }
        List<LogRecord> warningOrSevere = new ArrayList<>();
        for (LogRecord record : published) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                warningOrSevere.add(record);
            }
        }
        assertEquals(Collections.emptyList(), warningOrSevere);
    }

    private static final class CapturedExporters implements Consumer<AutoConfigurationCustomizer> {
        private SpanExporter span;
        private MetricExporter metric;
        private LogRecordExporter log;

        @Override
        public void accept(AutoConfigurationCustomizer builder) {
            builder.addSpanExporterCustomizer((e, c) -> {
                        span = e;
                        return e;
                    })
                    .addMetricExporterCustomizer((e, c) -> {
                        metric = e;
                        return e;
                    })
                    .addLogRecordExporterCustomizer((e, c) -> {
                        log = e;
                        return e;
                    });
        }
    }

    private static ServerEnvironment serverEnvironment() {
        return (ServerEnvironment) Proxy.newProxyInstance(ServerEnvironment.class.getClassLoader(),
                new Class<?>[]{ServerEnvironment.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getDomainName" -> "domain1";
                    case "getInstanceName" -> "server";
                    case "getRuntimeType" -> RuntimeType.DAS;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @SuppressWarnings("unchecked")
    private static <T> IterableProvider<T> emptyProvider() {
        return (IterableProvider<T>) Proxy.newProxyInstance(IterableProvider.class.getClassLoader(),
                new Class<?>[]{IterableProvider.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "iterator" -> Collections.emptyIterator();
                    case "forEach" -> null;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
