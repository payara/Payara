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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import org.junit.Test;

public class ParameterKindsTest {

    private static final String SUPPORTED = "int, long, String, boolean, java.lang.Throwable, "
            + "org.glassfish.grizzly.threadpool.ThreadPoolInfo";

    private static CompileHarness.Result compile(String type) throws IOException {
        return CompileHarness.compile("p.I", """
                package p;
                import org.glassfish.external.probe.provider.annotations.*;
                @ProbeProvider public interface I {
                 @Probe void a(@ProbeParam("x") %s x);
                }
                """.formatted(type));
    }

    @Test
    public void supportedTypes() throws IOException {
        for (String type : new String[] {"int", "long", "String", "boolean", "java.lang.String", "Throwable",
            "java.lang.Throwable"}) {
            CompileHarness.Result result = compile(type);
            assertTrue(type + ": " + result.errors, result.success);
        }
    }

    @Test
    public void unsupportedTypes() throws IOException {
        String[][] cases = {
            {"Integer", "java.lang.Integer"}, {"Long", "java.lang.Long"}, {"Boolean", "java.lang.Boolean"},
            {"short", "short"}, {"double", "double"}, {"int[]", "int[]"},
            {"StringBuilder", "java.lang.StringBuilder"}, {"Exception", "java.lang.Exception"}
        };
        for (String[] c : cases) {
            CompileHarness.Result result = compile(c[0]);
            assertFalse(c[0], result.success);
            assertTrue(c[0] + ": " + result.errors, result.hasError(
                    "p.I.a: parameter x has type %s; supported: %s".formatted(c[1], SUPPORTED)));
            assertEquals(c[0], 0, result.generated.size());
        }
    }

    @Test
    public void unsupportedReferenceTypeIsRejectedWithTheSupportedList() throws IOException {
        CompileHarness.Result result = compile("java.util.List<String>");
        assertFalse(result.success);
        assertTrue(result.errors.toString(), result.hasError(
                "p.I.a: parameter x has type java.util.List<java.lang.String>; supported: %s".formatted(SUPPORTED)));
        assertEquals(0, result.generated.size());
    }
}
