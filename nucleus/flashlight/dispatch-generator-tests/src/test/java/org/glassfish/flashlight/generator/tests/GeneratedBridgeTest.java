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
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.generator.tests.fixtures.AllKinds;
import org.glassfish.flashlight.generator.tests.fixtures.Overloads;
import org.glassfish.flashlight.generator.tests.fixtures.ReferenceKinds;
import org.glassfish.flashlight.generator.tests.fixtures.Single;
import org.glassfish.grizzly.threadpool.ThreadPoolInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * The generated {@code _ClientBridge} classes, reached through {@link ProbeDispatchers#bindListener} with
 * clients that do not implement the provider interface.
 */
public class GeneratedBridgeTest {

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();
    private final List<String> log = new ArrayList<>();

    /**
     * A bind resolves a probe only once its interface was seen by {@link ProbeDispatchers#isMigrated} or
     * {@link ProbeDispatchers#get}, so the interfaces are primed here, whatever the order of the tests.
     */
    @BeforeClass
    public static void initializeFlashlight() {
        for (Class<?> type : Arrays.asList(AllKinds.class, Overloads.class, Single.class, ReferenceKinds.class)) {
            assertTrue(type.getName(), ProbeDispatchers.isMigrated(type));
        }
    }

    @Before
    public void enableMonitoring() {
        FlashlightUtils.setMonitoringEnabled(true);
    }

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
        FlashlightUtils.setMonitoringEnabled(true);
    }

    @Test
    public void eachKindReachesTheClientOnce() {
        listen(new FullKinds(log));
        fireAll();
        assertEquals(Arrays.asList("int 7", "long 8", "string nine", "bool true", "all 1 2 three false"), log);
    }

    @Test
    public void permutedParameterNamesAreMappedByName() {
        listen(new PermutedKinds(log));
        AllKinds dispatch = ProbeDispatchers.get(AllKinds.class);
        dispatch.allTypes(1, 2L, "three", false);
        assertEquals(Arrays.asList("all 1 2 three false"), log);
    }

    @Test
    public void absentProbeIsNoOp() {
        listen(new IntOnly(log));
        fireAll();
        assertEquals(Arrays.asList("int 7"), log);
    }

    @Test
    public void overloadsReachTheirOwnMethod() {
        listen(new OverloadsClient(log));
        Overloads dispatch = ProbeDispatchers.get(Overloads.class);
        dispatch.fire(3);
        dispatch.fire("four");
        dispatch.fire(5, "six");
        dispatch.Fire(7L);
        assertEquals(Arrays.asList("fire-int 3", "fire-string four", "fire-int-string 5 six", "Fire-long 7"), log);
    }

    @Test
    public void referenceTypeProbesReachTheirOverloadThroughTheBridge() {
        listen(new ReferenceClient(log));
        ReferenceKinds dispatch = ProbeDispatchers.get(ReferenceKinds.class);
        ThreadPoolInfo pool = () -> "p1";

        dispatch.a(pool);
        dispatch.a(new IllegalStateException("t"));
        dispatch.a("s");
        dispatch.b(pool, 7L);

        assertEquals(Arrays.asList("byPool p1", "byThrowable t", "byString s", "poolAndId p1 7"), log);
    }

    @Test
    public void monitoringDisabledBlocksDelivery() {
        listen(new FullKinds(log));
        FlashlightUtils.setMonitoringEnabled(false);
        fireAll();
        assertTrue(log.isEmpty());
    }

    @Test
    public void throwingClientDoesNotStopTheOthers() {
        listen(new ThrowingInt());
        listen(new IntOnly(log));
        ProbeDispatchers.get(AllKinds.class).intProbe(7);
        assertEquals(Arrays.asList("int 7"), log);
    }

    private void listen(Object client) {
        for (ProbeClientMethodHandle handle : ProbeDispatchers.bindListener(client)) {
            handle.enable();
            handles.add(handle);
        }
    }

    private static void fireAll() {
        AllKinds dispatch = ProbeDispatchers.get(AllKinds.class);
        dispatch.intProbe(7);
        dispatch.longProbe(8L);
        dispatch.stringProbe("nine");
        dispatch.boolProbe(true);
        dispatch.allTypes(1, 2L, "three", false);
    }

    public static final class FullKinds {

        private final List<String> log;

        FullKinds(List<String> log) {
            this.log = log;
        }

        @ProbeListener("test:kinds:allKinds:intProbe")
        public void onInt(@ProbeParam("value") int value) {
            log.add("int " + value);
        }

        @ProbeListener("test:kinds:allKinds:longProbe")
        public void onLong(@ProbeParam("value") long value) {
            log.add("long " + value);
        }

        @ProbeListener("test:kinds:allKinds:stringProbe")
        public void onString(@ProbeParam("value") String value) {
            log.add("string " + value);
        }

        @ProbeListener("test:kinds:allKinds:boolProbe")
        public void onBool(@ProbeParam("value") boolean value) {
            log.add("bool " + value);
        }

        @ProbeListener("test:kinds:allKinds:allTypes")
        public void onAll(@ProbeParam("count") int count, @ProbeParam("amount") long amount,
                @ProbeParam("text") String text, @ProbeParam("flag") boolean flag) {
            log.add("all " + count + " " + amount + " " + text + " " + flag);
        }
    }

    public static final class PermutedKinds {

        private final List<String> log;

        PermutedKinds(List<String> log) {
            this.log = log;
        }

        @ProbeListener("test:kinds:allKinds:allTypes")
        public void onAll(@ProbeParam("flag") boolean flag, @ProbeParam("text") String text,
                @ProbeParam("amount") long amount, @ProbeParam("count") int count) {
            log.add("all " + count + " " + amount + " " + text + " " + flag);
        }
    }

    public static final class IntOnly {

        private final List<String> log;

        IntOnly(List<String> log) {
            this.log = log;
        }

        @ProbeListener("test:kinds:allKinds:intProbe")
        public void onInt(@ProbeParam("value") int value) {
            log.add("int " + value);
        }
    }

    public static final class ThrowingInt {

        @ProbeListener("test:kinds:allKinds:intProbe")
        public void onInt(@ProbeParam("value") int value) {
            throw new IllegalStateException("bridge-test-throw");
        }
    }

    public static final class OverloadsClient {

        private final List<String> log;

        OverloadsClient(List<String> log) {
            this.log = log;
        }

        @ProbeListener("test:overloads:overloads:fire-int")
        public void onFireInt(@ProbeParam("v") int v) {
            log.add("fire-int " + v);
        }

        @ProbeListener("test:overloads:overloads:fire-string")
        public void onFireString(@ProbeParam("v") String v) {
            log.add("fire-string " + v);
        }

        @ProbeListener("test:overloads:overloads:fire-int-string")
        public void onFireIntString(@ProbeParam("v") int v, @ProbeParam("s") String s) {
            log.add("fire-int-string " + v + " " + s);
        }

        @ProbeListener("test:overloads:overloads:Fire-long")
        public void onFireLong(@ProbeParam("v") long v) {
            log.add("Fire-long " + v);
        }
    }

    public static final class ReferenceClient {

        private final List<String> log;

        ReferenceClient(List<String> log) {
            this.log = log;
        }

        @ProbeListener("test:reference:kinds:byPool")
        public void onPool(@ProbeParam("x") ThreadPoolInfo x) {
            log.add("byPool " + x.name());
        }

        @ProbeListener("test:reference:kinds:byThrowable")
        public void onThrowable(@ProbeParam("x") Throwable x) {
            log.add("byThrowable " + x.getMessage());
        }

        @ProbeListener("test:reference:kinds:byString")
        public void onString(@ProbeParam("x") String x) {
            log.add("byString " + x);
        }

        @ProbeListener("test:reference:kinds:poolAndId")
        public void onPoolAndId(@ProbeParam("pool") ThreadPoolInfo pool, @ProbeParam("id") long id) {
            log.add("poolAndId " + pool.name() + " " + id);
        }
    }
}
