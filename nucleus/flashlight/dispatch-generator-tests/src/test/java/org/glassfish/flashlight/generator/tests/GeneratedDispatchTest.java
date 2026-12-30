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

package org.glassfish.flashlight.generator.tests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.generator.tests.fixtures.AllKinds;
import org.glassfish.flashlight.generator.tests.fixtures.ReferenceKinds;
import org.glassfish.flashlight.generator.tests.fixtures.Single;
import org.glassfish.flashlight.generator.tests.fixtures.Tick;
import org.glassfish.flashlight.generator.tests.fixtures.Twin;
import org.glassfish.grizzly.threadpool.ThreadPoolInfo;
import org.junit.After;
import org.junit.Test;

/** The generated {@code _Dispatch} classes, reached through {@link ProbeDispatchers#get} with direct listeners. */
public class GeneratedDispatchTest {

    private static final String[] KINDS = {
        "intProbe 7", "longProbe 8", "stringProbe nine", "boolProbe true", "allTypes 1 2 three false"
    };

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();
    private final List<String> log = new ArrayList<>();

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
    }

    @Test
    public void migratedInterfacesAreRecognised() {
        assertTrue(ProbeDispatchers.isMigrated(AllKinds.class));
        assertTrue(ProbeDispatchers.isMigrated(Single.class));
        assertFalse(ProbeDispatchers.isMigrated(String.class));
        assertTrue(ProbeDispatchers.isMigratedProbe("test:kinds:allKinds:intProbe"));
        assertFalse(ProbeDispatchers.isMigratedProbe("test:kinds:allKinds:missing"));
    }

    @Test
    public void oneListenerReceivesEveryKind() {
        listen(new Recorder("a", log));
        fireAll(kinds());
        assertEquals(perListener("a"), log);
    }

    @Test
    public void twoListenersReceiveInRegistrationOrder() {
        listen(new Recorder("a", log));
        listen(new Recorder("b", log));
        fireAll(kinds());
        assertEquals(perListener("a", "b"), log);
    }

    @Test
    public void fiveListenersReceiveInRegistrationOrder() {
        List<String> names = Arrays.asList("a", "b", "c", "d", "e");
        for (String name : names) {
            listen(new Recorder(name, log));
        }
        fireAll(kinds());
        assertEquals(perListener("a", "b", "c", "d", "e"), log);
    }

    @Test
    public void callDepthDoesNotGrowWithTheNumberOfListeners() {
        List<Integer> depths = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            listen(new DepthRecorder(depths));
        }
        ProbeDispatchers.get(Tick.class).tick(1);
        assertEquals(200, depths.size());
        assertEquals(depths.get(0), depths.get(199));
    }

    @Test
    public void throwingFirstListenerDoesNotStopTheSecond() {
        listen(new FirstThrows());
        listen(new Recorder("b", log));
        fireAll(kinds());
        assertEquals(perListener("b"), log);
    }

    @Test
    public void throwingListenerIsLoggedOncePerClass() {
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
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
        };
        Logger logger = FlashlightLoggerInfo.getLogger();
        logger.addHandler(handler);
        try {
            listen(new LoggedThrows());
            fireAll(kinds());
            fireAll(kinds());
            fireAll(kinds());
        } finally {
            logger.removeHandler(handler);
        }
        long logged = records.stream()
                .filter(r -> r.getThrown() instanceof IllegalStateException
                        && "dispatch-test-logged".equals(r.getThrown().getMessage()))
                .count();
        assertEquals(1, logged);
    }

    @Test
    public void noListenerIsNoOp() {
        fireAll(kinds());
        assertTrue(log.isEmpty());
    }

    @Test
    public void disabledListenerReceivesNothing() {
        for (ProbeClientMethodHandle handle : ProbeDispatchers.bindListener(new Recorder("a", log))) {
            handle.enable();
            handle.disable();
        }
        fireAll(kinds());
        assertTrue(log.isEmpty());
    }

    @Test
    public void singleProbeInterfaceReachesItsListener() {
        listen(new Single() {
            @Override
            public void ping(int n) {
                log.add("ping " + n);
            }
        });
        ProbeDispatchers.get(Single.class).ping(3);
        assertEquals(Arrays.asList("ping 3"), log);
    }

    @Test
    public void listenerOfTwoProvidersReceivesEachProbeOncePerEvent() {
        listen(new PingAndTick(log));

        ProbeDispatchers.get(Single.class).ping(1);
        ProbeDispatchers.get(Tick.class).tick(2);
        ProbeDispatchers.get(Single.class).ping(3);

        assertEquals(Arrays.asList("ping 1", "tick 2", "ping 3"), log);
    }

    /** Java gives the class one body for a method both interfaces declare: it runs for the events of both. */
    @Test
    public void sharedMethodOfTwoProvidersRunsTheOneBodyForEachProvider() {
        listen(new SingleAndTwin(log));

        ProbeDispatchers.get(Single.class).ping(1);
        ProbeDispatchers.get(Twin.class).ping(2);

        assertEquals(Arrays.asList("ping 1", "ping 2"), log);
    }

    @Test
    public void referenceTypeProbesReachTheirOverloadThroughTheDispatch() {
        listen(new ReferenceRecorder(log));
        ReferenceKinds dispatch = ProbeDispatchers.get(ReferenceKinds.class);
        ThreadPoolInfo pool = () -> "p1";

        dispatch.a(pool);
        dispatch.a(new IllegalStateException("t"));
        dispatch.a("s");
        dispatch.b(pool, 7L);

        assertEquals(Arrays.asList("byPool p1", "byThrowable t", "byString s", "poolAndId p1 7"), log);
    }

    private AllKinds kinds() {
        return ProbeDispatchers.get(AllKinds.class);
    }

    private void listen(Object listener) {
        for (ProbeClientMethodHandle handle : ProbeDispatchers.bindListener(listener)) {
            handle.enable();
            handles.add(handle);
        }
    }

    private static void fireAll(AllKinds dispatch) {
        dispatch.intProbe(7);
        dispatch.longProbe(8L);
        dispatch.stringProbe("nine");
        dispatch.boolProbe(true);
        dispatch.allTypes(1, 2L, "three", false);
    }

    /** The log of the five calls of {@link #fireAll} for each listener name, calls in order. */
    private static List<String> perListener(String... names) {
        List<String> expected = new ArrayList<>();
        for (String kind : KINDS) {
            for (String name : names) {
                expected.add(name + " " + kind);
            }
        }
        return expected;
    }

    public static class Recorder implements AllKinds {

        private final String name;
        private final List<String> log;

        Recorder(String name, List<String> log) {
            this.name = name;
            this.log = log;
        }

        @Override
        public void intProbe(int value) {
            record("intProbe " + value);
        }

        @Override
        public void longProbe(long value) {
            record("longProbe " + value);
        }

        @Override
        public void stringProbe(String value) {
            record("stringProbe " + value);
        }

        @Override
        public void boolProbe(boolean value) {
            record("boolProbe " + value);
        }

        @Override
        public void allTypes(int count, long amount, String text, boolean flag) {
            record("allTypes " + count + " " + amount + " " + text + " " + flag);
        }

        private void record(String text) {
            log.add(name + " " + text);
        }
    }

    public static class FirstThrows implements AllKinds {

        @Override
        public void intProbe(int value) {
            throw new IllegalStateException("dispatch-test-first");
        }

        @Override
        public void longProbe(long value) {
            throw new IllegalStateException("dispatch-test-first");
        }

        @Override
        public void stringProbe(String value) {
            throw new IllegalStateException("dispatch-test-first");
        }

        @Override
        public void boolProbe(boolean value) {
            throw new IllegalStateException("dispatch-test-first");
        }

        @Override
        public void allTypes(int count, long amount, String text, boolean flag) {
            throw new IllegalStateException("dispatch-test-first");
        }
    }

    public static class LoggedThrows implements AllKinds {

        @Override
        public void intProbe(int value) {
            throw new IllegalStateException("dispatch-test-logged");
        }

        @Override
        public void longProbe(long value) {
            throw new IllegalStateException("dispatch-test-logged");
        }

        @Override
        public void stringProbe(String value) {
            throw new IllegalStateException("dispatch-test-logged");
        }

        @Override
        public void boolProbe(boolean value) {
            throw new IllegalStateException("dispatch-test-logged");
        }

        @Override
        public void allTypes(int count, long amount, String text, boolean flag) {
            throw new IllegalStateException("dispatch-test-logged");
        }
    }

    public static class DepthRecorder implements Tick {

        private final List<Integer> depths;

        DepthRecorder(List<Integer> depths) {
            this.depths = depths;
        }

        @Override
        public void tick(int n) {
            depths.add(new Throwable().getStackTrace().length);
        }
    }

    public static class PingAndTick implements Single, Tick {

        private final List<String> log;

        PingAndTick(List<String> log) {
            this.log = log;
        }

        @Override
        public void ping(int n) {
            log.add("ping " + n);
        }

        @Override
        public void tick(int n) {
            log.add("tick " + n);
        }
    }

    public static class SingleAndTwin implements Single, Twin {

        private final List<String> log;

        SingleAndTwin(List<String> log) {
            this.log = log;
        }

        @Override
        public void ping(int n) {
            log.add("ping " + n);
        }
    }

    public static class ReferenceRecorder implements ReferenceKinds {

        private final List<String> log;

        ReferenceRecorder(List<String> log) {
            this.log = log;
        }

        @Override
        public void a(ThreadPoolInfo x) {
            log.add("byPool " + x.name());
        }

        @Override
        public void a(Throwable x) {
            log.add("byThrowable " + x.getMessage());
        }

        @Override
        public void a(String x) {
            log.add("byString " + x);
        }

        @Override
        public void b(ThreadPoolInfo pool, long id) {
            log.add("poolAndId " + pool.name() + " " + id);
        }
    }
}
