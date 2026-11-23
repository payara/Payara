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

import com.sun.source.tree.MethodTree;
import com.sun.source.util.Trees;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.tools.Diagnostic;

/** Source-level questions that the language model cannot answer; javac only, answers "yes" elsewhere. */
final class SourceInspector {

    private final ProcessingEnvironment env;
    private final Trees trees;

    SourceInspector(ProcessingEnvironment env) {
        this.env = env;
        Trees found = null;
        try {
            found = Trees.instance(env);
        } catch (IllegalArgumentException | LinkageError e) {
            env.getMessager().printMessage(Diagnostic.Kind.NOTE,
                    "Probe method bodies are not checked: com.sun.source Trees is not available");
        }
        this.trees = found;
    }

    /** @return false only when the source of the method is known and has statements in its body */
    boolean hasEmptyBody(ExecutableElement method) {
        if (trees == null) {
            return true;
        }
        MethodTree tree = trees.getTree(method);
        if (tree == null) {
            return true;
        }
        return tree.getBody() == null || tree.getBody().getStatements().isEmpty();
    }

    /** @return whether the element is declared by a source file of this compilation */
    boolean isSource(Element element) {
        return trees == null ? element != null : element != null && trees.getPath(element) != null;
    }
}
