/*
 *
 *  DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *  Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *  The contents of this file are subject to the terms of either the GNU
 *  General Public License Version 2 only ("GPL") or the Common Development
 *  and Distribution License("CDDL") (collectively, the "License").  You
 *  may not use this file except in compliance with the License.  You can
 *  obtain a copy of the License at
 *  https://github.com/payara/Payara/blob/main/LICENSE.txt
 *  See the License for the specific
 *  language governing permissions and limitations under the License.
 *
 *  When distributing the software, include this License Header Notice in each
 *  file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *  GPL Classpath Exception:
 *  The Payara Foundation designates this particular file as subject to the "Classpath"
 *  exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *  file that accompanied this code.
 *
 *  Modifications:
 *  If applicable, add the following below the License Header, with the fields
 *  enclosed by brackets [] replaced by your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed under only the CDDL or
 *  only the GPL Version 2, indicate your decision by adding "[Contributor]
 *  elects to include this software in this distribution under the [CDDL or GPL
 *  Version 2] license."  If you don't indicate a single choice of license, a
 *  recipient has the option to distribute your version of this file under
 *  either the CDDL, the GPL Version 2 or to extend the choice of license to
 *  its licensees are provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */

package com.sun.gjc.spi;

import fish.payara.jdbc.JdbcTelemetry.Target;
import org.glassfish.api.admin.ProcessEnvironment;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.internal.api.Globals;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import javax.sql.PooledConnection;
import java.sql.Connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** The target cached for telemetry belongs to one physical connection of a pooled or XA data source. */
public class ManagedConnectionImplTelemetryTest {

    private MockedStatic<Globals> globals;
    private Connection first;
    private Connection second;
    private ManagedConnectionImpl mc;

    @Before
    public void setUp() throws Exception {
        globals = mockStatic(Globals.class);
        ServiceLocator habitat = mock(ServiceLocator.class);
        ProcessEnvironment environment = mock(ProcessEnvironment.class);
        when(environment.getProcessType()).thenReturn(ProcessEnvironment.ProcessType.Embedded);
        when(habitat.getService(ProcessEnvironment.class)).thenReturn(environment);
        globals.when(Globals::getDefaultHabitat).thenReturn(habitat);

        first = mock(Connection.class);
        second = mock(Connection.class);
        PooledConnection pooled = mock(PooledConnection.class);
        when(pooled.getConnection()).thenReturn(first, second);
        mc = new ManagedConnectionImpl(pooled, null, null, mock(ManagedConnectionFactoryImpl.class), null, 0, null,
                null, 0, false);
        mc.initializeConnectionType(ManagedConnectionImpl.ISPOOLEDCONNECTION);
    }

    @After
    public void tearDown() {
        globals.close();
    }

    @Test
    public void thereIsNoPhysicalConnectionUntilOneIsNeededAndAskingNeverOpensOne() throws Exception {
        assertNull(mc.getTelemetryConnection());
        assertSame(first, mc.getActualConnection());
        assertSame(first, mc.getTelemetryConnection());
    }

    @Test
    public void theCatalogIsForgottenWhenTheTransactionEndsAndTheConnectionIsReleased() throws Exception {
        mc.getActualConnection();
        mc.setTelemetryTarget(new Target("pool1", "db", 5432, "postgresql", "borrower1-catalog"));

        mc.transactionCompleted();

        assertNull("the next physical connection may have another catalog", mc.getTelemetryTarget());
        assertNull(mc.getTelemetryConnection());
        assertSame("a new physical connection is opened on demand", second, mc.getActualConnection());
    }

    @Test
    public void theCatalogIsForgottenWhenANewPhysicalConnectionIsObtained() throws Exception {
        mc.getActualConnection();
        mc.setTelemetryTarget(new Target("pool1", "db", 5432, "postgresql", "stale"));
        mc.actualConnection = null; // released without going through transactionCompleted

        assertSame(second, mc.getActualConnection());

        assertNull(mc.getTelemetryTarget());
    }

    @Test
    public void theCatalogOfTheSamePhysicalConnectionIsKept() throws Exception {
        mc.getActualConnection();
        Target target = new Target("pool1", "db", 5432, "postgresql", "kept");
        mc.setTelemetryTarget(target);

        mc.getActualConnection();

        assertEquals(target, mc.getTelemetryTarget());
        assertNotNull(mc.getTelemetryConnection());
    }

    @Test
    public void theCatalogIsForgottenWhenTheManagedConnectionIsDestroyed() throws Exception {
        mc.getActualConnection();
        mc.setTelemetryTarget(new Target("pool1", "db", 5432, "postgresql", "gone"));

        mc.destroy();

        assertNull(mc.getTelemetryTarget());
        assertNull(mc.getTelemetryConnection());
    }
}
