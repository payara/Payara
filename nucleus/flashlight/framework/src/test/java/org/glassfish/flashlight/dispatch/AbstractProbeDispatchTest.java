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
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;
import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AbstractProbeDispatchTest {

    @ProbeProvider(moduleProviderName = "test", moduleName = "core", probeProviderName = "sink")
    public interface Sink {
        @Probe(name = "on")
        void on(@ProbeParam("out") List<Object> out);
    }

    /** Hand-written like the generated dispatch class. */
    static final class Sink_Dispatch extends AbstractProbeDispatch<Sink> implements Sink {

        Sink_Dispatch() {
        }

        @Override
        protected Sink pair(Sink first, Sink rest) {
            return new Pair(first, rest);
        }

        @Override
        public void on(List<Object> out) {
            Sink t = target();
            if (t != null) {
                try { t.on(out); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements Sink {

            private final Sink first;
            private final Sink rest;

            Pair(Sink first, Sink rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void on(List<Object> out) {
                try { first.on(out); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.on(out); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    /** Hand-written like the generated client bridge; tests run without a server. */
    static final class Sink_ClientBridge extends AbstractClientBridge implements Sink {

        private final MethodHandle h0;

        Sink_ClientBridge(Object client, MethodHandle[] handles) {
            super(client);
            h0 = handles[0];
        }

        @Override
        protected boolean gate() {
            return true;
        }

        @Override
        public void on(List<Object> out) {
            MethodHandle h = h0;
            if (h != null && gate()) {
                try { h.invokeExact(out); } catch (Throwable t) { failed(t); }
            }
        }
    }

    static final class L implements Sink {
        @Override
        public void on(List<Object> out) {
            out.add(this);
        }
    }

    static final class Thrower implements Sink {
        @Override
        public void on(List<Object> out) {
            throw new IllegalStateException("boom");
        }
    }

    static List<Object> walk(Sink_Dispatch d) {
        List<Object> out = new ArrayList<>();
        d.on(out);
        return out;
    }

    @Test
    public void emptyDispatcherDeliversNothing() {
        Sink_Dispatch d = new Sink_Dispatch();
        assertTrue(walk(d).isEmpty());
    }

    @Test
    public void singleListenerReceivesTheEvent() {
        Sink_Dispatch d = new Sink_Dispatch();
        L a = new L();
        assertTrue(d.add(a));
        assertEquals(Arrays.asList(a), walk(d));
    }

    @Test
    public void addKeepsRegistrationOrder() {
        Sink_Dispatch d = new Sink_Dispatch();
        L a = new L();
        L b = new L();
        L c = new L();
        d.add(a);
        d.add(b);
        d.add(c);
        assertEquals(Arrays.asList(a, b, c), walk(d));
    }

    @Test
    public void addOfTheSameInstanceIsIgnored() {
        Sink_Dispatch d = new Sink_Dispatch();
        L a = new L();
        assertTrue(d.add(a));
        assertFalse(d.add(a));
        assertEquals(Arrays.asList(a), walk(d));
    }

    @Test
    public void bridgesOfTheSameClientDeliverOnce() throws Exception {
        Sink_Dispatch d = new Sink_Dispatch();
        L client = new L();
        MethodHandle handle = MethodHandles.lookup()
                .findVirtual(L.class, "on", MethodType.methodType(void.class, List.class))
                .bindTo(client);
        Sink_ClientBridge b1 = new Sink_ClientBridge(client, new MethodHandle[] {handle});
        Sink_ClientBridge b2 = new Sink_ClientBridge(client, new MethodHandle[] {handle});
        assertTrue(d.add(b1));
        assertFalse(d.add(b2));
        assertEquals(Arrays.asList(client), walk(d));
        assertFalse(d.remove(b2));
        assertTrue(d.remove(b1));
    }

    @Test
    public void removeKeepsTheOthersInOrder() {
        Sink_Dispatch d = new Sink_Dispatch();
        L a = new L();
        L b = new L();
        L c = new L();
        d.add(a);
        d.add(b);
        d.add(c);
        assertTrue(d.remove(b));
        assertEquals(Arrays.asList(a, c), walk(d));
    }

    @Test
    public void removeOfAbsentListenerReturnsFalse() {
        Sink_Dispatch d = new Sink_Dispatch();
        L a = new L();
        assertFalse(d.remove(a));
        d.add(new L());
        assertFalse(d.remove(a));
    }

    @Test
    public void targetReadBeforeAChangeStaysUnchanged() {
        Sink_Dispatch d = new Sink_Dispatch();
        L a = new L();
        L b = new L();
        L c = new L();
        d.add(a);
        d.add(b);
        Sink t = d.target();
        d.add(c);
        d.remove(a);
        List<Object> out = new ArrayList<>();
        t.on(out);
        assertEquals(Arrays.asList(a, b), out);
    }

    @Test
    public void throwingListenerIsIsolatedInEveryPosition() {
        for (int position = 0; position < 3; position++) {
            Sink_Dispatch d = new Sink_Dispatch();
            L first = new L();
            L second = new L();
            List<Sink> order = new ArrayList<>(Arrays.asList(first, second));
            order.add(position, new Thrower());
            for (Sink s : order) {
                assertTrue(d.add(s));
            }
            assertEquals("thrower at " + position, Arrays.asList(first, second), walk(d));
        }
    }

    /** A listener that throws and counts the events it was called for. */
    static final class CountingThrower implements Sink {
        int calls;

        @Override
        public void on(List<Object> out) {
            calls++;
            throw new IllegalStateException("boom");
        }
    }

    /** A client of the bridge route whose listener method throws. */
    public static final class BridgeThrower {
        int calls;

        public void on(List<Object> out) {
            calls++;
            throw new IllegalStateException("bridge boom");
        }
    }

    /**
     * A throwing listener, plain or of the bridge route, is called once per event in every position, the others get
     * each event once and in order, and the failure of each listener class is logged once however often it throws.
     */
    @Test
    public void throwingListenerIsCalledOncePerEventAndItsFailureIsLoggedOnce() throws Throwable {
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (FlashlightLoggerInfo.LISTENER_FAILED.equals(record.getMessage())) {
                    records.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger logger = FlashlightLoggerInfo.getLogger();
        logger.addHandler(handler);
        try {
            for (int position = 0; position < 3; position++) {
                CountingThrower thrower = new CountingThrower();
                L first = new L();
                L second = new L();
                List<Sink> order = new ArrayList<>(Arrays.asList(first, second));
                order.add(position, thrower);
                Sink_Dispatch d = new Sink_Dispatch();
                for (Sink s : order) {
                    assertTrue(d.add(s));
                }
                for (int event = 1; event <= 2; event++) {
                    assertEquals("others, position " + position, Arrays.asList(first, second), walk(d));
                    assertEquals("thrower calls, position " + position, event, thrower.calls);
                }
            }

            BridgeThrower bridgeClient = new BridgeThrower();
            MethodHandle handle = MethodHandles.lookup()
                    .findVirtual(BridgeThrower.class, "on", MethodType.methodType(void.class, List.class))
                    .bindTo(bridgeClient);
            Sink bridge = new Sink_ClientBridge(bridgeClient, new MethodHandle[] {handle});
            L first = new L();
            L second = new L();
            Sink_Dispatch d = new Sink_Dispatch();
            assertTrue(d.add(first));
            assertTrue(d.add(bridge));
            assertTrue(d.add(second));
            for (int event = 1; event <= 2; event++) {
                assertEquals("others, bridge", Arrays.asList(first, second), walk(d));
                assertEquals("bridge thrower calls", event, bridgeClient.calls);
            }

            assertEquals("one warning per listener class", 2, records.size());
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    public void virtualMachineErrorIsRethrown() {
        Sink_Dispatch d = new Sink_Dispatch();
        d.add((Sink) out -> {
            throw new StackOverflowError();
        });
        try {
            d.on(new ArrayList<>());
            fail("expected StackOverflowError");
        } catch (StackOverflowError expected) {
            // rethrown, not isolated
        }
    }

    @Test(expected = NullPointerException.class)
    public void addNullThrowsNullPointerException() {
        new Sink_Dispatch().add(null);
    }
}
