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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;

/**
 * The validated shape of one {@code @ProbeProvider} interface. The probe order and the probe string
 * are those of {@code org.glassfish.flashlight.dispatch.ProbeDispatchers}.
 */

final class ProviderModel {

    private static final String STRING = "java.lang.String";

    /** Reference types besides String that a probe parameter may have, written fully qualified. */
    private static final Set<String> REFERENCE_TYPES = Set.of("java.lang.Throwable",
            "org.glassfish.grizzly.threadpool.ThreadPoolInfo");

    private static final String SUPPORTED = "int, long, String, boolean, java.lang.Throwable, "
            + "org.glassfish.grizzly.threadpool.ThreadPoolInfo";

    final String packageName;
    final String simpleName;
    final String qualifiedName;
    final List<ProbeModel> probes;

    private ProviderModel(String packageName, String simpleName, String qualifiedName, List<ProbeModel> probes) {
        this.packageName = packageName;
        this.simpleName = simpleName;
        this.qualifiedName = qualifiedName;
        this.probes = probes;
    }

    /** @return the model, or {@code null} after reporting at least one error */
    static ProviderModel build(ProcessingEnvironment env, SourceInspector inspector, TypeElement iface) {
        String qualifiedName = iface.getQualifiedName().toString();
        if (iface.getNestingKind() != NestingKind.TOP_LEVEL) {
            error(env, iface, qualifiedName + ": a @ProbeProvider interface must be top-level");
            return null;
        }
        if (env.getElementUtils().getPackageOf(iface).isUnnamed()) {
            error(env, iface, qualifiedName + ": a @ProbeProvider interface must be in a named package");
            return null;
        }
        boolean valid = true;
        List<ProbeModel> probes = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        ProbeProvider provider = iface.getAnnotation(ProbeProvider.class);
        String binaryName = env.getElementUtils().getBinaryName(iface).toString();

        for (Element member : env.getElementUtils().getAllMembers(iface)) {
            if (member.getKind() == ElementKind.METHOD && member.getEnclosingElement() != iface
                    && member.getAnnotation(Probe.class) != null && !member.getModifiers().contains(Modifier.STATIC)) {
                error(env, iface, qualifiedName + "." + member.getSimpleName() + ": declare the probe in "
                        + qualifiedName + " itself");
                valid = false;
            }
        }

        for (ExecutableElement method : ElementFilter.methodsIn(iface.getEnclosedElements())) {
            Probe probe = method.getAnnotation(Probe.class);
            if (probe == null) {
                continue;
            }
            ProbeModel model = probe(env, inspector, qualifiedName, method, probe);
            if (model == null) {
                valid = false;
                continue;
            }
            String probeString = probeString(provider, binaryName, iface.getSimpleName().toString(), method, probe);
            if (!seen.add(probeString)) {
                error(env, method, qualifiedName + ": probe " + probeString + " is declared twice");
                valid = false;
                continue;
            }
            probes.add(new ProbeModel(model.methodName(), probeString, model.types(), model.sortKey()));
        }
        if (!valid) {
            return null;
        }
        probes.sort(Comparator.comparing(ProbeModel::methodName).thenComparing(ProbeModel::sortKey));
        return new ProviderModel(env.getElementUtils().getPackageOf(iface).getQualifiedName().toString(),
                iface.getSimpleName().toString(), qualifiedName, probes);
    }

    private static ProbeModel probe(ProcessingEnvironment env, SourceInspector inspector, String owner,
            ExecutableElement method, Probe probe) {
        String prefix = owner + "." + method.getSimpleName() + ": ";
        boolean valid = true;
        if (!method.getTypeParameters().isEmpty()) {
            valid = fail(env, method, prefix + "type parameters not supported");
        }
        if (!method.getThrownTypes().isEmpty()) {
            valid = fail(env, method, prefix + "throws not supported");
        }
        if (method.isVarArgs()) {
            valid = fail(env, method, prefix + "varargs not supported");
        }
        if (probe.hidden()) {
            valid = fail(env, method, prefix + "hidden not supported");
        }
        if (probe.self()) {
            valid = fail(env, method, prefix + "self not supported");
        }
        if (probe.stateful() || probe.statefulReturn() || probe.statefulException()) {
            valid = fail(env, method, prefix + "stateful not supported");
        }
        if (method.getReturnType().getKind() != TypeKind.VOID) {
            valid = fail(env, method, prefix + "a probe method must return void");
        }
        if (!hasAllowedBody(inspector, method)) {
            valid = fail(env, method,
                    prefix + "a probe method must be abstract or a default method with an empty body");
        }

        List<String> types = new ArrayList<>();
        StringBuilder key = new StringBuilder();
        Set<String> names = new HashSet<>();
        for (VariableElement parameter : method.getParameters()) {
            String type = typeName(parameter.asType());
            if (type == null) {
                valid = fail(env, parameter, prefix + "parameter " + parameter.getSimpleName() + " has type "
                        + parameter.asType() + "; supported: " + SUPPORTED);
            } else {
                types.add(type);
                key.append(type.equals("String") ? STRING : type).append(',');
            }
            ProbeParam param = parameter.getAnnotation(ProbeParam.class);
            String name = param == null ? null : param.value();
            if (name == null || name.isEmpty() || name.startsWith("$") || !names.add(name)) {
                valid = fail(env, parameter, prefix + "parameter " + parameter.getSimpleName()
                        + " needs a unique @ProbeParam name not starting with $");
            }
        }
        return valid ? new ProbeModel(method.getSimpleName().toString(), null, types, key.toString()) : null;
    }

    private static boolean hasAllowedBody(SourceInspector inspector, ExecutableElement method) {
        Set<Modifier> modifiers = method.getModifiers();
        if (modifiers.contains(Modifier.ABSTRACT)) {
            return true;
        }
        return modifiers.contains(Modifier.DEFAULT) && inspector.hasEmptyBody(method);
    }

    /** @return the type as written in generated code, or {@code null} when unsupported */
    static String typeName(TypeMirror type) {
        switch (type.getKind()) {
            case INT:
                return "int";
            case LONG:
                return "long";
            case BOOLEAN:
                return "boolean";
            case DECLARED:
                Element element = ((DeclaredType) type).asElement();
                if (element instanceof TypeElement && ((TypeElement) element).getQualifiedName().contentEquals(STRING)) {
                    return "String";
                }
                if (element instanceof TypeElement) {
                    String name = ((TypeElement) element).getQualifiedName().toString();
                    if (REFERENCE_TYPES.contains(name)) {
                        return name;
                    }
                }
                return null;
            default:
                return null;
        }
    }

    /** The probe strings of the {@code @Probe} methods of the interface, from source or class file. */
    static Set<String> probeStrings(ProcessingEnvironment env, TypeElement iface) {
        Set<String> strings = new LinkedHashSet<>();
        ProbeProvider provider = iface.getAnnotation(ProbeProvider.class);
        String binaryName = env.getElementUtils().getBinaryName(iface).toString();
        for (ExecutableElement method : ElementFilter.methodsIn(iface.getEnclosedElements())) {
            Probe probe = method.getAnnotation(Probe.class);
            if (probe != null && !method.getModifiers().contains(Modifier.STATIC)) {
                strings.add(probeString(provider, binaryName, iface.getSimpleName().toString(), method, probe));
            }
        }
        return strings;
    }

    private static String probeString(ProbeProvider provider, String binaryName, String simpleName,
            ExecutableElement method, Probe probe) {
        return orDefault(provider.moduleProviderName(), binaryName) + ":"
                + orDefault(provider.moduleName(), binaryName) + ":"
                + orDefault(provider.probeProviderName(), simpleName) + ":"
                + orDefault(probe.name(), method.getSimpleName().toString());
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static boolean fail(ProcessingEnvironment env, Element element, String message) {
        error(env, element, message);
        return false;
    }

    static void error(ProcessingEnvironment env, Element element, String message) {
        env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
}
