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

package fish.payara.micro.cmd.options;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ResourceBundle;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MonitoringModuleLevelsTest {

    private static final List<String> EXPECTED_MODULES = Collections.unmodifiableList(Arrays.asList(
            "cloud", "cloud-elasticity", "cloud-orchestrator", "cloud-tenant-manager", "cloud-virt-assembly-service",
            "connector-connection-pool", "connector-service", "deployment", "ejb-container", "http-service",
            "jdbc-connection-pool", "jersey", "jms-service", "jpa", "jvm", "orb", "security", "thread-pool",
            "transaction-service", "web-container", "web-services-container"));

    @Test
    public void moduleNamesMatchConfigBean() {
        assertEquals(EXPECTED_MODULES, MonitoringModuleLevels.moduleNames());
        assertEquals(21, MonitoringModuleLevels.moduleNames().size());
        assertFalse(MonitoringModuleLevels.moduleNames().contains("property"));
    }

    @Test
    public void monitoringSwitchBuildsCommandNamingAllModulesAtHigh() throws ValidationException {
        String argument = MonitoringModuleLevels.toArgument(MonitoringModuleLevels.resolve(true, null));
        String[] pairs = argument.split(":");
        assertEquals(21, pairs.length);
        for (int i = 0; i < pairs.length; i++) {
            assertEquals(EXPECTED_MODULES.get(i) + "=HIGH", pairs[i]);
        }
    }

    @Test
    public void levelsAreOffLowHigh() {
        assertEquals(Arrays.asList("OFF", "LOW", "HIGH"), MonitoringModuleLevels.levels());
    }

    @Test
    public void allUsesHighForEveryModule() {
        Map<String, String> all = MonitoringModuleLevels.all("HIGH");
        assertEquals(21, all.size());
        for (String level : all.values()) {
            assertEquals("HIGH", level);
        }
    }

    @Test
    public void parseExplicitLevels() throws ValidationException {
        Map<String, String> parsed = MonitoringModuleLevels.parse("http-service=HIGH:jdbc-connection-pool=LOW");
        assertEquals(map("http-service", "HIGH", "jdbc-connection-pool", "LOW"), parsed);
        assertEquals(Arrays.asList("http-service", "jdbc-connection-pool"), new ArrayList<>(parsed.keySet()));
    }

    @Test
    public void parseNormalisesNamesAndLevels() throws ValidationException {
        assertEquals(map("http-service", "HIGH", "jdbc-connection-pool", "LOW"),
                MonitoringModuleLevels.parse("HttpService=high:jdbcconnectionpool=Low"));
    }

    @Test
    public void parseBareNameMeansHigh() throws ValidationException {
        assertEquals(map("orb", "HIGH"), MonitoringModuleLevels.parse("orb"));
    }

    @Test
    public void parseIgnoresEmptySegments() throws ValidationException {
        assertEquals(2, MonitoringModuleLevels.parse("orb=LOW::jvm=HIGH:").size());
    }

    @Test
    public void parseLastDuplicateWins() throws ValidationException {
        assertEquals(map("orb", "HIGH"), MonitoringModuleLevels.parse("orb=LOW:orb=HIGH"));
    }

    @Test
    public void invalidModuleListsValidModules() {
        String message = expectFailure("foo=HIGH");
        assertTrue(message, message.contains("foo"));
        for (String module : EXPECTED_MODULES) {
            assertTrue(module, message.contains(module));
        }
    }

    @Test
    public void invalidLevelListsValidLevels() {
        String message = expectFailure("orb=MEDIUM");
        assertTrue(message, message.contains("MEDIUM"));
        assertTrue(message, message.contains("orb"));
        assertTrue(message, message.contains("OFF"));
        assertTrue(message, message.contains("LOW"));
        assertTrue(message, message.contains("HIGH"));
    }

    @Test
    public void rejectsEmptyAndMalformed() {
        for (String spec : new String[]{"", ":", "orb=", "orb=HIGH=LOW", "=HIGH"}) {
            expectFailure(spec);
        }
    }

    @Test
    public void partialInvalidAppliesNothing() {
        String message = expectFailure("http-service=HIGH:bogus=LOW");
        assertTrue(message, message.contains("bogus"));
    }

    @Test
    public void invalidLevelReportsTypedLevel() {
        String message = expectFailure("orb=medium");
        assertTrue(message, message.contains("'medium'"));
        assertFalse(message, message.contains("MEDIUM"));
    }

    @Test
    public void nullSpecIsRejected() {
        expectFailure(null);
    }

    @Test
    public void resolveRejectsInvalidSpecWithOrWithoutAll() {
        assertTrue(expectResolveFailure(true, "bogus=HIGH").contains("bogus"));
        assertTrue(expectResolveFailure(false, "").contains("module=level"));
    }

    private static String expectResolveFailure(boolean allModules, String spec) {
        try {
            MonitoringModuleLevels.resolve(allModules, spec);
        } catch (ValidationException e) {
            return e.getMessage();
        }
        fail("expected a ValidationException for '" + spec + "'");
        return null;
    }

    @Test
    public void resolveCombinations() throws ValidationException {
        assertTrue(MonitoringModuleLevels.resolve(false, null).isEmpty());
        assertEquals(MonitoringModuleLevels.all("HIGH"), MonitoringModuleLevels.resolve(true, null));
        assertEquals(map("orb", "LOW"), MonitoringModuleLevels.resolve(false, "orb=LOW"));
        Map<String, String> jvmOff = MonitoringModuleLevels.resolve(true, "jvm=OFF");
        assertEquals(21, jvmOff.size());
        assertEquals("OFF", jvmOff.get("jvm"));
        assertEquals("HIGH", jvmOff.get("orb"));
    }

    @Test
    public void toArgumentRoundTrip() throws ValidationException {
        String argument = MonitoringModuleLevels.toArgument(MonitoringModuleLevels.parse("orb=LOW:jvm=HIGH"));
        assertEquals("orb=LOW:jvm=HIGH", argument);
        assertEquals(MonitoringModuleLevels.parse("orb=LOW:jvm=HIGH"), MonitoringModuleLevels.parse(argument));
    }

    @Test
    public void helpTextListsAllModulesAndLevels() {
        ResourceBundle bundle = ResourceBundle.getBundle("commandoptions");
        assertNotNull(bundle.getString("monitoring"));
        String help = bundle.getString("monitoringmodulelevels");
        for (String module : MonitoringModuleLevels.moduleNames()) {
            assertTrue(module, help.contains(module));
        }
        for (String level : new String[]{"OFF", "LOW", "HIGH"}) {
            assertTrue(level, help.contains(level));
        }
    }

    private static Map<String, String> map(String... keysAndValues) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }

    private static String expectFailure(String spec) {
        try {
            MonitoringModuleLevels.parse(spec);
        } catch (ValidationException e) {
            return e.getMessage();
        }
        fail("expected a ValidationException for '" + spec + "'");
        return null;
    }
}
