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

import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter;
import io.opentelemetry.exporter.otlp.metrics.OtlpGrpcMetricExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.export.MemoryMode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.Aggregation;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static fish.payara.telemetry.service.OtlpEndpointGate.State.CLOSED;
import static fish.payara.telemetry.service.OtlpEndpointGate.State.OPEN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class GatingOtlpExportersTest {

    private static final String OTLP_ENDPOINT = "otel.exporter.otlp.endpoint";

    private List<Runnable> cleanups;

    @Before
    public void setUp() {
        cleanups = new ArrayList<>();
    }

    @After
    public void tearDown() {
        cleanups.forEach(Runnable::run);
    }

    @Test
    public void hasExplicitEndpointIsFalseWhenUnset() {
        assertFalse(GatingOtlpExporters.hasExplicitEndpoint("traces", config()));
    }

    @Test
    public void hasExplicitEndpointIgnoresBlankValues() {
        assertFalse(GatingOtlpExporters.hasExplicitEndpoint("traces", config(OTLP_ENDPOINT, "   ")));
    }

    @Test
    public void hasExplicitEndpointDetectsCommonEndpoint() {
        assertTrue(GatingOtlpExporters.hasExplicitEndpoint("traces", config(OTLP_ENDPOINT, "http://localhost:14317")));
        assertTrue(GatingOtlpExporters.hasExplicitEndpoint("metrics", config(OTLP_ENDPOINT, "http://localhost:14317")));
    }

    @Test
    public void hasExplicitEndpointDetectsPerSignalEndpointOnly() {
        ConfigProperties config = config("otel.exporter.otlp.metrics.endpoint", "http://localhost:14317");

        assertTrue(GatingOtlpExporters.hasExplicitEndpoint("metrics", config));
        assertFalse(GatingOtlpExporters.hasExplicitEndpoint("traces", config));
    }

    @Test
    public void defaultPortIs4317ForGrpcExporters() {
        assertEquals(4317, GatingOtlpExporters.defaultPort(otlpSpanExporter()));
        assertEquals(4317, GatingOtlpExporters.defaultPort(otlpMetricExporter()));
        assertEquals(4317, GatingOtlpExporters.defaultPort(otlpLogRecordExporter()));
    }

    @Test
    public void defaultPortIs4318ForHttpExporters() {
        assertEquals(4318, GatingOtlpExporters.defaultPort(httpSpanExporter()));
        assertEquals(4318, GatingOtlpExporters.defaultPort(httpMetricExporter()));
        assertEquals(4318, GatingOtlpExporters.defaultPort(httpLogRecordExporter()));
    }

    @Test
    public void nonOtlpExportersAreReturnedUnchanged() {
        GatingOtlpExporters gating = new GatingOtlpExporters();
        ConfigProperties config = config();
        MetricExporter metric = new FakeMetricExporter();
        SpanExporter span = new FakeSpanExporter();
        LogRecordExporter log = new FakeLogRecordExporter();

        assertSame(metric, gating.wrapMetricExporter(metric, config));
        assertSame(span, gating.wrapSpanExporter(span, config));
        assertSame(log, gating.wrapLogRecordExporter(log, config));
        assertTrue(gating.getGates().isEmpty());
    }

    @Test
    public void otlpExportersWithCommonEndpointAreNotWrapped() {
        GatingOtlpExporters gating = new GatingOtlpExporters();
        ConfigProperties config = config(OTLP_ENDPOINT, "http://localhost:14317");
        MetricExporter metric = otlpMetricExporter();
        SpanExporter span = otlpSpanExporter();
        LogRecordExporter log = otlpLogRecordExporter();

        assertSame(metric, gating.wrapMetricExporter(metric, config));
        assertSame(span, gating.wrapSpanExporter(span, config));
        assertSame(log, gating.wrapLogRecordExporter(log, config));
        assertTrue(gating.getGates().isEmpty());
    }

    @Test
    public void perSignalEndpointDoesNotAffectOtherSignals() {
        GatingOtlpExporters gating = new GatingOtlpExporters();
        ConfigProperties config = config("otel.exporter.otlp.metrics.endpoint", "http://localhost:14317");
        MetricExporter metric = otlpMetricExporter();
        SpanExporter span = otlpSpanExporter();

        assertSame(metric, gating.wrapMetricExporter(metric, config));
        assertTrue(gating.wrapSpanExporter(span, config) instanceof GatingOtlpExporters.GatingSpanExporter);
    }

    @Test
    public void implicitOtlpExportersAreWrappedAndShareLoopbackGate() {
        GatingOtlpExporters gating = new GatingOtlpExporters();
        ConfigProperties config = config();

        MetricExporter metric = gating.wrapMetricExporter(otlpMetricExporter(), config);
        SpanExporter span = gating.wrapSpanExporter(otlpSpanExporter(), config);
        LogRecordExporter log = gating.wrapLogRecordExporter(otlpLogRecordExporter(), config);

        assertTrue(metric instanceof GatingOtlpExporters.GatingMetricExporter);
        assertTrue(span instanceof GatingOtlpExporters.GatingSpanExporter);
        assertTrue(log instanceof GatingOtlpExporters.GatingLogRecordExporter);
        assertEquals(1, gating.getGates().size());
        OtlpEndpointGate shared = gating.getGates().get(4317);
        assertSame(shared, ((GatingOtlpExporters.GatingMetricExporter) metric).gate());
        assertSame(shared, ((GatingOtlpExporters.GatingSpanExporter) span).gate());
        assertSame(shared, ((GatingOtlpExporters.GatingLogRecordExporter) log).gate());
    }

    @Test
    public void mixedProtocolsUseSeparateGatesPerPort() {
        GatingOtlpExporters gating = new GatingOtlpExporters();
        ConfigProperties config = config();

        SpanExporter span = gating.wrapSpanExporter(otlpSpanExporter(), config);
        MetricExporter metric = gating.wrapMetricExporter(httpMetricExporter(), config);

        assertEquals(2, gating.getGates().size());
        OtlpEndpointGate grpcGate = gating.getGates().get(4317);
        OtlpEndpointGate httpGate = gating.getGates().get(4318);
        assertNotNull(grpcGate);
        assertNotNull(httpGate);
        assertNotSame(grpcGate, httpGate);
        assertSame(grpcGate, ((GatingOtlpExporters.GatingSpanExporter) span).gate());
        assertSame(httpGate, ((GatingOtlpExporters.GatingMetricExporter) metric).gate());
    }

    @Test
    public void gatingMetricExporterSkipsDelegateWhenGateOpen() {
        FakeMetricExporter delegate = new FakeMetricExporter();
        MetricExporter exporter = new GatingOtlpExporters.GatingMetricExporter(delegate, openGate());

        assertTrue(exporter.export(List.of()).isSuccess());
        assertEquals(0, delegate.exportCalls);
    }

    @Test
    public void gatingMetricExporterTripsGateOnConnectFailure() {
        FakeMetricExporter delegate = new FakeMetricExporter();
        OtlpEndpointGate gate = closedGate();
        MetricExporter exporter = new GatingOtlpExporters.GatingMetricExporter(delegate, gate);
        delegate.exportResult = CompletableResultCode.ofExceptionalFailure(new ConnectException("refused"));

        assertSame(delegate.exportResult, exporter.export(List.of()));
        assertEquals(1, delegate.exportCalls);
        assertEquals(OPEN, gate.getState());
    }

    @Test
    public void gatingMetricExporterDelegatesFlushShutdownAndMetadata() {
        FakeMetricExporter delegate = new FakeMetricExporter();
        MetricExporter exporter = new GatingOtlpExporters.GatingMetricExporter(delegate, closedGate());

        assertSame(delegate.flushResult, exporter.flush());
        assertEquals(1, delegate.flushCalls);
        assertSame(delegate.shutdownResult, exporter.shutdown());
        assertEquals(1, delegate.shutdownCalls);
        assertEquals(AggregationTemporality.DELTA, exporter.getAggregationTemporality(InstrumentType.COUNTER));
        assertEquals(InstrumentType.COUNTER, delegate.lastTemporalityType);
        assertSame(delegate.aggregation, exporter.getDefaultAggregation(InstrumentType.HISTOGRAM));
        assertEquals(InstrumentType.HISTOGRAM, delegate.lastAggregationType);
        assertEquals(MemoryMode.REUSABLE_DATA, exporter.getMemoryMode());
    }

    @Test
    public void gatingSpanExporterSkipsDelegateWhenGateOpen() {
        FakeSpanExporter delegate = new FakeSpanExporter();
        SpanExporter exporter = new GatingOtlpExporters.GatingSpanExporter(delegate, openGate());

        assertTrue(exporter.export(List.of()).isSuccess());
        assertEquals(0, delegate.exportCalls);
    }

    @Test
    public void gatingSpanExporterTripsGateOnConnectFailure() {
        FakeSpanExporter delegate = new FakeSpanExporter();
        OtlpEndpointGate gate = closedGate();
        SpanExporter exporter = new GatingOtlpExporters.GatingSpanExporter(delegate, gate);
        delegate.exportResult = CompletableResultCode.ofExceptionalFailure(new ConnectException("refused"));

        assertSame(delegate.exportResult, exporter.export(List.of()));
        assertEquals(1, delegate.exportCalls);
        assertEquals(OPEN, gate.getState());
    }

    @Test
    public void gatingSpanExporterDelegatesFlushAndShutdown() {
        FakeSpanExporter delegate = new FakeSpanExporter();
        SpanExporter exporter = new GatingOtlpExporters.GatingSpanExporter(delegate, closedGate());

        assertSame(delegate.flushResult, exporter.flush());
        assertEquals(1, delegate.flushCalls);
        assertSame(delegate.shutdownResult, exporter.shutdown());
        assertEquals(1, delegate.shutdownCalls);
    }

    @Test
    public void gatingLogRecordExporterSkipsDelegateWhenGateOpen() {
        FakeLogRecordExporter delegate = new FakeLogRecordExporter();
        LogRecordExporter exporter = new GatingOtlpExporters.GatingLogRecordExporter(delegate, openGate());

        assertTrue(exporter.export(List.of()).isSuccess());
        assertEquals(0, delegate.exportCalls);
    }

    @Test
    public void gatingLogRecordExporterTripsGateOnConnectFailure() {
        FakeLogRecordExporter delegate = new FakeLogRecordExporter();
        OtlpEndpointGate gate = closedGate();
        LogRecordExporter exporter = new GatingOtlpExporters.GatingLogRecordExporter(delegate, gate);
        delegate.exportResult = CompletableResultCode.ofExceptionalFailure(new ConnectException("refused"));

        assertSame(delegate.exportResult, exporter.export(List.of()));
        assertEquals(1, delegate.exportCalls);
        assertEquals(OPEN, gate.getState());
    }

    @Test
    public void gatingLogRecordExporterDelegatesFlushAndShutdown() {
        FakeLogRecordExporter delegate = new FakeLogRecordExporter();
        LogRecordExporter exporter = new GatingOtlpExporters.GatingLogRecordExporter(delegate, closedGate());

        assertSame(delegate.flushResult, exporter.flush());
        assertEquals(1, delegate.flushCalls);
        assertSame(delegate.shutdownResult, exporter.shutdown());
        assertEquals(1, delegate.shutdownCalls);
    }

    private OtlpEndpointGate openGate() {
        OtlpEndpointGate gate = new OtlpEndpointGate(4317, InstantSource.fixed(Instant.EPOCH), () -> false);
        gate.tryAcquire();
        assertEquals(OPEN, gate.getState());
        return gate;
    }

    private OtlpEndpointGate closedGate() {
        OtlpEndpointGate gate = new OtlpEndpointGate(4317, InstantSource.fixed(Instant.EPOCH), () -> true);
        gate.tryAcquire();
        assertEquals(CLOSED, gate.getState());
        return gate;
    }

    private MetricExporter otlpMetricExporter() {
        OtlpGrpcMetricExporter exporter = OtlpGrpcMetricExporter.getDefault();
        cleanups.add(exporter::shutdown);
        return exporter;
    }

    private SpanExporter otlpSpanExporter() {
        OtlpGrpcSpanExporter exporter = OtlpGrpcSpanExporter.getDefault();
        cleanups.add(exporter::shutdown);
        return exporter;
    }

    private LogRecordExporter otlpLogRecordExporter() {
        OtlpGrpcLogRecordExporter exporter = OtlpGrpcLogRecordExporter.getDefault();
        cleanups.add(exporter::shutdown);
        return exporter;
    }

    private MetricExporter httpMetricExporter() {
        OtlpHttpMetricExporter exporter = OtlpHttpMetricExporter.getDefault();
        cleanups.add(exporter::shutdown);
        return exporter;
    }

    private SpanExporter httpSpanExporter() {
        OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.getDefault();
        cleanups.add(exporter::shutdown);
        return exporter;
    }

    private LogRecordExporter httpLogRecordExporter() {
        OtlpHttpLogRecordExporter exporter = OtlpHttpLogRecordExporter.getDefault();
        cleanups.add(exporter::shutdown);
        return exporter;
    }

    private static ConfigProperties config(String... keysAndValues) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            values.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return (ConfigProperties) Proxy.newProxyInstance(ConfigProperties.class.getClassLoader(),
                new Class<?>[]{ConfigProperties.class},
                (proxy, method, args) -> {
                    if ("getString".equals(method.getName())) {
                        return values.get((String) args[0]);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static class FakeMetricExporter implements MetricExporter {

        CompletableResultCode flushResult = CompletableResultCode.ofSuccess();
        CompletableResultCode shutdownResult = CompletableResultCode.ofSuccess();
        Aggregation aggregation = Aggregation.lastValue();
        CompletableResultCode exportResult = CompletableResultCode.ofSuccess();
        int exportCalls;
        int flushCalls;
        int shutdownCalls;
        InstrumentType lastTemporalityType;
        InstrumentType lastAggregationType;

        @Override
        public CompletableResultCode export(Collection<MetricData> metrics) {
            exportCalls++;
            return exportResult;
        }

        @Override
        public CompletableResultCode flush() {
            flushCalls++;
            return flushResult;
        }

        @Override
        public CompletableResultCode shutdown() {
            shutdownCalls++;
            return shutdownResult;
        }

        @Override
        public AggregationTemporality getAggregationTemporality(InstrumentType instrumentType) {
            lastTemporalityType = instrumentType;
            return AggregationTemporality.DELTA;
        }

        @Override
        public Aggregation getDefaultAggregation(InstrumentType instrumentType) {
            lastAggregationType = instrumentType;
            return aggregation;
        }

        @Override
        public MemoryMode getMemoryMode() {
            return MemoryMode.REUSABLE_DATA;
        }
    }

    private static class FakeSpanExporter implements SpanExporter {

        CompletableResultCode flushResult = CompletableResultCode.ofSuccess();
        CompletableResultCode shutdownResult = CompletableResultCode.ofSuccess();
        CompletableResultCode exportResult = CompletableResultCode.ofSuccess();
        int exportCalls;
        int flushCalls;
        int shutdownCalls;

        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            exportCalls++;
            return exportResult;
        }

        @Override
        public CompletableResultCode flush() {
            flushCalls++;
            return flushResult;
        }

        @Override
        public CompletableResultCode shutdown() {
            shutdownCalls++;
            return shutdownResult;
        }
    }

    private static class FakeLogRecordExporter implements LogRecordExporter {

        CompletableResultCode flushResult = CompletableResultCode.ofSuccess();
        CompletableResultCode shutdownResult = CompletableResultCode.ofSuccess();
        CompletableResultCode exportResult = CompletableResultCode.ofSuccess();
        int exportCalls;
        int flushCalls;
        int shutdownCalls;

        @Override
        public CompletableResultCode export(Collection<LogRecordData> logs) {
            exportCalls++;
            return exportResult;
        }

        @Override
        public CompletableResultCode flush() {
            flushCalls++;
            return flushResult;
        }

        @Override
        public CompletableResultCode shutdown() {
            shutdownCalls++;
            return shutdownResult;
        }
    }
}
