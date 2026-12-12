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

import com.sun.enterprise.config.serverbeans.ModuleMonitoringLevels;
import java.lang.reflect.Method;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.glassfish.api.monitoring.ContainerMonitoring;

/**
 * The modules and levels that the enable-monitoring command accepts,
 * and the parser for the --monitoring-module-levels switch.
 */
public final class MonitoringModuleLevels {

    private static final List<String> LEVELS = Collections.unmodifiableList(
            Arrays.asList(ContainerMonitoring.LEVEL_OFF, ContainerMonitoring.LEVEL_LOW, ContainerMonitoring.LEVEL_HIGH));

    private static final List<String> MODULES = computeModules();

    private static final Map<String, String> MODULES_BY_KEY = indexByKey(MODULES);

    private MonitoringModuleLevels() {
    }

    static List<String> moduleNames() {
        return MODULES;
    }

    static List<String> levels() {
        return LEVELS;
    }

    static String canonicalModule(String input) {
        return MODULES_BY_KEY.get(key(input));
    }

    static Map<String, String> all(String level) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String module : MODULES) {
            result.put(module, level);
        }
        return result;
    }

    static Map<String, String> parse(String spec) throws ValidationException {
        Map<String, String> result = new LinkedHashMap<>();
        if (spec != null) {
            for (String pair : spec.split(":", -1)) {
                if (pair.isEmpty()) {
                    continue;
                }
                String[] parts = pair.split("=", -1);
                if (parts.length > 2 || parts[0].isEmpty() || (parts.length == 2 && parts[1].isEmpty())) {
                    throw new ValidationException(MessageFormat.format(
                            RuntimeOptions.commandlogstrings.getString("monitoringModuleLevelsMalformed"),
                            pair, String.join(", ", MODULES), String.join(", ", LEVELS)));
                }
                String module = canonicalModule(parts[0]);
                if (module == null) {
                    throw invalidModule(parts[0]);
                }
                String typed = parts.length == 2 ? parts[1] : ContainerMonitoring.LEVEL_HIGH;
                String level = typed.toUpperCase(Locale.ROOT);
                if (!LEVELS.contains(level)) {
                    throw new ValidationException(MessageFormat.format(
                            RuntimeOptions.commandlogstrings.getString("monitoringLevelInvalid"),
                            typed, module, String.join(", ", LEVELS)));
                }
                result.put(module, level);
            }
        }
        if (result.isEmpty()) {
            throw new ValidationException(MessageFormat.format(
                    RuntimeOptions.commandlogstrings.getString("monitoringModuleLevelsEmpty"),
                    String.join(", ", MODULES), String.join(", ", LEVELS)));
        }
        return result;
    }

    public static Map<String, String> resolve(boolean allModules, String spec) throws ValidationException {
        if (!allModules && spec == null) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        if (allModules) {
            result.putAll(all(ContainerMonitoring.LEVEL_HIGH));
        }
        if (spec != null) {
            result.putAll(parse(spec));
        }
        return result;
    }

    public static String toArgument(Map<String, String> modules) {
        List<String> pairs = new ArrayList<>();
        for (Map.Entry<String, String> entry : modules.entrySet()) {
            pairs.add(entry.getKey() + "=" + entry.getValue());
        }
        return String.join(":", pairs);
    }

    private static ValidationException invalidModule(String module) {
        return new ValidationException(MessageFormat.format(
                RuntimeOptions.commandlogstrings.getString("monitoringModuleInvalid"),
                module, String.join(", ", MODULES)));
    }

    private static List<String> computeModules() {
        List<String> names = new ArrayList<>();
        for (Method method : ModuleMonitoringLevels.class.getDeclaredMethods()) {
            String name = method.getName();
            if (name.startsWith("get") && name.length() > 3 && method.getParameterCount() == 0
                    && method.getReturnType() == String.class) {
                names.add(dashed(name.substring(3)));
            }
        }
        Collections.sort(names);
        return Collections.unmodifiableList(names);
    }

    private static Map<String, String> indexByKey(List<String> names) {
        Map<String, String> index = new HashMap<>();
        for (String name : names) {
            index.put(key(name), name);
        }
        return index;
    }

    private static String dashed(String camelCase) {
        return camelCase.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }

    private static String key(String name) {
        return name.replace("-", "").toLowerCase(Locale.ROOT);
    }
}
