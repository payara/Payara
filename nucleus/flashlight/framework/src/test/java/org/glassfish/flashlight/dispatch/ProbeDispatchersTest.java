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

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.impl.dispatch.KeyedDispatch;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ProbeDispatchersTest {

    interface TestProvider {
        void event(String arg);
    }

    interface OtherProvider {
        void other();
    }

    /** Annotated interface without a dispatch class: not migrated. */
    @ProbeProvider
    interface AnnotatedOnlyProvider {
        void event();
    }

    /** Dispatch class by the convention, but the interface is not annotated: not migrated. */
    interface UnannotatedProvider {
        void event();
    }

    static class UnannotatedProvider_Dispatch {
    }

    /** An annotated class is not an interface: not migrated, even with a dispatch class. */
    @ProbeProvider
    static class AnnotatedClassProvider {
    }

    static class AnnotatedClassProvider_Dispatch {
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "dispatchers", probeProviderName = "convention")
    interface ConventionProvider {
        @Probe(name = "event")
        void event();
    }

    /** Found by the naming convention. */
    static final class ConventionProvider_Dispatch extends AbstractProbeDispatch<ConventionProvider>
            implements ConventionProvider {

        ConventionProvider_Dispatch() {
        }

        @Override
        protected ConventionProvider pair(ConventionProvider first, ConventionProvider rest) {
            return new Pair(first, rest);
        }

        @Override
        public void event() {
            ConventionProvider t = target();
            if (t != null) {
                try { t.event(); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements ConventionProvider {

            private final ConventionProvider first;
            private final ConventionProvider rest;

            Pair(ConventionProvider first, ConventionProvider rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void event() {
                try { first.event(); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.event(); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    interface WrongTypeProvider {
        void event();
    }

    /** Extends the base class, but does not implement the interface. */
    static final class WrongTypeProvider_Dispatch extends AbstractProbeDispatch<WrongTypeProvider> {

        @Override
        protected WrongTypeProvider pair(WrongTypeProvider first, WrongTypeProvider rest) {
            return null;
        }
    }

    interface NotBase {
        void event();
    }

    /** Implements the interface, but does not extend the base class. */
    static final class NotBase_Dispatch implements NotBase {

        @Override
        public void event() {
        }
    }

    interface ConcurrentProvider {
        void event();
    }

    static final class ConcurrentProvider_Dispatch extends AbstractProbeDispatch<ConcurrentProvider>
            implements ConcurrentProvider {

        ConcurrentProvider_Dispatch() {
        }

        @Override
        protected ConcurrentProvider pair(ConcurrentProvider first, ConcurrentProvider rest) {
            return new Pair(first, rest);
        }

        @Override
        public void event() {
            ConcurrentProvider t = target();
            if (t != null) {
                try { t.event(); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements ConcurrentProvider {

            private final ConcurrentProvider first;
            private final ConcurrentProvider rest;

            Pair(ConcurrentProvider first, ConcurrentProvider rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void event() {
                try { first.event(); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.event(); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "keyed", probeProviderName = "p")
    interface KeyedProvider {
        @Probe(name = "hit")
        void hit(@ProbeParam("n") int n);
    }

    /** Hand-written like the generated dispatch class. */
    static final class KeyedProvider_Dispatch extends AbstractProbeDispatch<KeyedProvider> implements KeyedProvider {

        KeyedProvider_Dispatch() {
        }

        @Override
        protected KeyedProvider pair(KeyedProvider first, KeyedProvider rest) {
            return new Pair(first, rest);
        }

        @Override
        public void hit(int n) {
            KeyedProvider t = target();
            if (t != null) {
                try { t.hit(n); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements KeyedProvider {

            private final KeyedProvider first;
            private final KeyedProvider rest;

            Pair(KeyedProvider first, KeyedProvider rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void hit(int n) {
                try { first.hit(n); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.hit(n); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    /** Records "name:n" into a shared list. */
    static final class KeyedRecorder implements KeyedProvider {

        private final String name;
        private final List<String> log;

        KeyedRecorder(String name, List<String> log) {
            this.name = name;
            this.log = log;
        }

        @Override
        public void hit(int n) {
            log.add(name + ":" + n);
        }
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "keyed", probeProviderName = "late")
    interface LateKeyed {
        @Probe(name = "tick")
        void tick();
    }

    static final class LateKeyed_Dispatch extends AbstractProbeDispatch<LateKeyed> implements LateKeyed {

        LateKeyed_Dispatch() {
        }

        @Override
        protected LateKeyed pair(LateKeyed first, LateKeyed rest) {
            return new Pair(first, rest);
        }

        @Override
        public void tick() {
            LateKeyed t = target();
            if (t != null) {
                try { t.tick(); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements LateKeyed {

            private final LateKeyed first;
            private final LateKeyed rest;

            Pair(LateKeyed first, LateKeyed rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void tick() {
                try { first.tick(); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.tick(); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    @Test
    public void keyedDispatcherForwardsToTheUnkeyedFirst() {
        List<String> log = new ArrayList<>();
        List<ProbeClientMethodHandle> unkeyed = ProbeDispatchers.bindListener(new KeyedRecorder("U", log));
        List<ProbeClientMethodHandle> keyed = KeyedDispatch.bindListener(new KeyedRecorder("K", log), "k");
        try {
            unkeyed.forEach(ProbeClientMethodHandle::enable);
            keyed.forEach(ProbeClientMethodHandle::enable);

            ProbeDispatchers.getKeyed(KeyedProvider.class, "k").hit(1);
            assertEquals(List.of("U:1", "K:1"), log);

            log.clear();
            ProbeDispatchers.get(KeyedProvider.class).hit(2);
            assertEquals(List.of("U:2"), log);
        } finally {
            unkeyed.forEach(ProbeClientMethodHandle::disable);
            keyed.forEach(ProbeClientMethodHandle::disable);
        }
    }

    @Test
    public void twoKeysAreIsolated() {
        List<String> log = new ArrayList<>();
        List<ProbeClientMethodHandle> unkeyed = ProbeDispatchers.bindListener(new KeyedRecorder("U", log));
        List<ProbeClientMethodHandle> k1 = KeyedDispatch.bindListener(new KeyedRecorder("K1", log), "k1");
        List<ProbeClientMethodHandle> k2 = KeyedDispatch.bindListener(new KeyedRecorder("K2", log), "k2");
        try {
            unkeyed.forEach(ProbeClientMethodHandle::enable);
            k1.forEach(ProbeClientMethodHandle::enable);
            k2.forEach(ProbeClientMethodHandle::enable);

            ProbeDispatchers.getKeyed(KeyedProvider.class, "k1").hit(1);
            assertEquals(List.of("U:1", "K1:1"), log);

            log.clear();
            ProbeDispatchers.getKeyed(KeyedProvider.class, "k2").hit(2);
            assertEquals(List.of("U:2", "K2:2"), log);

            assertNotSame(ProbeDispatchers.getKeyed(KeyedProvider.class, "k1"),
                    ProbeDispatchers.getKeyed(KeyedProvider.class, "k2"));
            assertSame(ProbeDispatchers.getKeyed(KeyedProvider.class, "k1"),
                    ProbeDispatchers.getKeyed(KeyedProvider.class, "k1"));
        } finally {
            unkeyed.forEach(ProbeClientMethodHandle::disable);
            k1.forEach(ProbeClientMethodHandle::disable);
            k2.forEach(ProbeClientMethodHandle::disable);
        }
    }

    @Test
    public void releaseDropsTheKeyedDispatcherAndItsListeners() {
        List<String> log = new ArrayList<>();
        List<ProbeClientMethodHandle> unkeyed = ProbeDispatchers.bindListener(new KeyedRecorder("U", log));
        List<ProbeClientMethodHandle> keyed = KeyedDispatch.bindListener(new KeyedRecorder("K", log), "release");
        KeyedProvider d = ProbeDispatchers.getKeyed(KeyedProvider.class, "release");
        try {
            unkeyed.forEach(ProbeClientMethodHandle::enable);
            keyed.forEach(ProbeClientMethodHandle::enable);
            d.hit(1);
            assertEquals(List.of("U:1", "K:1"), log);

            KeyedDispatch.release(d);
            log.clear();
            d.hit(2);
            assertTrue("a released dispatcher fires nothing, not even the unkeyed parent", log.isEmpty());
            assertNotSame(d, ProbeDispatchers.getKeyed(KeyedProvider.class, "release"));

            keyed.forEach(ProbeClientMethodHandle::disable);
            keyed.forEach(ProbeClientMethodHandle::enable);
            log.clear();
            d.hit(3);
            assertTrue("a released dispatcher fires nothing, its re-enabled listeners included", log.isEmpty());
            keyed.forEach(ProbeClientMethodHandle::disable);
        } finally {
            unkeyed.forEach(ProbeClientMethodHandle::disable);
            keyed.forEach(ProbeClientMethodHandle::disable);
        }
    }

    @Test
    public void lateReleaseOfAnOldInstanceKeepsTheNewOne() {
        KeyedProvider d1 = ProbeDispatchers.getKeyed(KeyedProvider.class, "late-release");
        KeyedDispatch.release(d1);
        KeyedProvider d2 = ProbeDispatchers.getKeyed(KeyedProvider.class, "late-release");
        KeyedDispatch.release(d1);
        assertSame(d2, ProbeDispatchers.getKeyed(KeyedProvider.class, "late-release"));
        KeyedDispatch.release(d2);
    }

    @Test
    public void releaseOfAnUnkeyedOrUnknownObjectIsANoOp() {
        List<String> log = new ArrayList<>();
        List<ProbeClientMethodHandle> unkeyed = ProbeDispatchers.bindListener(new KeyedRecorder("U", log));
        try {
            unkeyed.forEach(ProbeClientMethodHandle::enable);
            KeyedDispatch.release(ProbeDispatchers.get(KeyedProvider.class));
            ProbeDispatchers.get(KeyedProvider.class).hit(3);
            assertEquals(List.of("U:3"), log);

            KeyedDispatch.release(new Object());
            KeyedProvider d = ProbeDispatchers.getKeyed(KeyedProvider.class, "twice");
            KeyedDispatch.release(d);
            KeyedDispatch.release(d);
        } finally {
            unkeyed.forEach(ProbeClientMethodHandle::disable);
        }
    }

    @Test
    public void registrationForAKeyBeforeTheProviderExistsStillWorks() {
        int[] calls = new int[1];
        LateKeyed listener = () -> calls[0]++;
        List<ProbeClientMethodHandle> handles = KeyedDispatch.bindListener(listener, "k");
        handles.forEach(ProbeClientMethodHandle::enable);
        try {
            ProbeDispatchers.getKeyed(LateKeyed.class, "k").tick();
            assertEquals(1, calls[0]);
        } finally {
            handles.forEach(ProbeClientMethodHandle::disable);
        }
    }

    @Test
    public void getWithoutDispatchClassThrows() {
        try {
            ProbeDispatchers.get(TestProvider.class);
            fail("expected IllegalStateException");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(TestProvider.class.getName() + "_Dispatch"));
        }
    }

    @Test
    public void getInstantiatesTheDispatchClassByConvention() {
        Object dispatcher = ProbeDispatchers.get(ConventionProvider.class);
        assertSame(dispatcher, ProbeDispatchers.get(ConventionProvider.class));
        int[] calls = new int[1];
        ConventionProvider listener = () -> calls[0]++;
        List<ProbeClientMethodHandle> handles = ProbeDispatchers.bindListener(listener);
        handles.get(0).enable();
        try {
            ProbeDispatchers.get(ConventionProvider.class).event();
            assertEquals(1, calls[0]);
        } finally {
            handles.get(0).disable();
        }
    }

    @Test
    public void conventionClassThatDoesNotImplementTheInterfaceIsRejected() {
        try {
            ProbeDispatchers.get(WrongTypeProvider.class);
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("WrongTypeProvider_Dispatch"));
        }
    }

    @Test
    public void conventionClassThatDoesNotExtendTheBaseIsRejected() {
        try {
            ProbeDispatchers.get(NotBase.class);
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(AbstractProbeDispatch.class.getName()));
        }
    }

    @Test
    public void sameInstanceForTheSameInterface() {
        assertSame(ProbeDispatchers.get(ConventionProvider.class), ProbeDispatchers.get(ConventionProvider.class));
    }

    @Test
    public void plainInterfaceAndClassesAreNotMigrated() {
        assertFalse(ProbeDispatchers.isMigrated(TestProvider.class));
        assertFalse(ProbeDispatchers.isMigrated(OtherProvider.class));
        assertFalse(ProbeDispatchers.isMigrated(AnnotatedOnlyProvider.class));
        assertFalse(ProbeDispatchers.isMigrated(UnannotatedProvider.class));
        assertFalse(ProbeDispatchers.isMigrated(AnnotatedClassProvider.class));
        assertFalse(ProbeDispatchers.isMigrated(String.class));
        assertFalse(ProbeDispatchers.isMigrated(ProbeDispatchersTest.class));
        assertFalse(ProbeDispatchers.isMigrated(null));
    }

    @Test
    public void nullArgumentsThrowNullPointerException() {
        try {
            ProbeDispatchers.get(null);
            fail("expected NullPointerException");
        } catch (NullPointerException expected) {
            // expected
        }
        try {
            ProbeDispatchers.bindListener(null);
            fail("expected NullPointerException");
        } catch (NullPointerException expected) {
            // expected
        }
        assertFalse(ProbeDispatchers.isMigrated(null));
    }

    @Test
    public void concurrentGetReturnsOneInstance() throws Exception {
        int threads = 8;
        ConcurrentProvider_Dispatch[] results = new ConcurrentProvider_Dispatch[threads];
        Thread[] ts = new Thread[threads];
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            ts[i] = new Thread(() -> {
                try {
                    start.await();
                    results[idx] = (ConcurrentProvider_Dispatch) ProbeDispatchers.get(ConcurrentProvider.class);
                } catch (Throwable e) {
                    failures.add(e);
                }
            });
            ts[i].start();
        }
        start.countDown();
        for (Thread t : ts) {
            t.join(5000);
            assertFalse(t.isAlive());
        }
        assertTrue(failures.toString(), failures.isEmpty());
        for (ConcurrentProvider_Dispatch r : results) {
            assertNotNull(r);
            assertSame(results[0], r);
        }
    }
}
