/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *    Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *     The contents of this file are subject to the terms of either the GNU
 *     General Public License Version 2 only ("GPL") or the Common Development
 *     and Distribution License("CDDL") (collectively, the "License").  You
 *     may not use this file except in compliance with the License.  You can
 *     obtain a copy of the License at
 *     https://github.com/payara/Payara/blob/main/LICENSE.txt
 *     See the License for the specific
 *     language governing permissions and limitations under the License.
 *
 *     When distributing the software, include this License Header Notice in each
 *     file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *     GPL Classpath Exception:
 *     The Payara Foundation designates this particular file as subject to the "Classpath"
 *     exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *     file that accompanied this code.
 *
 *     Modifications:
 *     If applicable, add the following below the License Header, with the fields
 *     enclosed by brackets [] replaced by your own identifying information:
 *     "Portions Copyright [year] [name of copyright owner]"
 *
 *     Contributor(s):
 *     If you wish your version of this file to be governed by only the CDDL or
 *     only the GPL Version 2, indicate your decision by adding "[Contributor]
 *     elects to include this software in this distribution under the [CDDL or GPL
 *     Version 2] license."  If you don't indicate a single choice of license, a
 *     recipient has the option to distribute your version of this file under
 *     either the CDDL, the GPL Version 2 or to extend the choice of license to
 *     its licensees as provided above.  However, if you add GPL Version 2 code
 *     and therefore, elected the GPL Version 2 license, then the option applies
 *     only if the new code is made subject to such option by the copyright
 *     holder.
 */
package fish.payara.opentracing;

import org.eclipse.microprofile.config.Config;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Cached instrumentation settings for one OpenTelemetry SDK scope (runtime or application).
 * <p>
 * Composes property names under {@code payara.telemetry.<instrumentation>.<property>} and memoizes
 * lookups per SDK instance so hot paths never scan MicroProfile Config sources per call.
 * For allocation-free hot-path reads, callers can pre-compose {@link BooleanOption} or
 * {@link StringOption} constants via {@link #booleanOption} / {@link #stringOption}.
 */
public final class InstrumentationConfig {

    public static final String PREFIX = "payara.telemetry.";

    private static final Logger LOGGER = Logger.getLogger(InstrumentationConfig.class.getName());

    /** Pre-composed boolean option for zero-allocation hot-path lookups via {@link #get(BooleanOption)}. */
    public record BooleanOption(String key, boolean defaultValue) {
    }

    /** Pre-composed string option for zero-allocation hot-path lookups via {@link #get(StringOption)}. */
    public record StringOption(String key, String defaultValue) {
    }

    private interface Source {
        boolean readBoolean(String key, boolean defaultValue);

        String readString(String key, String defaultValue);
    }

    private static final Source EMPTY_SOURCE = new Source() {
        @Override
        public boolean readBoolean(String key, boolean defaultValue) {
            return defaultValue;
        }

        @Override
        public String readString(String key, String defaultValue) {
            return defaultValue;
        }
    };

    private final Source source;
    private final ConcurrentHashMap<String, Boolean> booleans = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> strings = new ConcurrentHashMap<>();

    private InstrumentationConfig(Source source) {
        this.source = source;
    }

    /**
     * Creates an {@link InstrumentationConfig} backed by a static map of full property names
     * (for example {@code "payara.telemetry.jdbc.enabled" -> "false"}). Intended for tests.
     */
    public InstrumentationConfig(Map<String, String> properties) {
        if (properties == null || properties.isEmpty()) {
            this.source = EMPTY_SOURCE;
        } else {
            Map<String, String> copy = Map.copyOf(properties);
            this.source = new Source() {
                @Override
                public boolean readBoolean(String key, boolean defaultValue) {
                    String value = copy.get(key);
                    return value == null ? defaultValue : Boolean.parseBoolean(value);
                }

                @Override
                public String readString(String key, String defaultValue) {
                    return copy.getOrDefault(key, defaultValue);
                }
            };
        }
    }

    /**
     * Package-private factory used by {@link OpenTelemetryService} so callers in modules
     * without {@code microprofile-config-api} on their classpath never resolve {@link Config}.
     */
    static InstrumentationConfig fromConfig(Config config) {
        if (config == null) {
            return new InstrumentationConfig(EMPTY_SOURCE);
        }
        return new InstrumentationConfig(new Source() {
            @Override
            public boolean readBoolean(String key, boolean defaultValue) {
                try {
                    return config.getOptionalValue(key, Boolean.class).orElse(defaultValue);
                } catch (RuntimeException e) {
                    LOGGER.log(Level.FINE, "Failed to read telemetry boolean property " + key, e);
                    return defaultValue;
                }
            }

            @Override
            public String readString(String key, String defaultValue) {
                try {
                    return config.getOptionalValue(key, String.class).orElse(defaultValue);
                } catch (RuntimeException e) {
                    LOGGER.log(Level.FINE, "Failed to read telemetry string property " + key, e);
                    return defaultValue;
                }
            }
        });
    }

    /**
     * Composes a {@link BooleanOption} under {@code payara.telemetry.<instrumentation>.<property>}.
     */
    public static BooleanOption booleanOption(String instrumentation, String property, boolean defaultValue) {
        return new BooleanOption(propertyName(instrumentation, property), defaultValue);
    }

    /**
     * Composes a {@link StringOption} under {@code payara.telemetry.<instrumentation>.<property>}.
     */
    public static StringOption stringOption(String instrumentation, String property, String defaultValue) {
        Objects.requireNonNull(defaultValue, "defaultValue");
        return new StringOption(propertyName(instrumentation, property), defaultValue);
    }

    /**
     * Returns whether {@code payara.telemetry.<instrumentation>.enabled} is on (defaults to {@code true}).
     */
    public boolean isEnabled(String instrumentation) {
        return getBoolean(instrumentation, "enabled", true);
    }

    /**
     * Reads and caches {@code payara.telemetry.<instrumentation>.<property>} as a boolean.
     * The first lookup's resolved value (including {@code defaultValue} when unset) is cached
     * for the lifetime of this SDK scope.
     */
    public boolean getBoolean(String instrumentation, String property, boolean defaultValue) {
        return getBooleanByKey(propertyName(instrumentation, property), defaultValue);
    }

    /**
     * Reads and caches a pre-composed {@link BooleanOption} with zero allocations on cache hits.
     */
    public boolean get(BooleanOption option) {
        return getBooleanByKey(option.key(), option.defaultValue());
    }

    /**
     * Reads and caches {@code payara.telemetry.<instrumentation>.<property>} as a string.
     * The first lookup's resolved value (including {@code defaultValue} when unset) is cached
     * for the lifetime of this SDK scope.
     */
    public String getString(String instrumentation, String property, String defaultValue) {
        Objects.requireNonNull(defaultValue, "defaultValue");
        return getStringByKey(propertyName(instrumentation, property), defaultValue);
    }

    /**
     * Reads and caches a pre-composed {@link StringOption} with zero allocations on cache hits.
     */
    public String get(StringOption option) {
        return getStringByKey(option.key(), option.defaultValue());
    }

    private boolean getBooleanByKey(String key, boolean defaultValue) {
        Boolean cached = booleans.get(key);
        if (cached != null) {
            return cached;
        }
        // Read outside the map: a ConfigSource can run JDBC statements, which read other keys of this same map, and a
        // nested computeIfAbsent on one ConcurrentHashMap fails with "Recursive update".
        boolean value = source.readBoolean(key, defaultValue);
        Boolean existing = booleans.putIfAbsent(key, value);
        return existing != null ? existing : value;
    }

    private String getStringByKey(String key, String defaultValue) {
        String cached = strings.get(key);
        if (cached != null) {
            return cached;
        }
        String value = source.readString(key, defaultValue);
        String existing = strings.putIfAbsent(key, value);
        return existing != null ? existing : value;
    }

    private static String propertyName(String instrumentation, String property) {
        return PREFIX + instrumentation + "." + property;
    }
}
