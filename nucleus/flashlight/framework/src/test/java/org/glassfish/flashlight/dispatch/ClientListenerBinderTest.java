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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ClientListenerBinderTest {

    @ProbeProvider(moduleProviderName = "test", moduleName = "binder", probeProviderName = "provider")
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

    @ProbeProvider(moduleProviderName = "test", moduleName = "binder", probeProviderName = "other")
    public interface Other {
        @Probe
        void other(@ProbeParam("value") String value);
    }

    static final class Other_Dispatch extends AbstractProbeDispatch<Other> implements Other {

        Other_Dispatch() {
        }

        @Override
        protected Other pair(Other first, Other rest) {
            return new Pair(first, rest);
        }

        @Override
        public void other(String value) {
            Other t = target();
            if (t != null) {
                try { t.other(value); } catch (Throwable e) { listenerFailed(t, e); }
            }
        }

        private static final class Pair implements Other {

            private final Other first;
            private final Other rest;

            Pair(Other first, Other rest) {
                this.first = first;
                this.rest = rest;
            }

            @Override
            public void other(String value) {
                try { first.other(value); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.other(value); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    static final class Other_ClientBridge extends AbstractClientBridge implements Other {

        private final MethodHandle h0;

        Other_ClientBridge(Object client, MethodHandle[] handles) {
            super(client);
            h0 = handles[0];
        }

        @Override
        protected boolean gate() {
            return true;
        }

        @Override
        public void other(String value) {
            MethodHandle h = h0;
            if (h != null && gate()) {
                try { h.invokeExact(value); } catch (Throwable t) { failed(t); }
            }
        }
    }

    @ProbeProvider(moduleProviderName = "test", moduleName = "binder", probeProviderName = "nobridge")
    public interface NoBridge {
        @Probe
        void event();
    }

    public static final class NoBridge_Dispatch {
    }

    public interface Plain {
        void event();
    }

    public static class Client {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:binder:provider:first")
        public void onFirst(@ProbeParam("count") int count, @ProbeParam("name") String name) {
            calls.add("first:" + name + ":" + count);
        }

        @ProbeListener("test:binder:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }

        public void notAListener(String x) {
            calls.add("wrong");
        }
    }

    public static class OnlySecond {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:binder:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }
    }

    public static class Unknown extends Client {
        @ProbeListener("test:binder:provider:nothing")
        public void onNothing() {
        }
    }

    public static class WrongCount extends Client {
        @ProbeListener("test:binder:provider:second")
        public void wrong(@ProbeParam("size") long size, @ProbeParam("extra") long extra) {
        }
    }

    public static class WrongCountOnly {
        @ProbeListener("test:binder:provider:first")
        public void onFirst(@ProbeParam("name") String name) {
        }
    }

    public static class WrongType {
        @ProbeListener("test:binder:provider:first")
        public void onFirst(@ProbeParam("name") String name, @ProbeParam("count") int count) {
        }

        @ProbeListener("test:binder:provider:second")
        public void onSecond(@ProbeParam("size") int size) {
        }
    }

    public static class WrongTypeAfterPermutation {
        @ProbeListener("test:binder:provider:first")
        public void onFirst(@ProbeParam("count") String name, @ProbeParam("name") int count) {
        }
    }

    public static class UnknownParamName {
        @ProbeListener("test:binder:provider:second")
        public void onSecond(@ProbeParam("$computed") long size) {
        }
    }

    public static class PartlyAnnotated {
        @ProbeListener("test:binder:provider:first")
        public void onFirst(@ProbeParam("name") String name, int count) {
        }
    }

    public static class Positional {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:binder:provider:first")
        public void onFirst(String name, int count) {
            calls.add("first:" + name + ":" + count);
        }
    }

    public static class Duplicate {
        @ProbeListener("test:binder:provider:second")
        public void one(@ProbeParam("size") long size) {
        }

        @ProbeListener("test:binder:provider:second")
        public void two(@ProbeParam("size") long size) {
        }
    }

    public static class ReturnsValue {
        @ProbeListener("test:binder:provider:second")
        public String onSecond(@ProbeParam("size") long size) {
            return "x";
        }
    }

    public static class Mixed {
        public final List<String> calls = new ArrayList<>();

        @ProbeListener("test:binder:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }

        @ProbeListener("test:binder:other:other")
        public void onOther(@ProbeParam("value") String value) {
            calls.add("other:" + value);
        }
    }

    /** Not a public class: the public lookup cannot reach the method. */
    static class Hidden {
        final List<String> calls = new ArrayList<>();

        @ProbeListener("test:binder:provider:second")
        public void onSecond(@ProbeParam("size") long size) {
            calls.add("second:" + size);
        }
    }

    static class Recording implements Provider {
        final List<String> calls = new ArrayList<>();

        @Override
        public void firstEvent(String name, int count) {
            calls.add("first:" + name + ":" + count);
        }

        @Override
        public void second(long size) {
            calls.add("second:" + size);
        }
    }

    private static Provider bridge(Object client) {
        return (Provider) ClientListenerBinder.newBridge(Provider.class, client,
                ClientListenerBinder.bind(Provider.class, client));
    }

    private static String failureOf(Class<?> providerInterface, Object client) {
        try {
            ClientListenerBinder.bind(providerInterface, client);
        } catch (RuntimeException e) {
            return e.getMessage();
        }
        fail("expected RuntimeException for " + client.getClass().getName());
        return null;
    }

    @Test
    public void catalogIsSortedAndUsesTheProbeStringFormat() {
        assertTrue(ProbeDispatchers.isMigrated(Provider.class));
        ProbeDescriptor first = ProbeDispatchers.resolve("test:binder:provider:first");
        ProbeDescriptor second = ProbeDispatchers.resolve("test:binder:provider:second");
        assertNotNull(first);
        assertNotNull(second);
        assertEquals("test:binder:provider:first", first.probeString());
        assertEquals("firstEvent", first.method().getName());
        assertEquals(Arrays.asList("name", "count"), first.paramNames());
        assertEquals(Arrays.asList("size"), second.paramNames());
        assertEquals(Arrays.asList(first, second), ProbeDispatchers.catalog(Provider.class));
        assertNull(ProbeDispatchers.resolve("test:binder:provider:nothing"));
        assertNull(ProbeDispatchers.resolve(null));
    }

    @Test
    public void bindDeliversInCatalogOrderWithPermutedParameters() {
        Client client = new Client();
        MethodHandle[] handles = ClientListenerBinder.bind(Provider.class, client);

        Provider bridge = (Provider) ClientListenerBinder.newBridge(Provider.class, client, handles);
        bridge.firstEvent("a", 3);
        bridge.second(7L);
        assertEquals(Arrays.asList("first:a:3", "second:7"), client.calls);
    }

    @Test
    public void probeWithoutListenerMethodIsSkipped() {
        OnlySecond client = new OnlySecond();
        MethodHandle[] handles = ClientListenerBinder.bind(Provider.class, client);
        Provider bridge = (Provider) ClientListenerBinder.newBridge(Provider.class, client, handles);
        bridge.firstEvent("ignored", 1);
        bridge.second(5L);
        assertEquals(Arrays.asList("second:5"), client.calls);
    }

    @Test
    public void unannotatedParametersAreMappedByPosition() {
        Positional client = new Positional();
        bridge(client).firstEvent("p", 2);
        assertEquals(Arrays.asList("first:p:2"), client.calls);
    }

    @Test
    public void methodOfANonPublicClassIsBoundThroughSetAccessible() {
        Hidden client = new Hidden();
        bridge(client).second(9L);
        assertEquals(Arrays.asList("second:9"), client.calls);
    }

    @Test
    public void probesOfAnotherInterfaceAreIgnoredAndBoundByThatInterface() {
        assertTrue(ProbeDispatchers.isMigrated(Other.class));
        Mixed client = new Mixed();
        Provider providerBridge = bridge(client);
        Other otherBridge = (Other) ClientListenerBinder.newBridge(Other.class, client,
                ClientListenerBinder.bind(Other.class, client));
        providerBridge.firstEvent("x", 1);
        providerBridge.second(4L);
        otherBridge.other("x");
        assertEquals(Arrays.asList("second:4", "other:x"), client.calls);
    }

    @Test
    public void wrongParameterCountThrowsWithoutAPartialResult() {
        String message = failureOf(Provider.class, new WrongCount());
        assertTrue(message, message.contains("do not match"));
        assertTrue(message, message.contains("The number of parameters don't match"));
        message = failureOf(Provider.class, new WrongCountOnly());
        assertTrue(message, message.contains("do not match"));
        assertTrue(message, message.contains("The number of parameters don't match"));
    }

    @Test
    public void wrongParameterTypeThrowsWithoutAPartialResult() {
        String message = failureOf(Provider.class, new WrongType());
        assertTrue(message, message.contains("do not match"));
        assertTrue(message, message.contains("The types of parameter"));
        assertTrue(message, message.contains("don't match"));
        message = failureOf(Provider.class, new WrongTypeAfterPermutation());
        assertTrue(message, message.contains("do not match"));
    }

    @Test
    public void returnTypeNameMappingAndDuplicatesAreRejected() {
        assertTrue(failureOf(Provider.class, new ReturnsValue()).contains("do not match"));
        String message = failureOf(Provider.class, new UnknownParamName());
        assertTrue(message, message.contains("do not match") && message.contains("$computed"));
        assertTrue(message, message.contains("the probe has no parameter named $computed"));
        assertTrue(message, message.contains("its parameters are [size]"));
        assertTrue(failureOf(Provider.class, new PartlyAnnotated()).contains("do not match"));
        message = failureOf(Provider.class, new Duplicate());
        assertTrue(message, message.contains("test:binder:provider:second"));
    }

    @Test
    public void bindOfAnInterfaceThatIsNotMigratedIsRejected() {
        try {
            ClientListenerBinder.bind(Plain.class, new Client());
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // not migrated
        }
    }

    @Test
    public void missingBridgeClassThrowsIllegalState() {
        assertTrue(ProbeDispatchers.isMigrated(NoBridge.class));
        try {
            ClientListenerBinder.newBridge(NoBridge.class, new Object(), new MethodHandle[1]);
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("NoBridge_ClientBridge"));
        }
    }

    @Test
    public void newBridgeRejectsHandlesOfTheWrongShape() {
        try {
            ClientListenerBinder.newBridge(Provider.class, new Object(), new MethodHandle[3]);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // wrong length
        }
        Client client = new Client();
        MethodHandle[] handles = ClientListenerBinder.bind(Provider.class, client);
        MethodHandle swapped = handles[0];
        handles[0] = handles[1];
        handles[1] = swapped;
        try {
            ClientListenerBinder.newBridge(Provider.class, client, handles);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // wrong type at an index
        }
    }

    @Test
    public void dispatchListenerHandleAddsAndRemovesTheListenerIdempotently() {
        Provider_Dispatch dispatcher = (Provider_Dispatch) ProbeDispatchers.get(Provider.class);
        Recording listener = new Recording();
        DispatchListenerHandle handle = new DispatchListenerHandle(dispatcher, listener);
        assertFalse(handle.isEnabled());
        dispatcher.second(1L);
        assertTrue(listener.calls.isEmpty());

        handle.enable();
        handle.enable();
        assertTrue(handle.isEnabled());
        dispatcher.second(2L);
        assertEquals(Arrays.asList("second:2"), listener.calls);

        handle.disable();
        handle.disable();
        assertFalse(handle.isEnabled());
        dispatcher.second(3L);
        assertEquals(Arrays.asList("second:2"), listener.calls);
    }

    @Test
    public void secondHandleOfTheSameInstanceIsIgnoredAndCannotStopTheFirst() {
        Provider_Dispatch dispatcher = (Provider_Dispatch) ProbeDispatchers.get(Provider.class);
        Recording listener = new Recording();
        DispatchListenerHandle h1 = new DispatchListenerHandle(dispatcher, listener);
        DispatchListenerHandle h2 = new DispatchListenerHandle(dispatcher, listener);
        h1.enable();
        h2.enable();
        try {
            dispatcher.second(1L);
            assertEquals(Arrays.asList("second:1"), listener.calls);
            assertTrue(h2.isEnabled());

            h2.disable();
            dispatcher.second(2L);
            assertEquals(Arrays.asList("second:1", "second:2"), listener.calls);

            h1.disable();
            dispatcher.second(3L);
            assertEquals(Arrays.asList("second:1", "second:2"), listener.calls);
        } finally {
            h1.disable();
            h2.disable();
        }
    }

    @Test
    public void secondBridgeOfTheSameClientIsIgnoredAndCannotStopTheFirst() {
        Provider_Dispatch dispatcher = (Provider_Dispatch) ProbeDispatchers.get(Provider.class);
        Client client = new Client();
        DispatchListenerHandle h1 = new DispatchListenerHandle(dispatcher,
                ClientListenerBinder.newBridge(Provider.class, client, ClientListenerBinder.bind(Provider.class, client)));
        DispatchListenerHandle h2 = new DispatchListenerHandle(dispatcher,
                ClientListenerBinder.newBridge(Provider.class, client, ClientListenerBinder.bind(Provider.class, client)));
        h1.enable();
        h2.enable();
        try {
            dispatcher.firstEvent("a", 1);
            assertEquals(Arrays.asList("first:a:1"), client.calls);

            h1.disable();
            dispatcher.firstEvent("b", 2);
            assertEquals(Arrays.asList("first:a:1"), client.calls);
        } finally {
            h1.disable();
            h2.disable();
        }
    }

    @Test
    public void ownerDisabledThenOtherEnabledBecomesOwner() {
        Provider_Dispatch dispatcher = (Provider_Dispatch) ProbeDispatchers.get(Provider.class);
        Recording listener = new Recording();
        DispatchListenerHandle h1 = new DispatchListenerHandle(dispatcher, listener);
        DispatchListenerHandle h2 = new DispatchListenerHandle(dispatcher, listener);
        h1.enable();
        h2.enable();
        try {
            h1.disable();
            dispatcher.second(1L);
            assertTrue(listener.calls.isEmpty());

            h2.disable();
            h2.enable();
            dispatcher.second(2L);
            assertEquals(Arrays.asList("second:2"), listener.calls);
        } finally {
            h1.disable();
            h2.disable();
        }
    }
}
