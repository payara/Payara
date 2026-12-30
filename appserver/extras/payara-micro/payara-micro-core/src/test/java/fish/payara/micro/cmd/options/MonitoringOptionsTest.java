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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.AbstractMap;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MonitoringOptionsTest {

    @Test
    public void monitoringIsBooleanSwitch() throws ValidationException {
        RuntimeOptions options = new RuntimeOptions(new String[]{"--monitoring", "--nocluster"});
        assertEquals(Arrays.asList(
                new AbstractMap.SimpleImmutableEntry<>(RUNTIME_OPTION.monitoring, null),
                new AbstractMap.SimpleImmutableEntry<>(RUNTIME_OPTION.nocluster, null)),
                options.getOptions());
    }

    @Test
    public void monitoringRejectsValue() {
        expectFailure("--monitoring", "true");
    }

    @Test
    public void monitoringModuleLevelsTakesValue() throws ValidationException {
        RuntimeOptions options = new RuntimeOptions(new String[]{"--monitoring-module-levels", "http-service=HIGH", "--nocluster"});
        assertEquals(Arrays.asList("http-service=HIGH"), options.getOption(RUNTIME_OPTION.monitoringmodulelevels));
        assertTrue(options.getOptions().stream().anyMatch(e -> e.getKey() == RUNTIME_OPTION.nocluster));
    }

    @Test
    public void hyphenAndCaseInsensitive() throws ValidationException {
        List<String> expected = Arrays.asList("jvm=HIGH");
        assertEquals(expected, new RuntimeOptions(new String[]{"--Monitoring-Module-Levels", "jvm=HIGH"})
                .getOption(RUNTIME_OPTION.monitoringmodulelevels));
        assertEquals(expected, new RuntimeOptions(new String[]{"--monitoringmodulelevels", "jvm=HIGH"})
                .getOption(RUNTIME_OPTION.monitoringmodulelevels));
    }

    @Test
    public void monitoringModuleLevelsInvalidModule() {
        String message = expectFailure("--monitoring-module-levels", "foo=HIGH");
        assertTrue(message, message.startsWith("--monitoring-module-levels "));
        assertTrue(message, message.contains("http-service"));
    }

    @Test
    public void monitoringModuleLevelsInvalidLevel() {
        String message = expectFailure("--monitoring-module-levels", "http-service=MEDIUM");
        assertTrue(message, message.contains("OFF"));
        assertTrue(message, message.contains("LOW"));
        assertTrue(message, message.contains("HIGH"));
    }

    @Test
    public void monitoringModuleLevelsEmptyValue() {
        assertTrue(expectFailure("--monitoring-module-levels", "").startsWith("--monitoring-module-levels "));
        assertTrue(expectFailure("--monitoring-module-levels", "http-service=").startsWith("--monitoring-module-levels "));
    }

    @Test
    public void monitoringModuleLevelsMissingValue() {
        expectFailure("--monitoring-module-levels");
        expectFailure("--monitoring-module-levels", "--nocluster");
    }

    @Test
    public void monitoringModuleLevelsRepeatable() throws ValidationException {
        RuntimeOptions options = new RuntimeOptions(new String[]{
            "--monitoring-module-levels", "jvm=OFF", "--monitoring-module-levels", "orb=LOW"});
        assertEquals(Arrays.asList("jvm=OFF", "orb=LOW"), options.getOption(RUNTIME_OPTION.monitoringmodulelevels));
    }

    @Test
    public void helpShowsHyphenatedSwitch() {
        PrintStream original = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true));
        try {
            RuntimeOptions.printHelp();
        } finally {
            System.setErr(original);
        }
        String help = captured.toString();
        assertTrue(help, help.contains("\n--monitoring "));
        assertTrue(help, help.contains("\n--monitoring-module-levels "));
        assertFalse(help, help.contains("--monitoringmodulelevels"));
    }

    private static String expectFailure(String... args) {
        try {
            new RuntimeOptions(args);
        } catch (ValidationException e) {
            return e.getMessage();
        }
        fail("expected a ValidationException for " + Arrays.toString(args));
        return null;
    }
}
