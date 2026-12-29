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

import io.opentelemetry.sdk.common.CompletableResultCode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static fish.payara.telemetry.service.OtlpEndpointGate.State.CLOSED;
import static fish.payara.telemetry.service.OtlpEndpointGate.State.OPEN;
import static fish.payara.telemetry.service.OtlpEndpointGate.State.UNKNOWN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OtlpEndpointGateTest {

    private static final String PREFER_IPV4_STACK = "java.net.preferIPv4Stack";

    private Logger logger;
    private CapturingHandler handler;
    private Instant now = Instant.EPOCH;
    private boolean probeResult;
    private int probeCalls;

    @Before
    public void setUp() {
        logger = Logger.getLogger(OtlpEndpointGate.class.getName());
        handler = new CapturingHandler();
        logger.addHandler(handler);
    }

    @After
    public void tearDown() {
        logger.removeHandler(handler);
    }

    @Test
    public void firstAcquireWithFailingProbeOpensGate() {
        OtlpEndpointGate gate = newGate();

        assertEquals(UNKNOWN, gate.getState());
        assertFalse(gate.tryAcquire());
        assertEquals(OPEN, gate.getState());
        assertEquals(1, probeCalls);
        assertEquals(1, handler.records.size());
        assertEquals(Level.INFO, handler.records.get(0).getLevel());
    }

    @Test
    public void acquireWhenClosedSkipsProbe() {
        OtlpEndpointGate gate = closedGate();

        assertTrue(gate.tryAcquire());
        assertTrue(gate.tryAcquire());

        assertEquals(0, probeCalls);
        assertEquals(CLOSED, gate.getState());
    }

    @Test
    public void acquireBeforeCooldownSkipsProbeAndLogging() {
        OtlpEndpointGate gate = openGate();
        handler.records.clear();

        now = Instant.EPOCH.plusSeconds(29);
        assertFalse(gate.tryAcquire());

        assertEquals(0, probeCalls);
        assertEquals(0, handler.records.size());
    }

    @Test
    public void cooldownDoublesUpToFiveMinutesWithoutLogging() {
        OtlpEndpointGate gate = openGate();
        handler.records.clear();

        assertProbeAt(gate, 30);
        assertNoProbeAt(gate, 89);
        assertProbeAt(gate, 90);
        assertNoProbeAt(gate, 209);
        assertProbeAt(gate, 210);
        assertNoProbeAt(gate, 449);
        assertProbeAt(gate, 450);
        assertNoProbeAt(gate, 749);
        assertProbeAt(gate, 750);
        assertNoProbeAt(gate, 1049);
        assertProbeAt(gate, 1050);
        assertNoProbeAt(gate, 1349);
        assertProbeAt(gate, 1350);

        assertEquals(OPEN, gate.getState());
        assertEquals(0, handler.records.size());
    }

    @Test
    public void recoveryAfterCooldownClosesGateAndLogsOnce() {
        OtlpEndpointGate gate = openGate();
        handler.records.clear();

        now = Instant.EPOCH.plusSeconds(30);
        probeResult = true;
        assertTrue(gate.tryAcquire());

        assertEquals(CLOSED, gate.getState());
        assertEquals(1, handler.records.size());
        assertEquals(Level.INFO, handler.records.get(0).getLevel());
    }

    @Test
    public void connectExceptionOnExportOpensClosedGate() {
        OtlpEndpointGate gate = closedGate();
        handler.records.clear();

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(new ConnectException("Connection refused")));

        assertEquals(OPEN, gate.getState());
        assertEquals(1, handler.records.size());
        assertEquals(Level.INFO, handler.records.get(0).getLevel());
    }

    @Test
    public void nestedConnectExceptionOnExportOpensClosedGate() {
        OtlpEndpointGate gate = closedGate();
        handler.records.clear();

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(
                new RuntimeException(new ConnectException("Connection refused"))));

        assertEquals(OPEN, gate.getState());
        assertEquals(1, handler.records.size());
    }

    @Test
    public void unknownHostExceptionOnExportOpensClosedGate() {
        assertConnectivityFailureOpensGate(new UnknownHostException("collector"));
    }

    @Test
    public void socketTimeoutExceptionOnExportOpensClosedGate() {
        assertConnectivityFailureOpensGate(new SocketTimeoutException("timed out"));
    }

    @Test
    public void socketExceptionOnExportOpensClosedGate() {
        assertConnectivityFailureOpensGate(new SocketException("reset"));
    }

    @Test
    public void nonConnectivityFailureKeepsGateClosed() {
        OtlpEndpointGate gate = closedGate();
        handler.records.clear();

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(new IllegalStateException("boom")));

        assertEquals(CLOSED, gate.getState());
        assertEquals(0, handler.records.size());
    }

    @Test
    public void nullResultKeepsGateClosed() {
        OtlpEndpointGate gate = closedGate();
        handler.records.clear();

        gate.onExportComplete(null);

        assertEquals(CLOSED, gate.getState());
        assertEquals(0, handler.records.size());
    }

    @Test
    public void successfulResultKeepsGateClosed() {
        OtlpEndpointGate gate = closedGate();
        handler.records.clear();

        gate.onExportComplete(CompletableResultCode.ofSuccess());

        assertEquals(CLOSED, gate.getState());
        assertEquals(0, handler.records.size());
    }

    @Test
    public void connectivityFailureAtCauseDepthLimitOpensGate() {
        OtlpEndpointGate gate = closedGate();

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(
                wrap(new ConnectException("refused"), 9)));

        assertEquals(OPEN, gate.getState());
    }

    @Test
    public void connectivityFailureBeyondCauseDepthLimitKeepsGateClosed() {
        OtlpEndpointGate gate = closedGate();

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(
                wrap(new ConnectException("refused"), 10)));

        assertEquals(CLOSED, gate.getState());
    }

    @Test
    public void cyclicCauseChainTerminatesAndKeepsGateClosed() {
        OtlpEndpointGate gate = closedGate();
        CyclicException first = new CyclicException();
        CyclicException second = new CyclicException();
        first.next = second;
        second.next = first;

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(first));

        assertEquals(CLOSED, gate.getState());
    }

    @Test
    public void reachableLoopbackPortAllowsExportAndUnreachablePortOpensGate() throws Exception {
        int port;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = server.getLocalPort();
            assertTrue(new OtlpEndpointGate(port).tryAcquire());
        }

        OtlpEndpointGate gate = new OtlpEndpointGate(port);
        assertFalse(gate.tryAcquire());
        assertEquals(OPEN, gate.getState());
    }

    @Test
    public void loopbackAddressesIncludeAlternateFamilyWhenIPv4StackNotPreferred() throws Exception {
        String previous = System.setProperty(PREFER_IPV4_STACK, "false");
        try {
            List<InetAddress> addresses = OtlpEndpointGate.loopbackAddresses();

            assertEquals(2, addresses.size());
            assertEquals(InetAddress.getLoopbackAddress(), addresses.get(0));
            assertTrue(addresses.get(1).getAddress().length != addresses.get(0).getAddress().length);
            assertTrue(addresses.get(1).isLoopbackAddress());
        } finally {
            restoreProperty(previous);
        }
    }

    @Test
    public void loopbackAddressesSkipIPv6WhenIPv4StackPreferred() throws Exception {
        String previous = System.setProperty(PREFER_IPV4_STACK, "true");
        try {
            List<InetAddress> addresses = OtlpEndpointGate.loopbackAddresses();

            assertEquals(1, addresses.size());
            assertEquals(4, addresses.get(0).getAddress().length);
        } finally {
            restoreProperty(previous);
        }
    }

    @Test
    public void probeAddressesStopsOnFirstSuccess() throws Exception {
        List<InetAddress> addresses = twoLoopbackLiterals();
        List<InetAddress> tried = new ArrayList<>();

        assertTrue(OtlpEndpointGate.probeAddresses(addresses, address -> {
            tried.add(address);
            return true;
        }));

        assertEquals(List.of(addresses.get(0)), tried);
    }

    @Test
    public void probeAddressesFallsBackToSecondAddress() throws Exception {
        List<InetAddress> addresses = twoLoopbackLiterals();
        List<InetAddress> tried = new ArrayList<>();

        assertTrue(OtlpEndpointGate.probeAddresses(addresses, address -> {
            tried.add(address);
            return address.equals(addresses.get(1));
        }));

        assertEquals(addresses, tried);
    }

    @Test
    public void probeAddressesReturnsFalseWhenAllFail() throws Exception {
        List<InetAddress> addresses = twoLoopbackLiterals();
        List<InetAddress> tried = new ArrayList<>();

        assertFalse(OtlpEndpointGate.probeAddresses(addresses, address -> {
            tried.add(address);
            return false;
        }));

        assertEquals(addresses, tried);
    }

    private static List<InetAddress> twoLoopbackLiterals() throws UnknownHostException {
        return List.of(
                InetAddress.getByAddress(new byte[]{127, 0, 0, 1}),
                InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}));
    }

    private static void restoreProperty(String previous) {
        if (previous == null) {
            System.clearProperty(PREFER_IPV4_STACK);
        } else {
            System.setProperty(PREFER_IPV4_STACK, previous);
        }
    }

    private void assertConnectivityFailureOpensGate(Throwable failure) {
        OtlpEndpointGate gate = closedGate();
        handler.records.clear();

        gate.onExportComplete(CompletableResultCode.ofExceptionalFailure(failure));

        assertEquals(OPEN, gate.getState());
        assertEquals(1, handler.records.size());
    }

    private static Throwable wrap(Throwable cause, int wrappers) {
        Throwable current = cause;
        for (int i = 0; i < wrappers; i++) {
            current = new RuntimeException(current);
        }
        return current;
    }

    private OtlpEndpointGate newGate() {
        return new OtlpEndpointGate(4317, () -> now, this::probe);
    }

    private OtlpEndpointGate openGate() {
        OtlpEndpointGate gate = newGate();
        probeResult = false;
        assertFalse(gate.tryAcquire());
        probeCalls = 0;
        return gate;
    }

    private OtlpEndpointGate closedGate() {
        OtlpEndpointGate gate = newGate();
        probeResult = true;
        assertTrue(gate.tryAcquire());
        probeCalls = 0;
        return gate;
    }

    private boolean probe() {
        probeCalls++;
        return probeResult;
    }

    private void assertNoProbeAt(OtlpEndpointGate gate, long second) {
        now = Instant.EPOCH.plusSeconds(second);
        int before = probeCalls;
        assertFalse(gate.tryAcquire());
        assertEquals(before, probeCalls);
    }

    private void assertProbeAt(OtlpEndpointGate gate, long second) {
        now = Instant.EPOCH.plusSeconds(second);
        int before = probeCalls;
        assertFalse(gate.tryAcquire());
        assertEquals(before + 1, probeCalls);
    }

    private static class CyclicException extends RuntimeException {

        private Throwable next;

        @Override
        public synchronized Throwable getCause() {
            return next;
        }
    }

    private static class CapturingHandler extends Handler {

        List<LogRecord> records = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
