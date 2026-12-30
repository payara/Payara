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

package org.glassfish.flashlight.impl.client;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;
import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.AbstractClientBridge;
import org.glassfish.flashlight.dispatch.AbstractProbeDispatch;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.provider.FlashlightProbeProviderFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Mediator routes and the guard of the provider factory, with a hand-written migrated
 * provider (dispatcher and client bridge like the generated ones). The mediator and the factory
 * are plain objects here: no HK2 is needed.
 */
public class RegisterListenerRoutesTest {

    @ProbeProvider(moduleProviderName = "test", moduleName = "mediator", probeProviderName = "provider")
    public interface Provider {
        @Probe(name = "first")
        void firstEvent(@ProbeParam("name") String name, @ProbeParam("count") int count);

        @Probe
        void second(@ProbeParam("size") long size);
    }

    /** Hand-written like the generated dispatch class. */
    static final class Provider_Dispatch extends AbstractProbeDispatch<Provider> implements Provider {

        Provider_Dispatch() {
        }

        @Override
        protected Provider pair(Provider first, Provider rest) {
            return new Pair(first, rest);
        }

        @Override
        public void firstEvent(String name, int count) {
            Provider t = target();
            if (t != null) {
                try { t.firstEvent(name, count); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        @Override
        public void second(long size) {
            Provider t = target();
            if (t != null) {
                try { t.second(size); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements Provider {

            private final Provider first;
            private final Provider rest;

            Pair(Provider first, Provider rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void firstEvent(String name, int count) {
                try { first.firstEvent(name, count); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.firstEvent(name, count); } catch (Throwable e) { listenerFailed(rest, e); }
            }

            @Override
            public void second(long size) {
                try { first.second(size); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.second(size); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    /** Hand-written like the generated bridge: index = catalog order. */
    static final class Provider_ClientBridge extends AbstractClientBridge implements Provider {

        private final MethodHandle h0;
        private final MethodHandle h1;

        Provider_ClientBridge(Object client, MethodHandle[] handles) {
            super(client);
            h0 = handles[0];
            h1 = handles[1];
        }

        @Override
        protected boolean gate() {
            return true;
        }

        @Override
        public void firstEvent(String name, int count) {
            MethodHandle h = h0;
            if (h != null && gate()) {
                try { h.invokeExact(name, count); } catch (Throwable t) { failed(t); }
            }
        }

        @Override
        public void second(long size) {
            MethodHandle h = h1;
            if (h != null && gate()) {
                try { h.invokeExact(size); } catch (Throwable t) { failed(t); }
            }
        }
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "mediator", probeProviderName = "faulty")
    public interface Faulty {
        @Probe(name = "ping")
        void ping();
    }

    /** Its pair() fails, so a second listener cannot be added. */
    static final class Faulty_Dispatch extends AbstractProbeDispatch<Faulty> implements Faulty {

        Faulty_Dispatch() {
        }

        @Override
        protected Faulty pair(Faulty first, Faulty rest) {
            throw new IllegalStateException("pair failed");
        }

        @Override
        public void ping() {
            Faulty t = target();
            if (t != null) {
                try { t.ping(); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "mediator", probeProviderName = "cold")
    public interface Cold {
        @Probe(name = "tick")
        void tick();
    }

    /** Hand-written like the generated dispatch class. */
    static final class Cold_Dispatch extends AbstractProbeDispatch<Cold> implements Cold {

        Cold_Dispatch() {
        }

        @Override
        protected Cold pair(Cold first, Cold rest) {
            return new Pair(first, rest);
        }

        @Override
        public void tick() {
            Cold t = target();
            if (t != null) {
                try { t.tick(); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements Cold {

            private final Cold first;
            private final Cold rest;

            Pair(Cold first, Cold rest) {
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

    /** Hand-written like the generated bridge. */
    static final class Cold_ClientBridge extends AbstractClientBridge implements Cold {

        private final MethodHandle h0;

        Cold_ClientBridge(Object client, MethodHandle[] handles) {
            super(client);
            h0 = handles[0];
        }

        @Override
        protected boolean gate() {
            return true;
        }

        @Override
        public void tick() {
            MethodHandle h = h0;
            if (h != null && gate()) {
                try { h.invokeExact(); } catch (Throwable t) { failed(t); }
            }
        }
    }

    public static class ColdClient {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:mediator:cold:tick")
        public void onTick() {
            calls.add("tick");
        }
    }

    public static class Client {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:mediator:provider:first")
        public void onFirst(@ProbeParam("count") int count, @ProbeParam("name") String name) {
            calls.add("first:" + name + ":" + count);
        }

        @ProbeListener("test:mediator:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }
    }

    public static class OnlySecond {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:mediator:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }
    }

    public static class WithUnknownProbe extends Client {
        @ProbeListener("test:mediator:provider:nothing")
        public void onNothing() {
        }
    }

    public static class WithUnknownProbeToo extends WithUnknownProbe {
        @ProbeListener("test:mediator:provider:also")
        public void onAlso() {
        }
    }

    public static class WithWrongSignature extends Client {
        @ProbeListener("test:mediator:provider:second")
        public void wrong(@ProbeParam("size") long size, @ProbeParam("extra") long extra) {
        }
    }

    public static class Direct implements Provider {
        public final List<String> calls = new ArrayList<>();

        @Override
        public void firstEvent(String name, int count) {
            calls.add("first:" + name + ":" + count);
        }

        @Override
        public void second(long size) {
            calls.add("second:" + size);
        }
    }

    public static class DirectWithAnnotations extends Direct {
        public final List<String> annotated = new ArrayList<>();

        @ProbeListener("test:mediator:provider:first")
        public void onFirst(@ProbeParam("name") String name, @ProbeParam("count") int count) {
            annotated.add("first");
        }

        @ProbeListener("test:mediator:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            annotated.add("second");
        }
    }

    public static class DirectSubclass extends DirectWithAnnotations {
    }

    public static class DirectWithAnnotatedOverride extends Direct {
        @ProbeListener("test:mediator:provider:second")
        @Override
        public void second(long size) {
            calls.add("annotated second:" + size);
        }
    }

    public static class DirectWithMismatchedAnnotation extends Direct {
        public final List<String> annotated = new ArrayList<>();

        @ProbeListener("test:mediator:provider:second")
        public void onSecond(@ProbeParam("size") String size) {
            annotated.add("second");
        }
    }

    public static class DirectWithMisspelledProbe extends Direct {
        @ProbeListener("test:mediator:provider:secnod")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("misspelled:" + size);
        }
    }

    /** Direct route for Faulty, bridge route for a probe of Provider, which it does not implement. */
    public static class DirectAndBridged implements Faulty {
        public final List<String> calls = new ArrayList<>();

        @Override
        public void ping() {
            calls.add("ping");
        }

        @ProbeListener("test:mediator:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }
    }

    public static class FaultyOnly implements Faulty {
        public int pings;

        @Override
        public void ping() {
            pings++;
        }
    }

    public static class Both implements Provider, Faulty {
        public final List<String> calls = new ArrayList<>();

        @Override
        public void firstEvent(String name, int count) {
            calls.add("first:" + name + ":" + count);
        }

        @Override
        public void second(long size) {
            calls.add("second:" + size);
        }

        @Override
        public void ping() {
            calls.add("ping");
        }
    }

    private final FlashlightProbeClientMediator mediator = new FlashlightProbeClientMediator();

    private final List<ProbeClientMethodHandle> registered = new ArrayList<>();

    private Provider_Dispatch dispatcher() {
        return (Provider_Dispatch) ProbeDispatchers.get(Provider.class);
    }

    private static void fire(Provider provider) {
        provider.firstEvent("a", 1);
        provider.second(2L);
    }

    private Collection<ProbeClientMethodHandle> register(Object listener) {
        Collection<ProbeClientMethodHandle> handles = mediator.registerListener(listener);
        registered.addAll(handles);
        return handles;
    }

    /** The manifest processing of the real server asks isMigrated first, which builds the catalog. */
    @Before
    public void catalogIsKnown() {
        assertTrue(ProbeDispatchers.isMigrated(Provider.class));
    }

    @After
    public void disableAll() {
        registered.forEach(ProbeClientMethodHandle::disable);
        registered.clear();
    }

    @Test
    public void clientBridgeReceivesEventsWhileEnabled() {
        Client client = new Client();

        Collection<ProbeClientMethodHandle> handles = register(client);

        ProbeClientMethodHandle handle = handles.iterator().next();
        assertTrue(handle.isEnabled());
        fire(dispatcher());
        assertEquals(List.of("first:a:1", "second:2"), client.calls);

        handle.disable();
        assertFalse(handle.isEnabled());
        fire(dispatcher());
        assertEquals(List.of("first:a:1", "second:2"), client.calls);

        handle.enable();
        fire(dispatcher());
        assertEquals(List.of("first:a:1", "second:2", "first:a:1", "second:2"), client.calls);
    }

    @Test
    public void clientWithOneListenerMethodReceivesOnlyItsProbe() {
        OnlySecond client = new OnlySecond();

        register(client);

        fire(dispatcher());
        assertEquals(List.of("second:2"), client.calls);
    }

    @Test
    public void directImplementationGetsExactlyOneCallPerFire() {
        Direct direct = new Direct();

        Collection<ProbeClientMethodHandle> handles = register(direct);

        fire(dispatcher());
        assertEquals(List.of("first:a:1", "second:2"), direct.calls);

        handles.iterator().next().disable();
        fire(dispatcher());
        assertEquals(2, direct.calls.size());
    }

    @Test
    public void annotatedMethodsOfDirectListenerAreSkippedWithOneWarningPerClass() {
        final List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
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
            DirectWithAnnotations first = new DirectWithAnnotations();
            register(first);
            DirectWithAnnotations second = new DirectWithAnnotations();
            register(second);
            register(new DirectSubclass());

            fire(dispatcher());
            assertEquals(List.of("first:a:1", "second:2"), first.calls);
            assertTrue("the annotated methods are not called", first.annotated.isEmpty());
            assertTrue(second.annotated.isEmpty());

            long skippedWarnings = records.stream()
                    .filter(r -> FlashlightLoggerInfo.LISTENER_METHODS_SKIPPED.equals(r.getMessage()))
                    .count();
            assertEquals("DirectWithAnnotations once, its subclass once", 2, skippedWarnings);
            LogRecord record = records.get(0);
            assertEquals(DirectWithAnnotations.class.getName(), record.getParameters()[0]);
            assertEquals(Provider.class.getName(), record.getParameters()[1]);
            String methods = (String) record.getParameters()[2];
            assertTrue(methods, methods.contains("onFirst") && methods.contains("onSecond"));
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    public void unknownProbeFailsAllOrNothing() {
        Client control = new Client();
        register(control);
        WithUnknownProbe client = new WithUnknownProbe();
        try {
            mediator.registerListener(client);
            fail("unknown probe");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("Probe is not"));
            assertTrue(e.getMessage(), e.getMessage().endsWith("test:mediator:provider:nothing"));
        }
        fire(dispatcher());
        assertTrue(client.calls.isEmpty());
        assertEquals("a listener that is already registered keeps receiving the probes",
                List.of("first:a:1", "second:2"), control.calls);
    }

    @Test
    public void signatureMismatchFailsAllOrNothing() {
        WithWrongSignature client = new WithWrongSignature();
        try {
            mediator.registerListener(client);
            fail("signature");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("The listener and probe methods do not match"));
        }
        fire(dispatcher());
        assertTrue(client.calls.isEmpty());
    }

    @Test
    public void keyedRegistrationOfMigratedProbesBindsToTheKeyedDispatcher() throws Exception {
        Client client = new Client();
        Collection<ProbeClientMethodHandle> handles = mediator.registerListener(client, "key");
        registered.addAll(handles);

        Provider keyed = new FlashlightProbeProviderFactory().getProbeProvider(Provider.class, "key");
        fire(dispatcher());
        assertTrue("the unkeyed dispatcher does not reach the keyed listener", client.calls.isEmpty());
        fire(keyed);
        assertEquals(List.of("first:a:1", "second:2"), client.calls);
    }

    @Test
    public void unregisterProbeProviderReleasesTheKeyedDispatcherOnly() throws Exception {
        FlashlightProbeProviderFactory factory = new FlashlightProbeProviderFactory();
        Client keyedClient = new Client();
        registered.addAll(mediator.registerListener(keyedClient, "key"));
        Client unkeyedClient = new Client();
        register(unkeyedClient);
        Provider keyed = factory.getProbeProvider(Provider.class, "key");
        Provider unkeyed = factory.getProbeProvider(Provider.class);

        factory.unregisterProbeProvider(keyed);
        fire(keyed);
        assertTrue("the released dispatcher delivers nothing", keyedClient.calls.isEmpty());

        factory.unregisterProbeProvider(unkeyed);
        fire(unkeyed);
        assertEquals(List.of("first:a:1", "second:2"), unkeyedClient.calls);
    }

    @Test
    public void bridgeClientIsRefusedUntilItsInterfaceIsSeen() {
        ColdClient client = new ColdClient();
        try {
            mediator.registerListener(client);
            fail("the probe is not known yet");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("Probe is not yet registered"));
        }
        assertTrue(ProbeDispatchers.isMigrated(Cold.class));
        register(client);
        ProbeDispatchers.get(Cold.class).tick();
        assertEquals(List.of("tick"), client.calls);
    }

    private static Handler recordWarnings(final List<LogRecord> records) {
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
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
        FlashlightLoggerInfo.getLogger().addHandler(handler);
        return handler;
    }

    @Test
    public void listenerOfAProbeWithoutGeneratedProviderLogsOneWarningPerClass() {
        List<LogRecord> records = new ArrayList<>();
        Handler handler = recordWarnings(records);
        try {
            for (int i = 0; i < 3; i++) {
                try {
                    mediator.registerListener(new WithUnknownProbe());
                    fail("the probe has no generated provider");
                } catch (RuntimeException e) {
                    assertTrue(e.getMessage(), e.getMessage().endsWith("test:mediator:provider:nothing"));
                }
            }
            try {
                mediator.registerListener(new WithUnknownProbeToo());
                fail("the probe has no generated provider");
            } catch (RuntimeException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().startsWith("Probe is not"));
            }
            try {
                mediator.registerListener(new WithUnknownProbe(), "key");
                fail("keyed too");
            } catch (RuntimeException expected) {
                // the warning is per class, not per route
            }

            assertEquals(records.toString(), 2, records.size());
            for (LogRecord record : records) {
                assertEquals(FlashlightLoggerInfo.LISTENER_PROBES_NOT_SERVED, record.getMessage());
                assertEquals(Level.WARNING, record.getLevel());
            }
            assertEquals(WithUnknownProbe.class.getName(), records.get(0).getParameters()[0]);
            assertEquals("test:mediator:provider:nothing", records.get(0).getParameters()[1]);
            assertEquals(WithUnknownProbeToo.class.getName(), records.get(1).getParameters()[0]);
            assertEquals("test:mediator:provider:also, test:mediator:provider:nothing", records.get(1).getParameters()[1]);
        } finally {
            FlashlightLoggerInfo.getLogger().removeHandler(handler);
        }
    }

    @Test
    public void listenerOfServedProbesLogsNoWarning() {
        List<LogRecord> records = new ArrayList<>();
        Handler handler = recordWarnings(records);
        try {
            register(new Client());
            register(new Direct());
            assertTrue(records.toString(), records.isEmpty());
        } finally {
            FlashlightLoggerInfo.getLogger().removeHandler(handler);
        }
    }

    public static class NoProvider {
        public void ping() {
        }
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "mediator", probeProviderName = "noprovider")
    public static class HandWrittenProvider {
        @Probe
        public void event() {
        }
    }

    @Test
    public void factoryRefusesAProviderWithoutGeneratedDispatcher() throws Exception {
        FlashlightProbeProviderFactory factory = new FlashlightProbeProviderFactory();
        for (Class<?> clazz : new Class<?>[] {HandWrittenProvider.class, NoProvider.class}) {
            try {
                factory.getProbeProvider(clazz);
                fail(clazz + " has no dispatcher");
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().startsWith(clazz.getName() + " is not a generated probe provider"));
                assertTrue(e.getMessage(), e.getMessage().contains(clazz.getName() + "_Dispatch"));
                assertTrue(e.getMessage(), e.getMessage().contains("interface"));
            }
        }
        try {
            factory.getProbeProvider(HandWrittenProvider.class, "key");
            fail("keyed too");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("not a generated probe provider"));
        }
    }

    @Test
    public void factoryReturnsDispatcherAndCreatesNoProbeForMigratedProvider() throws Exception {
        FlashlightProbeProviderFactory factory = new FlashlightProbeProviderFactory();

        Provider unkeyed = factory.getProbeProvider(Provider.class);

        assertSame(ProbeDispatchers.get(Provider.class), unkeyed);
        Provider keyed = factory.getProbeProvider(Provider.class, "key");
        assertSame(keyed, factory.getProbeProvider(Provider.class, "key"));
        assertNotSame(unkeyed, keyed);
        assertSame(unkeyed, factory.getProbeProvider("test", "mediator", "provider", Provider.class));
    }

    @Test
    public void duplicateRegistrationOfADirectListenerIsIgnored() {
        Direct d = new Direct();
        Collection<ProbeClientMethodHandle> c1 = register(d);
        Collection<ProbeClientMethodHandle> c2 = register(d);

        fire(dispatcher());
        assertEquals(2, d.calls.size());

        c2.forEach(ProbeClientMethodHandle::disable);
        fire(dispatcher());
        assertEquals("the first registration still delivers", 4, d.calls.size());

        c1.forEach(ProbeClientMethodHandle::disable);
        fire(dispatcher());
        assertEquals(4, d.calls.size());
    }

    @Test
    public void duplicateRegistrationOfABridgedClientIsIgnored() {
        Client client = new Client();
        Collection<ProbeClientMethodHandle> c1 = register(client);
        Collection<ProbeClientMethodHandle> c2 = register(client);

        fire(dispatcher());
        assertEquals("one entry per event, not two", 2, client.calls.size());

        c2.forEach(ProbeClientMethodHandle::disable);
        fire(dispatcher());
        assertEquals("the first registration still delivers", 4, client.calls.size());

        c1.forEach(ProbeClientMethodHandle::disable);
        fire(dispatcher());
        assertEquals(4, client.calls.size());
    }

    @Test
    public void rollbackDisablesEnabledHandlesWhenALaterEnableFails() {
        FaultyOnly once = new FaultyOnly();
        register(once);

        Both both = new Both();
        try {
            mediator.registerListener(both);
            fail("expected the pair failure");
        } catch (IllegalStateException expected) {
            assertEquals("pair failed", expected.getMessage());
        }

        fire(dispatcher());
        assertTrue("the Provider handle was rolled back", both.calls.isEmpty());
        ProbeDispatchers.get(Faulty.class).ping();
        assertEquals("the failed publish left the dispatcher unchanged", 1, once.pings);
    }

    @Test
    public void annotatedOverrideOfADirectListenerIsCalledOncePerFire() {
        DirectWithAnnotatedOverride direct = new DirectWithAnnotatedOverride();
        register(direct);

        fire(dispatcher());

        assertEquals(List.of("first:a:1", "annotated second:2"), direct.calls);
    }

    /**
     * The annotation names a probe of the implemented interface with a parameter type the probe does not have. The
     * runtime skips it with the warning and does not reject the registration: rejecting it at build time is the job
     * of the dispatch generator, which this module does not run.
     */
    @Test
    public void mismatchedAnnotationOfADirectListenerIsSkippedWithOneWarning() {
        List<LogRecord> records = new ArrayList<>();
        Handler handler = recordWarnings(records);
        try {
            DirectWithMismatchedAnnotation direct = new DirectWithMismatchedAnnotation();
            register(direct);
            register(new DirectWithMismatchedAnnotation());

            fire(dispatcher());

            assertEquals(List.of("first:a:1", "second:2"), direct.calls);
            assertTrue("the annotated method is not called", direct.annotated.isEmpty());
            List<LogRecord> skipped = records.stream()
                    .filter(r -> FlashlightLoggerInfo.LISTENER_METHODS_SKIPPED.equals(r.getMessage()))
                    .collect(Collectors.toList());
            assertEquals("one warning for the class", 1, skipped.size());
            assertEquals(DirectWithMismatchedAnnotation.class.getName(), skipped.get(0).getParameters()[0]);
            assertEquals("onSecond", skipped.get(0).getParameters()[2]);
        } finally {
            FlashlightLoggerInfo.getLogger().removeHandler(handler);
        }
    }

    /** Current behaviour, an open question for the owner: a misspelled probe name also loses the direct route. */
    @Test
    public void misspelledProbeOfAnImplementedProviderRefusesTheWholeRegistration() {
        DirectWithMisspelledProbe direct = new DirectWithMisspelledProbe();
        try {
            mediator.registerListener(direct);
            fail("the misspelled probe is not served");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("Probe is not"));
            assertTrue(e.getMessage(), e.getMessage().endsWith("test:mediator:provider:secnod"));
        }

        fire(dispatcher());

        assertTrue("the direct route was not enabled either", direct.calls.isEmpty());
    }

    @Test
    public void directAndBridgedProbesOfOneListenerBothDeliverUntilTheHandlesAreDisabled() {
        DirectAndBridged listener = new DirectAndBridged();
        Collection<ProbeClientMethodHandle> handles = register(listener);
        Faulty faulty = ProbeDispatchers.get(Faulty.class);

        faulty.ping();
        dispatcher().second(2L);
        assertEquals(List.of("ping", "second:2"), listener.calls);

        handles.forEach(ProbeClientMethodHandle::disable);
        faulty.ping();
        dispatcher().second(3L);
        assertEquals(List.of("ping", "second:2"), listener.calls);
    }
}
