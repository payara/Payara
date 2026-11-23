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

package org.glassfish.flashlight.dispatch.sub;

import java.util.ArrayList;
import java.util.List;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.AbstractProbeDispatch;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * A dispatch class in another package than the dispatch core, written the way the generated
 * {@code <Name>_Dispatch} class is: it extends {@link AbstractProbeDispatch}, implements the
 * provider interface and reads {@code target()}. It compiles and runs only if the public
 * surface of the core is sufficient for generated code.
 */
public class CrossPackageDispatchTest {

    @ProbeProvider(moduleProviderName = "test", moduleName = "sub", probeProviderName = "provider")
    public interface Provider {
        @Probe(name = "event")
        void event(@ProbeParam("arg") String arg);
    }

    static final class Provider_Dispatch extends AbstractProbeDispatch<Provider> implements Provider {

        Provider_Dispatch() {
        }

        @Override
        protected Provider pair(Provider first, Provider rest) {
            return new Pair(first, rest);
        }

        @Override
        public void event(String arg) {
            Provider t = target();
            if (t != null) {
                try { t.event(arg); } catch (Throwable e) { listenerFailed(t, e); }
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
            public void event(String arg) {
                try { first.event(arg); } catch (Throwable e) { listenerFailed(first, e); }
                try { rest.event(arg); } catch (Throwable e) { listenerFailed(rest, e); }
            }
        }
    }

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    private List<ProbeClientMethodHandle> enable(Object listener) {
        List<ProbeClientMethodHandle> bound = ProbeDispatchers.bindListener(listener);
        bound.forEach(ProbeClientMethodHandle::enable);
        handles.addAll(bound);
        return bound;
    }

    private static Provider recording(String name, List<String> events) {
        return arg -> events.add(name + ":" + arg);
    }

    @After
    public void disableAll() {
        handles.forEach(ProbeClientMethodHandle::disable);
        handles.clear();
    }

    @Test
    public void generatedShapeInAnotherPackageFiresToListenersInOrder() {
        List<String> events = new ArrayList<>();
        enable(recording("a", events));
        enable(recording("b", events));
        enable(recording("c", events));
        ProbeDispatchers.get(Provider.class).event("x");
        assertEquals(List.of("a:x", "b:x", "c:x"), events);
    }

    @Test
    public void disableRemovesOnlyThatListenerAndAThrowingListenerIsIsolated() {
        List<String> events = new ArrayList<>();
        enable(recording("a", events));
        enable((Provider) arg -> {
            throw new IllegalStateException("boom");
        });
        List<ProbeClientMethodHandle> c = enable(recording("c", events));
        ProbeDispatchers.get(Provider.class).event("x");
        assertEquals(List.of("a:x", "c:x"), events);

        c.forEach(ProbeClientMethodHandle::disable);
        ProbeDispatchers.get(Provider.class).event("x");
        assertEquals(List.of("a:x", "c:x", "a:x"), events);
    }
}
