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

package com.sun.gjc.monitoring;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.client.FlashlightProbeClientMediator;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * A listener of the plain shape, that does not implement the provider interfaces: the real client mediator binds
 * its {@code @ProbeListener} methods through the generated client bridges of the three interfaces.
 */
public class LegacyShapeListenerTest {

    private final FlashlightProbeClientMediator mediator = new FlashlightProbeClientMediator();

    private final List<ProbeClientMethodHandle> handles = new ArrayList<>();

    @Before
    public void interfacesAreKnown() {
        FlashlightUtils.setMonitoringEnabled(true);
        assertTrue(ProbeDispatchers.isMigrated(StatementCacheProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(SQLTraceProbeProvider.class));
        assertTrue(ProbeDispatchers.isMigrated(StatementLeakProbeProvider.class));
    }

    @After
    public void disableListeners() {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
        handles.clear();
    }

    @Test
    public void legacyShapedListenerReceivesOneProbePerInterface() {
        Legacy legacy = new Legacy();
        Collection<ProbeClientMethodHandle> bound = register(legacy);
        for (ProbeClientMethodHandle handle : bound) {
            assertTrue(handle.isEnabled());
        }

        ProbeDispatchers.get(StatementCacheProbeProvider.class).statementCacheMissEvent("pool", "app", "module");
        ProbeDispatchers.get(SQLTraceProbeProvider.class).traceSQLEvent("pool", "app", "module", "select 1", 42L);
        ProbeDispatchers.get(StatementLeakProbeProvider.class).potentialStatementLeakEvent("pool", "app", "module");

        assertEquals(List.of("miss pool", "sql select 1 42", "leak pool"), legacy.calls);
    }

    private Collection<ProbeClientMethodHandle> register(Object listener) {
        Collection<ProbeClientMethodHandle> bound = mediator.registerListener(listener);
        handles.addAll(bound);
        return bound;
    }

    public static final class Legacy {

        final List<String> calls = new ArrayList<>();

        @ProbeListener("glassfish:jdbcra:statementcache:statementCacheMissEvent")
        public void miss(@ProbeParam("poolName") String poolName, @ProbeParam("appName") String appName,
                @ProbeParam("moduleName") String moduleName) {
            calls.add("miss " + poolName);
        }

        @ProbeListener("glassfish:jdbcra:sqltracing:traceSQLEvent")
        public void sql(@ProbeParam("poolName") String poolName, @ProbeParam("appName") String appName,
                @ProbeParam("moduleName") String moduleName, @ProbeParam("sql") String sql,
                @ProbeParam("executionTime") long executionTime) {
            calls.add("sql " + sql + " " + executionTime);
        }

        @ProbeListener("glassfish:jdbcra:statementleak:potentialStatementLeakEvent")
        public void leak(@ProbeParam("poolName") String poolName, @ProbeParam("appName") String appName,
                @ProbeParam("moduleName") String moduleName) {
            calls.add("leak " + poolName);
        }
    }
}
