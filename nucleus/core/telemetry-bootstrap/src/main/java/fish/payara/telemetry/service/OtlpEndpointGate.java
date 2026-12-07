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

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Gates implicit loopback OTLP exports on TCP reachability of the default collector port.
 * <p>
 * When no OTLP endpoint is configured, the exporter targets {@code localhost}. If nothing listens there,
 * exports would fail on every interval, flooding the logs and stalling retries and shutdown. This gate
 * probes the port before exporting and, while the collector is unreachable, backs off exponentially
 * (30 seconds up to 5 minutes) between probes.
 * </p>
 */
final class OtlpEndpointGate {

    private static final Logger LOGGER = Logger.getLogger(OtlpEndpointGate.class.getName());
    private static final Duration INITIAL_BACKOFF = Duration.ofSeconds(30);
    private static final Duration MAX_BACKOFF = Duration.ofMinutes(5);
    private static final Duration PROBE_CONNECT_TIMEOUT = Duration.ofMillis(100);
    private static final int MAX_CAUSE_DEPTH = 10;

    private int port;
    private InstantSource clock;
    private BooleanSupplier probe;

    private State state = State.UNKNOWN;
    private Instant nextProbeAt;
    private Duration currentBackoff = INITIAL_BACKOFF;

    OtlpEndpointGate(int port) {
        this(port, InstantSource.system(), () -> probeLoopbackPort(port));
    }

    OtlpEndpointGate(int port, InstantSource clock, BooleanSupplier probe) {
        this.port = port;
        this.clock = clock;
        this.probe = probe;
    }

    /**
     * Decides whether an export may proceed.
     * <p>
     * When the gate is {@code OPEN}, the probe runs only once the cooldown has elapsed. A failed probe doubles
     * the cooldown, capped at 5 minutes. The first transition to {@code OPEN} or back to reachable logs a single
     * {@code INFO} message rather than one per export.
     * </p>
     *
     * @return {@code true} if the export may proceed, {@code false} if it must be skipped
     */
    synchronized boolean tryAcquire() {
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN) {
            Instant now = clock.instant();
            if (now.isBefore(nextProbeAt)) {
                return false;
            }
            if (probe.getAsBoolean()) {
                state = State.CLOSED;
                currentBackoff = INITIAL_BACKOFF;
                LOGGER.log(Level.INFO, "OTLP receiver is now reachable on localhost:{0}; resuming telemetry export.",
                        Integer.toString(port));
                return true;
            }
            currentBackoff = minDuration(currentBackoff.multipliedBy(2), MAX_BACKOFF);
            nextProbeAt = now.plus(currentBackoff);
            return false;
        }
        if (probe.getAsBoolean()) {
            state = State.CLOSED;
            currentBackoff = INITIAL_BACKOFF;
            return true;
        }
        state = State.OPEN;
        currentBackoff = INITIAL_BACKOFF;
        nextProbeAt = clock.instant().plus(currentBackoff);
        LOGGER.log(Level.INFO, "No OTLP receiver reachable on localhost:{0}; pausing implicit OTLP telemetry export until available.",
                Integer.toString(port));
        return false;
    }

    /**
     * Trips the gate to {@code OPEN} when an export fails with a connectivity error, such as a refused connection,
     * unknown host, socket timeout, or socket exception, found anywhere in the cause chain.
     * Other failures and successful results leave the gate unchanged.
     *
     * @param result the completed export result; may be {@code null}
     */
    synchronized void onExportComplete(CompletableResultCode result) {
        if (result == null || result.isSuccess()) {
            return;
        }
        if (!isConnectivityFailure(result.getFailureThrowable()) || state == State.OPEN) {
            return;
        }
        state = State.OPEN;
        currentBackoff = INITIAL_BACKOFF;
        nextProbeAt = clock.instant().plus(currentBackoff);
        LOGGER.log(Level.INFO, "Lost connection to OTLP receiver on localhost:{0}; pausing implicit OTLP telemetry export until available.",
                Integer.toString(port));
    }

    synchronized State getState() {
        return state;
    }

    private static boolean isConnectivityFailure(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof ConnectException
                    || current instanceof UnknownHostException
                    || current instanceof SocketTimeoutException
                    || current instanceof SocketException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    static List<InetAddress> loopbackAddresses() {
        InetAddress primary = InetAddress.getLoopbackAddress();
        if (Boolean.getBoolean("java.net.preferIPv4Stack")) {
            return List.of(primary);
        }
        InetAddress alternate = primary.getAddress().length == 4
                ? literal(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1})
                : literal(new byte[]{127, 0, 0, 1});
        return List.of(primary, alternate);
    }

    static boolean probeAddresses(List<InetAddress> addresses, Predicate<InetAddress> connector) {
        for (InetAddress address : addresses) {
            if (connector.test(address)) {
                return true;
            }
        }
        return false;
    }

    private static boolean probeLoopbackPort(int port) {
        return probeAddresses(loopbackAddresses(), address -> tryConnect(address, port));
    }

    private static boolean tryConnect(InetAddress address, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port),
                    Math.toIntExact(PROBE_CONNECT_TIMEOUT.toMillis()));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static InetAddress literal(byte[] address) {
        try {
            return InetAddress.getByAddress("localhost", address);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Duration minDuration(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    enum State {
        UNKNOWN,
        CLOSED,
        OPEN
    }
}
