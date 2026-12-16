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
import org.junit.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class InstrumentationConfigTest {

    @Test
    public void composesPropertyNamesUnderPayaraTelemetryPrefix() {
        Config mpConfig = mock(Config.class);
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.enabled", Boolean.class))
                .thenReturn(Optional.of(false));
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.query-text", Boolean.class))
                .thenReturn(Optional.of(false));
        when(mpConfig.getOptionalValue("payara.telemetry.http.convention", String.class))
                .thenReturn(Optional.of("opentelemetry"));

        InstrumentationConfig config = InstrumentationConfig.fromConfig(mpConfig);

        assertFalse(config.isEnabled("jdbc"));
        assertFalse(config.getBoolean("jdbc", "query-text", true));
        assertEquals("opentelemetry", config.getString("http", "convention", "default"));
    }

    @Test
    public void memoizesPresentAndAbsentLookupsPerSdk() {
        Config mpConfig = mock(Config.class);
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.enabled", Boolean.class))
                .thenReturn(Optional.of(false));
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.query-text", Boolean.class))
                .thenReturn(Optional.empty());
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.mode", String.class))
                .thenReturn(Optional.empty());

        InstrumentationConfig config = InstrumentationConfig.fromConfig(mpConfig);

        assertFalse(config.isEnabled("jdbc"));
        assertFalse(config.isEnabled("jdbc"));
        assertTrue(config.getBoolean("jdbc", "query-text", true));
        assertTrue(config.getBoolean("jdbc", "query-text", true));
        assertEquals("standard", config.getString("jdbc", "mode", "standard"));
        assertEquals("standard", config.getString("jdbc", "mode", "standard"));

        verify(mpConfig, times(1)).getOptionalValue("payara.telemetry.jdbc.enabled", Boolean.class);
        verify(mpConfig, times(1)).getOptionalValue("payara.telemetry.jdbc.query-text", Boolean.class);
        verify(mpConfig, times(1)).getOptionalValue("payara.telemetry.jdbc.mode", String.class);
    }

    @Test
    public void failingConfigSourceFallsBackToDefaultsWithoutThrowing() {
        Config mpConfig = mock(Config.class);
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.enabled", Boolean.class))
                .thenThrow(new IllegalStateException("no config"));
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.mode", String.class))
                .thenThrow(new IllegalStateException("no config"));

        InstrumentationConfig config = InstrumentationConfig.fromConfig(mpConfig);

        assertTrue(config.isEnabled("jdbc"));
        assertEquals("standard", config.getString("jdbc", "mode", "standard"));
    }

    @Test
    public void mapBackedConfigParsesBooleansAndStringsAndDefaults() {
        InstrumentationConfig config = new InstrumentationConfig(Map.of(
                "payara.telemetry.jdbc.enabled", "false",
                "payara.telemetry.jdbc.query-text", "true",
                "payara.telemetry.jms.mode", "batch"));

        assertFalse(config.isEnabled("jdbc"));
        assertTrue(config.getBoolean("jdbc", "query-text", false));
        assertTrue(config.isEnabled("jms"));
        assertEquals("batch", config.getString("jms", "mode", "single"));
        assertEquals("fallback", config.getString("jms", "missing", "fallback"));
    }

    @Test
    public void nullOrEmptyConfigUsesDefaults() {
        InstrumentationConfig fromNull = InstrumentationConfig.fromConfig(null);
        InstrumentationConfig fromEmptyMap = new InstrumentationConfig(Map.of());

        assertTrue(fromNull.isEnabled("jdbc"));
        assertFalse(fromNull.getBoolean("jdbc", "query-text", false));
        assertEquals("fallback", fromNull.getString("jdbc", "x", "fallback"));

        assertTrue(fromEmptyMap.isEnabled("jdbc"));
        assertFalse(fromEmptyMap.getBoolean("jdbc", "query-text", false));
        assertEquals("fallback", fromEmptyMap.getString("jdbc", "x", "fallback"));
    }

    @Test
    public void precomposedOptionsShareCacheAndComposeNames() {
        InstrumentationConfig.BooleanOption jdbcEnabled =
                InstrumentationConfig.booleanOption("jdbc", "enabled", true);
        InstrumentationConfig.StringOption mode =
                InstrumentationConfig.stringOption("jdbc", "mode", "default");
        assertEquals("payara.telemetry.jdbc.enabled", jdbcEnabled.key());
        assertEquals("payara.telemetry.jdbc.mode", mode.key());

        Config mpConfig = mock(Config.class);
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.enabled", Boolean.class))
                .thenReturn(Optional.of(false));
        when(mpConfig.getOptionalValue("payara.telemetry.jdbc.mode", String.class))
                .thenReturn(Optional.of("strict"));

        InstrumentationConfig config = InstrumentationConfig.fromConfig(mpConfig);
        assertFalse(config.get(jdbcEnabled));
        assertFalse(config.get(jdbcEnabled));
        assertEquals("strict", config.get(mode));
        assertEquals("strict", config.get(mode));

        verify(mpConfig, times(1)).getOptionalValue("payara.telemetry.jdbc.enabled", Boolean.class);
        verify(mpConfig, times(1)).getOptionalValue("payara.telemetry.jdbc.mode", String.class);
    }

    /** The bin of a key in a default-sized ConcurrentHashMap. */
    private static int bin(String key) {
        int h = key.hashCode();
        return ((h ^ (h >>> 16)) & 0x7fffffff) & 15;
    }

    @Test
    public void aConfigSourceReadingAnotherKeyDuringALookupDoesNotFail() {
        // Two keys in one bin: a nested computeIfAbsent on the same ConcurrentHashMap throws "Recursive update".
        // A JDBC-backed ConfigSource does exactly that, because its statements read the JDBC switches.
        String first = "a0";
        String second = null;
        for (int i = 1; second == null && i < 100_000; i++) {
            if (bin(InstrumentationConfig.PREFIX + "x" + i + ".enabled") == bin(InstrumentationConfig.PREFIX + first + ".enabled")) {
                second = "x" + i;
            }
        }
        assertTrue("found two keys in one bin", second != null);
        String nested = second;

        InstrumentationConfig[] config = new InstrumentationConfig[1];
        Config mpConfig = mock(Config.class);
        when(mpConfig.getOptionalValue(InstrumentationConfig.PREFIX + first + ".enabled", Boolean.class)).thenAnswer(i -> {
            assertFalse("the nested key is read while the first is being read", config[0].getBoolean(nested, "enabled", false));
            return Optional.of(true);
        });
        config[0] = InstrumentationConfig.fromConfig(mpConfig);

        assertTrue(config[0].isEnabled(first));
        assertFalse("and stays cached", config[0].getBoolean(nested, "enabled", true));
    }
}
