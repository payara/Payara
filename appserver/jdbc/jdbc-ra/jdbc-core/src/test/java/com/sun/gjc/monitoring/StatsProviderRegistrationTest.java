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

import fish.payara.jdbc.stats.SlowSqlTrace;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.glassfish.flashlight.FlashlightUtils;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.flashlight.dispatch.ProbeDispatchers;
import org.glassfish.flashlight.impl.client.FlashlightProbeClientMediator;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The JDBC resource adapter statistics provider, registered through the real client mediator: the registration
 * succeeds with one handle per provider interface, and a fired probe changes the statistic of that interface.
 */
public class StatsProviderRegistrationTest {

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
    public void statementCacheHitProbeChangesTheHitCount() {
        JdbcStatsProvider stats = new JdbcStatsProvider("pool", "app", "module", 10, 60000L);
        register(stats);

        ProbeDispatchers.get(StatementCacheProbeProvider.class).statementCacheHitEvent("pool", "app", "module");

        assertEquals(1, stats.getNumStatementCacheHit().getCount());
    }

    @Test
    public void sqlTraceProbeChangesTheSlowestExecutionTimeByTheFiredTime() {
        JdbcStatsProvider stats = new JdbcStatsProvider("pool", "app", "module", 10, 60000L);
        register(stats);

        ProbeDispatchers.get(SQLTraceProbeProvider.class).traceSQLEvent("pool", "app", "module", "select 1", 42L);

        List<SlowSqlTrace> slowest = stats.getSlowSqlTraceCache().getSlowestSqlQueries();
        assertEquals(1, slowest.size());
        assertEquals(42L, slowest.get(0).getSlowestExecutionTime());
    }

    @Test
    public void statementLeakProbeChangesThePotentialLeakCount() {
        JdbcStatsProvider stats = new JdbcStatsProvider("pool", "app", "module", 10, 60000L);
        register(stats);

        ProbeDispatchers.get(StatementLeakProbeProvider.class).potentialStatementLeakEvent("pool", "app", "module");

        assertEquals(1, stats.getNumPotentialStatementLeak().getCount());
    }

    private Collection<ProbeClientMethodHandle> register(Object listener) {
        Collection<ProbeClientMethodHandle> bound = mediator.registerListener(listener);
        handles.addAll(bound);
        return bound;
    }
}
