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

import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizer;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.export.MemoryMode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.Aggregation;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static fish.payara.telemetry.service.PayaraTelemetryConstants.OTEL_EXPORTER_OTLP_ENDPOINT;
import static fish.payara.telemetry.service.PayaraTelemetryConstants.OTEL_EXPORTER_OTLP_PROTOCOL;

/**
 * Wraps implicit OTLP exporters with an {@link OtlpEndpointGate} when no common or per-signal OTLP endpoint is
 * configured.
 * <p>
 * Gates are stateful and kept per SDK instance, keyed by the default port for the signal's protocol. Signals that
 * share a port share a gate, so one unreachable collector pauses all of them together.
 * </p>
 */
final class GatingOtlpExporters {

    static final String GRPC_PROTOCOL = "grpc";
    static final String HTTP_PROTOBUF_PROTOCOL = "http/protobuf";
    static final String HTTP_JSON_PROTOCOL = "http/json";
    static final int DEFAULT_GRPC_PORT = 4317;
    static final int DEFAULT_HTTP_PORT = 4318;
    static final String OTLP_EXPORTER_PACKAGE_PREFIX = "io.opentelemetry.exporter.otlp.";

    private Map<Integer, OtlpEndpointGate> gates = new ConcurrentHashMap<>();

    /**
     * Registers metric, span, and log record exporter customizers on the given builder. All three share this
     * instance's per-port gates.
     *
     * @param builder the auto-configuration customizer to register with
     */
    void customize(AutoConfigurationCustomizer builder) {
        builder.addMetricExporterCustomizer(this::wrapMetricExporter)
                .addSpanExporterCustomizer(this::wrapSpanExporter)
                .addLogRecordExporterCustomizer(this::wrapLogRecordExporter);
    }

    /**
     * Wraps the metric exporter in a {@link GatingMetricExporter} if it is an implicit OTLP exporter.
     * Any other exporter, or one with an explicit metrics or common OTLP endpoint, is returned unchanged.
     *
     * @param exporter the exporter produced by the SDK
     * @param config the configuration the SDK was built with
     * @return the gated exporter, or {@code exporter} itself
     */
    MetricExporter wrapMetricExporter(MetricExporter exporter, ConfigProperties config) {
        if (!isOtlpExporter(exporter) || hasExplicitEndpoint("metrics", config)) {
            return exporter;
        }
        return new GatingMetricExporter(exporter, gateFor("metrics", config));
    }

    /**
     * Wraps the span exporter in a {@link GatingSpanExporter} if it is an implicit OTLP exporter.
     * Any other exporter, or one with an explicit traces or common OTLP endpoint, is returned unchanged.
     *
     * @param exporter the exporter produced by the SDK
     * @param config the configuration the SDK was built with
     * @return the gated exporter, or {@code exporter} itself
     */
    SpanExporter wrapSpanExporter(SpanExporter exporter, ConfigProperties config) {
        if (!isOtlpExporter(exporter) || hasExplicitEndpoint("traces", config)) {
            return exporter;
        }
        return new GatingSpanExporter(exporter, gateFor("traces", config));
    }

    /**
     * Wraps the log record exporter in a {@link GatingLogRecordExporter} if it is an implicit OTLP exporter.
     * Any other exporter, or one with an explicit logs or common OTLP endpoint, is returned unchanged.
     *
     * @param exporter the exporter produced by the SDK
     * @param config the configuration the SDK was built with
     * @return the gated exporter, or {@code exporter} itself
     */
    LogRecordExporter wrapLogRecordExporter(LogRecordExporter exporter, ConfigProperties config) {
        if (!isOtlpExporter(exporter) || hasExplicitEndpoint("logs", config)) {
            return exporter;
        }
        return new GatingLogRecordExporter(exporter, gateFor("logs", config));
    }

    Map<Integer, OtlpEndpointGate> getGates() {
        return gates;
    }

    static boolean hasExplicitEndpoint(String signal, ConfigProperties config) {
        return isConfigured(config.getString("otel.exporter.otlp." + signal + ".endpoint"))
                || isConfigured(config.getString(OTEL_EXPORTER_OTLP_ENDPOINT));
    }

    static int resolveDefaultPort(String signal, ConfigProperties config) {
        String protocol = config.getString("otel.exporter.otlp." + signal + ".protocol");
        if (!isConfigured(protocol)) {
            protocol = config.getString(OTEL_EXPORTER_OTLP_PROTOCOL);
        }
        if (!isConfigured(protocol)) {
            protocol = GRPC_PROTOCOL;
        }
        return HTTP_PROTOBUF_PROTOCOL.equals(protocol) || HTTP_JSON_PROTOCOL.equals(protocol)
                ? DEFAULT_HTTP_PORT
                : DEFAULT_GRPC_PORT;
    }

    static boolean isOtlpExporter(Object exporter) {
        return exporter != null && exporter.getClass().getName().startsWith(OTLP_EXPORTER_PACKAGE_PREFIX);
    }

    private OtlpEndpointGate gateFor(String signal, ConfigProperties config) {
        return gates.computeIfAbsent(resolveDefaultPort(signal, config), OtlpEndpointGate::new);
    }

    private static boolean isConfigured(String value) {
        return value != null && !value.isBlank();
    }

    static final class GatingMetricExporter implements MetricExporter {

        private MetricExporter delegate;
        private OtlpEndpointGate gate;

        GatingMetricExporter(MetricExporter delegate, OtlpEndpointGate gate) {
            this.delegate = delegate;
            this.gate = gate;
        }

        OtlpEndpointGate gate() {
            return gate;
        }

        @Override
        public CompletableResultCode export(Collection<MetricData> metrics) {
            if (!gate.tryAcquire()) {
                return CompletableResultCode.ofSuccess();
            }
            CompletableResultCode result = delegate.export(metrics);
            result.whenComplete(() -> gate.onExportComplete(result));
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return delegate.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return delegate.shutdown();
        }

        @Override
        public AggregationTemporality getAggregationTemporality(InstrumentType instrumentType) {
            return delegate.getAggregationTemporality(instrumentType);
        }

        @Override
        public Aggregation getDefaultAggregation(InstrumentType instrumentType) {
            return delegate.getDefaultAggregation(instrumentType);
        }

        @Override
        public MemoryMode getMemoryMode() {
            return delegate.getMemoryMode();
        }
    }

    static final class GatingSpanExporter implements SpanExporter {

        private SpanExporter delegate;
        private OtlpEndpointGate gate;

        GatingSpanExporter(SpanExporter delegate, OtlpEndpointGate gate) {
            this.delegate = delegate;
            this.gate = gate;
        }

        OtlpEndpointGate gate() {
            return gate;
        }

        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            if (!gate.tryAcquire()) {
                return CompletableResultCode.ofSuccess();
            }
            CompletableResultCode result = delegate.export(spans);
            result.whenComplete(() -> gate.onExportComplete(result));
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return delegate.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return delegate.shutdown();
        }
    }

    static final class GatingLogRecordExporter implements LogRecordExporter {

        private LogRecordExporter delegate;
        private OtlpEndpointGate gate;

        GatingLogRecordExporter(LogRecordExporter delegate, OtlpEndpointGate gate) {
            this.delegate = delegate;
            this.gate = gate;
        }

        OtlpEndpointGate gate() {
            return gate;
        }

        @Override
        public CompletableResultCode export(Collection<LogRecordData> logs) {
            if (!gate.tryAcquire()) {
                return CompletableResultCode.ofSuccess();
            }
            CompletableResultCode result = delegate.export(logs);
            result.whenComplete(() -> gate.onExportComplete(result));
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return delegate.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return delegate.shutdown();
        }
    }
}
