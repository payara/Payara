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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class ProbeRulesTest {

    private static final String IMPORT = "import org.glassfish.external.probe.provider.annotations.*;";

    private static String provider(String body) {
        return """
                package p;
                %s
                @ProbeProvider(probeProviderName = "x")
                public interface I {
                %s
                }
                """.formatted(IMPORT, body);
    }

    private static CompileHarness.Result compile(String body) throws IOException {
        return CompileHarness.compile("p.I", provider(body));
    }

    private static void assertRejected(CompileHarness.Result result, String message) {
        assertFalse("compilation must fail", result.success);
        assertTrue("expected: " + message + " but was " + result.errors, result.hasError(message));
        assertTrue("nothing may be generated: " + result.generated.keySet(), result.generated.isEmpty());
    }

    @Test
    public void validProviderIsGenerated() throws IOException {
        CompileHarness.Result result = compile("""
                @Probe(name = "a") void a(@ProbeParam("x") int x);
                @Probe(name = "b") default void b(@ProbeParam("y") String y) { }
                """);
        assertTrue(result.errors.toString(), result.success);
        assertEquals(List.of("I_ClientBridge.java", "I_Dispatch.java"), List.copyOf(result.generated.keySet()));
    }

    @Test
    public void nestedInterface() throws IOException {
        CompileHarness.Result result = CompileHarness.compile("p.Outer", """
                package p;
                %s
                public class Outer {
                 @ProbeProvider public interface Inner {
                  @Probe void a();
                 }
                }
                """.formatted(IMPORT));
        assertRejected(result, "p.Outer.Inner: a @ProbeProvider interface must be top-level");
    }

    @Test
    public void notVoid() throws IOException {
        assertRejected(compile("@Probe int a();"), "p.I.a: a probe method must return void");
    }

    @Test
    public void bodyWithStatements() throws IOException {
        assertRejected(compile("@Probe default void a() { System.out.println(); }"),
                "p.I.a: a probe method must be abstract or a default method with an empty body");
    }

    @Test
    public void staticProbe() throws IOException {
        assertRejected(compile("@Probe static void a() { }"),
                "p.I.a: a probe method must be abstract or a default method with an empty body");
    }

    @Test
    public void emptyDefaultBodyIsAccepted() throws IOException {
        CompileHarness.Result result = compile("@Probe default void a() { }");
        assertTrue(result.errors.toString(), result.success);
    }

    @Test
    public void unsupportedParameterType() throws IOException {
        assertRejected(compile("@Probe void a(@ProbeParam(\"x\") double x);"),
                "p.I.a: parameter x has type double; supported: int, long, String, boolean, java.lang.Throwable, "
                + "org.glassfish.grizzly.threadpool.ThreadPoolInfo");
    }

    @Test
    public void missingProbeParam() throws IOException {
        assertRejected(compile("@Probe void a(int x);"),
                "p.I.a: parameter x needs a unique @ProbeParam name not starting with $");
    }

    @Test
    public void duplicateProbeParam() throws IOException {
        assertRejected(compile("@Probe void a(@ProbeParam(\"x\") int x, @ProbeParam(\"x\") int y);"),
                "p.I.a: parameter y needs a unique @ProbeParam name not starting with $");
    }

    @Test
    public void dollarProbeParam() throws IOException {
        assertRejected(compile("@Probe void a(@ProbeParam(\"$x\") int x);"),
                "p.I.a: parameter x needs a unique @ProbeParam name not starting with $");
    }

    @Test
    public void typeParameters() throws IOException {
        assertRejected(compile("@Probe <T> void a();"), "p.I.a: type parameters not supported");
    }

    @Test
    public void throwsClause() throws IOException {
        assertRejected(compile("@Probe void a() throws Exception;"), "p.I.a: throws not supported");
    }

    @Test
    public void varargs() throws IOException {
        assertRejected(compile("@Probe void a(@ProbeParam(\"x\") String... x);"), "p.I.a: varargs not supported");
    }

    @Test
    public void hidden() throws IOException {
        assertRejected(compile("@Probe(hidden = true) void a();"), "p.I.a: hidden not supported");
    }

    @Test
    public void self() throws IOException {
        assertRejected(compile("@Probe(self = true) void a();"), "p.I.a: self not supported");
    }

    @Test
    public void stateful() throws IOException {
        assertRejected(compile("@Probe(stateful = true) void a();"), "p.I.a: stateful not supported");
    }

    @Test
    public void inheritedProbe() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.Base", """
                package p;
                %s
                public interface Base {
                 @Probe void a();
                }
                """.formatted(IMPORT));
        sources.put("p.I", provider("@Probe void b();").replace("interface I {", "interface I extends Base {"));
        assertRejected(CompileHarness.compile(sources), "p.I.a: declare the probe in p.I itself");
    }

    @Test
    public void duplicateProbe() throws IOException {
        assertRejected(compile("@Probe(name = \"n\") void a();\n@Probe(name = \"n\") void b();"),
                "p.I: probe p.I:p.I:x:n is declared twice");
    }

    @Test
    public void handWrittenDispatch() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.I", provider("@Probe void a();"));
        sources.put("p.I_Dispatch", """
                package p;
                final class I_Dispatch { }
                """);
        CompileHarness.Result result = CompileHarness.compile(sources);
        assertFalse(result.success);
        assertTrue(result.errors.toString(), result.hasError("p.I_Dispatch exists as source; delete it"));
        assertTrue(result.generated.isEmpty());
    }

    @Test
    public void listenerOfImplementedProvider() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.I", provider("@Probe void a();\n@Probe void b();"));
        sources.put("p.C", """
                package p;
                %s
                public class C implements I {
                 public void a() { }
                 public void b() { }
                 @ProbeListener("p.I:p.I:x:a") public void onA() { }
                 @ProbeListener("other:other:other:a") public void onOther() { }
                }
                """.formatted(IMPORT));
        CompileHarness.Result result = CompileHarness.compile(sources);
        assertFalse(result.success);
        assertEquals(List.of("p.C.onA: @ProbeListener(\"p.I:p.I:x:a\") duplicates the probe of p.I, which p.C implements; remove it"),
                result.errors);
    }

    @Test
    public void listenerOfOtherProviderIsLegal() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.I", provider("@Probe void a();"));
        sources.put("p.C", """
                package p;
                %s
                public class C {
                 @ProbeListener("p.I:p.I:x:a") public void onA() { }
                }
                """.formatted(IMPORT));
        CompileHarness.Result result = CompileHarness.compile(sources);
        assertTrue(result.errors.toString(), result.success);
    }

    @Test
    public void listenerOfAProviderImplementedByTheSuperclassIsRejected() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.I", provider("@Probe void a();"));
        sources.put("p.C", """
                package p;
                public class C implements I {
                 public void a() { }
                }
                """);
        sources.put("p.D", """
                package p;
                %s
                public class D extends C {
                 @ProbeListener("p.I:p.I:x:a") @Override public void a() { }
                }
                """.formatted(IMPORT));
        CompileHarness.Result result = CompileHarness.compile(sources);
        assertFalse(result.success);
        assertEquals(List.of("p.D.a: @ProbeListener(\"p.I:p.I:x:a\") duplicates the probe of p.I, which p.D implements; remove it"),
                result.errors);
    }

    @Test
    public void listenerOfAnImplementedProviderIsRejectedWhateverItsSignature() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.I", provider("@Probe void a(@ProbeParam(\"n\") int n);"));
        sources.put("p.C", """
                package p;
                %s
                public class C implements I {
                 public void a(int n) { }
                 @ProbeListener("p.I:p.I:x:a") public void onA(@ProbeParam("n") String n) { }
                }
                """.formatted(IMPORT));
        CompileHarness.Result result = CompileHarness.compile(sources);
        assertFalse(result.success);
        assertEquals(List.of("p.C.onA: @ProbeListener(\"p.I:p.I:x:a\") duplicates the probe of p.I, which p.C implements; remove it"),
                result.errors);
    }

    /** Current behaviour: the rule matches whole probe strings, so a misspelled probe of an implemented provider builds. */
    @Test
    public void misspelledProbeOfAnImplementedProviderBuilds() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("p.I", provider("@Probe void a();"));
        sources.put("p.C", """
                package p;
                %s
                public class C implements I {
                 public void a() { }
                 @ProbeListener("p.I:p.I:x:aa") public void onA() { }
                }
                """.formatted(IMPORT));
        CompileHarness.Result result = CompileHarness.compile(sources);
        assertTrue(result.errors.toString(), result.success);
    }

    @Test
    public void defaultPackage() throws IOException {
        CompileHarness.Result result = CompileHarness.compile("I", """
                %s
                @ProbeProvider public interface I {
                 @Probe void a();
                }
                """.formatted(IMPORT));
        assertRejected(result, "I: a @ProbeProvider interface must be in a named package");
    }

    @Test
    public void classesAreRejected() throws IOException {
        CompileHarness.Result result = CompileHarness.compile("p.K", """
                package p;
                %s
                @ProbeProvider public class K {
                 @Probe public void a() { }
                }
                """.formatted(IMPORT));
        assertRejected(result, "p.K: a @ProbeProvider must be a top-level interface; probe provider classes were"
                + " served by the Flashlight agent, which was removed");
    }
}
