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

package com.sun.ejb.monitoring.stats;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.junit.Test;

/** The dispatch key of a container and the monitoring names, which the key must not change. */
public class EjbMonitoringUtilsTest {

    @Test
    public void keyIsTokenAppModuleBeanSeparatedByColons() {
        assertEquals("7:ejbapp:ejbmod.jar:Counter",
                EjbMonitoringUtils.getInvokerId(7, "ejbapp", "ejbmod.jar", "Counter"));
    }

    @Test
    public void aStandaloneModuleHasAnEmptyApplicationPart() {
        assertEquals("7::shop:Cart", EjbMonitoringUtils.getInvokerId(7, null, "shop", "Cart"));
    }

    @Test
    public void theSameBeanOfTwoContainersGetsDifferentKeys() {
        long first = EjbMonitoringUtils.nextDeploymentToken();
        long second = EjbMonitoringUtils.nextDeploymentToken();
        assertNotEquals(EjbMonitoringUtils.getInvokerId(first, "app", "mod.jar", "Bean"),
                EjbMonitoringUtils.getInvokerId(second, "app", "mod.jar", "Bean"));
    }

    @Test
    public void tokensAreUniqueAcrossThreads() {
        Set<Long> tokens = ConcurrentHashMap.newKeySet();
        IntStream.range(0, 2000).parallel().forEach(i -> tokens.add(EjbMonitoringUtils.nextDeploymentToken()));
        assertEquals(2000, tokens.size());
    }

    @Test
    public void treeNamesDoNotContainTheToken() {
        assertEquals("ejbapp/ejbmod\\.jar/Counter", EjbMonitoringUtils.getBeanNode("ejbapp", "ejbmod.jar", "Counter"));
        assertEquals("ejbapp/ejbmod\\.jar/Counter", EjbMonitoringUtils.getBeanNode("ejbapp", "ejbmod_jar", "Counter"));
        assertEquals("web\\.war/Bean", EjbMonitoringUtils.getBeanNode(null, "web_war", "Bean"));
        assertEquals("a_b/c\\.jar/X", EjbMonitoringUtils.getBeanNode("a_b", "c.jar", "X"));
        assertEquals("app/mod\\.jar/pkg\\.Bean", EjbMonitoringUtils.getBeanNode("app", "mod.jar", "pkg.Bean"));
    }

    @Test
    public void methodAndLoggingNamesAreUnchanged() throws Exception {
        assertEquals("addExact-int-int", EjbMonitoringUtils.stringify(Math.class.getMethod("addExact", int.class, int.class)));
        assertEquals("app:mod.jar:Bean", EjbMonitoringUtils.getLoggingName("app", "mod.jar", "Bean"));
        assertEquals("mod.jar:Bean", EjbMonitoringUtils.getLoggingName(null, "mod.jar", "Bean"));
        assertTrue(EjbMonitoringUtils.getDetailedLoggingName(null, "mod.jar", "Bean").startsWith("modName="));
    }
}
