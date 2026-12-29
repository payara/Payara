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

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;

/**
 * Runs javac with the processor over in-memory sources. Two stub sources stand for the public API of
 * the flashlight dispatch package, so that this module does not depend on the framework.
 */
final class CompileHarness {

    static final String STUB_DISPATCH = """
            package org.glassfish.flashlight.dispatch;
            public abstract class AbstractProbeDispatch<T> {
              protected AbstractProbeDispatch() { }
              protected final T target() { return null; }
              protected abstract T pair(T first, T rest);
              protected T many(Object[] listeners) { return null; }
              protected static void listenerFailed(Object listener, Throwable failure) { }
            }
            """;

    static final String STUB_BRIDGE = """
            package org.glassfish.flashlight.dispatch;
            public abstract class AbstractClientBridge {
              protected AbstractClientBridge(Object client) { }
              protected boolean gate() { return true; }
              protected final void failed(Throwable failure) { }
            }
            """;

    static final class Result {
        final boolean success;
        final List<String> errors = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        /** Generated source files by simple file name, for example {@code Foo_Dispatch.java}. */
        final Map<String, String> generated = new LinkedHashMap<>();

        Result(boolean success) {
            this.success = success;
        }

        boolean hasError(String message) {
            return errors.contains(message);
        }
    }

    private CompileHarness() {
    }

    /** @param sources qualified class name to source text */
    static Result compile(Map<String, String> sources) throws IOException {
        Map<String, String> all = new LinkedHashMap<>(sources);
        all.put("org.glassfish.flashlight.dispatch.AbstractProbeDispatch", STUB_DISPATCH);
        all.put("org.glassfish.flashlight.dispatch.AbstractClientBridge", STUB_BRIDGE);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        Path work = Files.createTempDirectory("dispatch-generator-test");
        Path generatedDir = Files.createDirectories(work.resolve("generated"));
        Path classesDir = Files.createDirectories(work.resolve("classes"));
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            files.setLocation(StandardLocation.SOURCE_OUTPUT, List.of(generatedDir.toFile()));
            files.setLocation(StandardLocation.CLASS_OUTPUT, List.of(classesDir.toFile()));
            List<JavaFileObject> units = new ArrayList<>();
            all.forEach((name, text) -> units.add(new Source(name, text)));
            String classPath = Path.of(ProbeProvider.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toString();
            JavaCompiler.CompilationTask task = compiler.getTask(null, files, diagnostics,
                    Arrays.asList("-classpath", classPath), null, units);
            task.setProcessors(List.of(new ProbeDispatchProcessor()));
            Result result = new Result(task.call());
            for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR) {
                    result.errors.add(d.getMessage(null));
                } else if (d.getKind() == Diagnostic.Kind.NOTE) {
                    result.notes.add(d.getMessage(null));
                }
            }
            try (Stream<Path> found = Files.walk(generatedDir)) {
                for (Path file : (Iterable<Path>) found.filter(Files::isRegularFile)
                        .sorted(Comparator.naturalOrder())::iterator) {
                    result.generated.put(file.getFileName().toString(), Files.readString(file));
                }
            }
            return result;
        } catch (java.net.URISyntaxException e) {
            throw new IOException(e);
        }
    }

    static Result compile(String name, String source) throws IOException {
        return compile(Map.of(name, source));
    }

    private static final class Source extends SimpleJavaFileObject {
        private final String text;

        Source(String className, String text) {
            super(URI.create("string:///" + className.replace('.', '/') + ".java"), Kind.SOURCE);
            this.text = text;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }
    }
}
