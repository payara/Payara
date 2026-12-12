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

package org.glassfish.flashlight.generator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

/**
 * Comparison with the files in {@code src/test/resources}, ignoring line endings. Regenerate them with
 * {@code -Dgolden.update=true}.
 */
public class GoldenOutputTest {

    private static String resource(String name) throws IOException {
        try (InputStream in = GoldenOutputTest.class.getResourceAsStream("/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void compare(String file, String actual) throws IOException {
        String resource = "golden/" + file + ".expected";
        if (Boolean.getBoolean("golden.update")) {
            Files.writeString(Path.of("src/test/resources", resource), actual);
            return;
        }
        assertEquals(file, lf(resource(resource)), lf(actual));
    }

    private static String lf(String text) {
        return text.replace("\r\n", "\n");
    }

    @Test
    public void requestProbeProvider() throws IOException {
        CompileHarness.Result result = CompileHarness.compile("org.glassfish.web.admin.monitor.RequestProbeProvider",
                resource("golden/RequestProbeProvider.java.input"));
        assertTrue(result.errors.toString(), result.success);
        compare("RequestProbeProvider_Dispatch.java", result.generated.get("RequestProbeProvider_Dispatch.java"));
        compare("RequestProbeProvider_ClientBridge.java", result.generated.get("RequestProbeProvider_ClientBridge.java"));
    }
}
