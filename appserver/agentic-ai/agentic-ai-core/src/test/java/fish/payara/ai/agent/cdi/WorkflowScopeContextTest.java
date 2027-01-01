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
package fish.payara.ai.agent.cdi;

import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class WorkflowScopeContextTest {

    private final WorkflowScopeContext context = new WorkflowScopeContext();
    private final List<Object> seenInPreDestroy = new ArrayList<>();

    @After
    public void deactivateLeftoverFrames() {
        while (context.isActive()) {
            context.deactivate();
        }
    }

    @Test
    public void preDestroyCanUseAnotherBeanOfItsWorkflow() {
        TestBean helper = new TestBean(() -> "helper");
        context.activate();
        context.get(helper, new TestCreationalContext<>());
        context.get(beanReadingInPreDestroy(helper), new TestCreationalContext<>());

        context.deactivate();

        assertEquals(List.of("helper"), seenInPreDestroy);
        assertFalse(context.isActive());
    }

    @Test
    public void preDestroyOfNestedWorkflowUsesItsOwnBeanNotTheEnclosingOne() {
        List<String> created = new ArrayList<>(List.of("outer-helper", "inner-helper"));
        TestBean helper = new TestBean(() -> created.remove(0));

        context.activate();
        context.get(helper, new TestCreationalContext<>());

        context.activate();
        context.get(helper, new TestCreationalContext<>());
        context.get(beanReadingInPreDestroy(helper), new TestCreationalContext<>());
        context.deactivate();

        assertEquals(List.of("inner-helper"), seenInPreDestroy);
        assertEquals("outer-helper", context.get(helper));
    }

    /** A bean whose destruction looks up {@code other} in the workflow context, as a {@code @PreDestroy} would. */
    private TestBean beanReadingInPreDestroy(TestBean other) {
        return new TestBean(Object::new, instance -> seenInPreDestroy.add(context.get(other)));
    }

    private static final class TestBean implements Contextual<Object> {
        private final Supplier<Object> factory;
        private final Consumer<Object> onDestroy;

        TestBean(Supplier<Object> factory) {
            this(factory, instance -> { });
        }

        TestBean(Supplier<Object> factory, Consumer<Object> onDestroy) {
            this.factory = factory;
            this.onDestroy = onDestroy;
        }

        @Override
        public Object create(CreationalContext<Object> creationalContext) {
            return factory.get();
        }

        @Override
        public void destroy(Object instance, CreationalContext<Object> creationalContext) {
            onDestroy.accept(instance);
        }
    }

    private static final class TestCreationalContext<T> implements CreationalContext<T> {
        @Override
        public void push(T incompleteInstance) {
        }

        @Override
        public void release() {
        }
    }
}
