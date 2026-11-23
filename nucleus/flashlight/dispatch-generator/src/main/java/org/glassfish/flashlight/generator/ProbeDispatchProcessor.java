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
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import org.glassfish.external.probe.provider.annotations.ProbeListener;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;

/**
 * Generates {@code <Name>_Dispatch} and {@code <Name>_ClientBridge} for every top-level interface
 * annotated with {@code @ProbeProvider}, and fails the build for a {@code @ProbeProvider} class (only
 * interfaces are served) and for a class that listens, with {@code @ProbeListener}, to a probe of an
 * interface it implements.
 */

@SupportedAnnotationTypes({"org.glassfish.external.probe.provider.annotations.ProbeProvider",
        "org.glassfish.external.probe.provider.annotations.ProbeListener"})
public final class ProbeDispatchProcessor extends AbstractProcessor {

    private SourceInspector inspector;

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (inspector == null) {
            inspector = new SourceInspector(processingEnv);
        }
        for (Element element : roundEnv.getElementsAnnotatedWith(ProbeProvider.class)) {
            if (element.getKind() == ElementKind.INTERFACE) {
                generate((TypeElement) element);
            } else if (element instanceof TypeElement) {
                ProviderModel.error(processingEnv, element, ((TypeElement) element).getQualifiedName()
                        + ": a @ProbeProvider must be a top-level interface; probe provider classes were served by"
                        + " the Flashlight agent, which was removed");
            }
        }
        checkListeners(roundEnv);
        return false;
    }

    private void generate(TypeElement iface) {
        ProviderModel model = ProviderModel.build(processingEnv, inspector, iface);
        if (model == null) {
            return;
        }
        String dispatchName = model.qualifiedName + "_Dispatch";
        String bridgeName = model.qualifiedName + "_ClientBridge";
        boolean clash = false;
        for (String name : new String[] {dispatchName, bridgeName}) {
            TypeElement existing = processingEnv.getElementUtils().getTypeElement(name);
            if (inspector.isSource(existing)) {
                ProviderModel.error(processingEnv, iface,
                        model.qualifiedName + name.substring(model.qualifiedName.length()) + " exists as source; delete it");
                clash = true;
            }
        }
        if (clash) {
            return;
        }
        write(dispatchName, iface, DispatchWriter.write(model));
        write(bridgeName, iface, BridgeWriter.write(model));
    }

    private void write(String className, TypeElement origin, String text) {
        try {
            try (Writer writer = processingEnv.getFiler().createSourceFile(className, origin).openWriter()) {
                writer.write(text);
            }
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    className + ": cannot write the generated source: " + e, origin);
        }
    }

    private void checkListeners(RoundEnvironment roundEnv) {
        Map<TypeElement, Set<ExecutableElement>> byClass = new LinkedHashMap<>();
        for (Element element : roundEnv.getElementsAnnotatedWith(ProbeListener.class)) {
            if (element.getKind() == ElementKind.METHOD && element.getEnclosingElement() instanceof TypeElement) {
                TypeElement owner = (TypeElement) element.getEnclosingElement();
                if (owner.getKind() != ElementKind.INTERFACE) {
                    byClass.computeIfAbsent(owner, k -> new LinkedHashSet<>()).add((ExecutableElement) element);
                }
            }
        }
        for (Map.Entry<TypeElement, Set<ExecutableElement>> entry : byClass.entrySet()) {
            TypeElement owner = entry.getKey();
            Map<String, TypeElement> implemented = new LinkedHashMap<>();
            collectProviders(owner, implemented, new LinkedHashSet<>());
            for (ExecutableElement method : entry.getValue()) {
                String probe = method.getAnnotation(ProbeListener.class).value();
                TypeElement provider = implemented.get(probe);
                if (provider != null) {
                    ProviderModel.error(processingEnv, method, owner.getQualifiedName() + "." + method.getSimpleName()
                            + ": @ProbeListener(\"" + probe + "\") duplicates the probe of "
                            + provider.getQualifiedName() + ", which " + owner.getQualifiedName()
                            + " implements; remove it");
                }
            }
        }
    }

    /** Probe string to the {@code @ProbeProvider} interface among all supertypes of the type. */
    private void collectProviders(TypeElement type, Map<String, TypeElement> providers, Set<String> seen) {
        List<? extends TypeMirror> supertypes = processingEnv.getTypeUtils().directSupertypes(type.asType());
        for (TypeMirror supertype : supertypes) {
            Element element = processingEnv.getTypeUtils().asElement(supertype);
            if (!(element instanceof TypeElement) || !seen.add(((TypeElement) element).getQualifiedName().toString())) {
                continue;
            }
            TypeElement supertypeElement = (TypeElement) element;
            if (supertypeElement.getKind() == ElementKind.INTERFACE
                    && supertypeElement.getAnnotation(ProbeProvider.class) != null) {
                for (String probeString : ProviderModel.probeStrings(processingEnv, supertypeElement)) {
                    providers.putIfAbsent(probeString, supertypeElement);
                }
            }
            collectProviders(supertypeElement, providers, seen);
        }
    }
}
