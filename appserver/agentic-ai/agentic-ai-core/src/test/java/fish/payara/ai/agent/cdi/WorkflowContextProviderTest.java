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

import jakarta.enterprise.concurrent.spi.ThreadContextRestorer;
import jakarta.enterprise.concurrent.spi.ThreadContextSnapshot;
import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WorkflowContextProviderTest {

    private final WorkflowScopeContext context = new WorkflowScopeContext();
    private final WorkflowContextProvider provider = new WorkflowContextProvider();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @After
    public void cleanUp() {
        executor.shutdownNow();
        while (context.isActive()) {
            context.deactivate();
        }
    }

    @Test
    public void taskSeesTheWorkflowScopedBeansOfTheWorkflowItWasSubmittedFrom() throws Exception {
        Contextual<Object> bean = new SimpleBean();
        context.activate();
        Object inWorkflow = context.get(bean, new NoOpCreationalContext<>());

        ThreadContextSnapshot snapshot = provider.currentContext(Map.of());
        Object inTask = executor.submit(() -> {
            ThreadContextRestorer restorer = snapshot.begin();
            try {
                return context.get(bean, new NoOpCreationalContext<>());
            } finally {
                restorer.endContext();
            }
        }).get(10, TimeUnit.SECONDS);

        assertSame(inWorkflow, inTask);
        assertFalse("the executor thread keeps no workflow after the task",
                executor.submit(context::isActive).get(10, TimeUnit.SECONDS));
        assertTrue(context.isActive());
    }

    @Test
    public void clearedContextHidesTheWorkflow() throws Exception {
        context.activate();
        ThreadContextSnapshot cleared = provider.clearedContext(Map.of());

        ThreadContextRestorer restorer = cleared.begin();
        try {
            assertFalse(context.isActive());
        } finally {
            restorer.endContext();
        }
        assertTrue(context.isActive());
    }

    private static final class SimpleBean implements Contextual<Object> {
        @Override
        public Object create(CreationalContext<Object> creationalContext) {
            return new Object();
        }

        @Override
        public void destroy(Object instance, CreationalContext<Object> creationalContext) {
        }
    }

    private static final class NoOpCreationalContext<T> implements CreationalContext<T> {
        @Override
        public void push(T incompleteInstance) {
        }

        @Override
        public void release() {
        }
    }
}
