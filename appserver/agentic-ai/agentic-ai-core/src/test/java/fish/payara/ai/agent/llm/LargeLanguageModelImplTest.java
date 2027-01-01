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
package fish.payara.ai.agent.llm;

import fish.payara.ai.agent.cdi.WorkflowContextProvider;
import fish.payara.ai.agent.cdi.WorkflowScopeContext;
import fish.payara.ai.agent.cdi.WorkflowScopeManager;
import jakarta.enterprise.concurrent.spi.ThreadContextRestorer;
import jakarta.enterprise.concurrent.spi.ThreadContextSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LargeLanguageModelImplTest {

    private final WorkflowScopeContext contextOfAppA = new WorkflowScopeContext();
    private final WorkflowScopeContext contextOfAppB = new WorkflowScopeContext();
    private final RecordingBackend backendOfAppA = new RecordingBackend();
    private final RecordingBackend backendOfAppB = new RecordingBackend();
    private final LargeLanguageModelImpl llmOfAppA = new LargeLanguageModelImpl(backendOfAppA, contextOfAppA);
    private final LargeLanguageModelImpl llmOfAppB = new LargeLanguageModelImpl(backendOfAppB, contextOfAppB);

    @Test
    public void conversationIsKeptWithinAWorkflow() {
        inWorkflowOf(contextOfAppA, () -> {
            llmOfAppA.query("first");
            llmOfAppA.query("second");
        });

        assertEquals(List.of("user:first", "assistant:reply", "user:second"), backendOfAppA.lastConversation);
    }

    @Test
    public void anotherApplicationCalledOnTheSameThreadDoesNotSeeTheConversation() {
        inWorkflowOf(contextOfAppA, () -> {
            llmOfAppA.query("crossapp:SECRET-OF-APP-A");
            // e.g. app A calls a remote EJB of app B, which stays on the same thread
            assertFalse(contextOfAppB.isActive());
            llmOfAppB.query("question-from-app-b");
        });

        assertEquals(List.of("user:question-from-app-b"), backendOfAppB.lastConversation);
    }

    @Test
    public void queryFromAManagedExecutorContinuesTheWorkflowConversation() {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            inWorkflowOf(contextOfAppA, () -> {
                llmOfAppA.query("first");
                runAsManagedTask(executor, () -> llmOfAppA.query("second"));
                llmOfAppA.query("third");
            });
        } finally {
            executor.shutdownNow();
        }

        assertEquals(List.of("user:first", "assistant:reply", "user:second", "assistant:reply", "user:third"),
                backendOfAppA.lastConversation);
    }

    @Test
    public void concurrentQueriesOfAWorkflowKeepEachExchangeTogether() {
        int tasks = 20;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            inWorkflowOf(contextOfAppA, () -> {
                ThreadContextSnapshot workflow = new WorkflowContextProvider().currentContext(Map.of());
                List<CompletableFuture<Void>> queries = new ArrayList<>();
                for (int i = 0; i < tasks; i++) {
                    String prompt = "q" + i;
                    queries.add(CompletableFuture.runAsync(() -> inContext(workflow, () -> llmOfAppA.query(prompt)),
                            executor));
                }
                queries.forEach(CompletableFuture::join);
                llmOfAppA.query("last");
            });
        } finally {
            executor.shutdownNow();
        }

        List<String> conversation = backendOfAppA.lastConversation;
        assertEquals(2 * tasks + 1, conversation.size());
        for (int i = 0; i < conversation.size(); i++) {
            assertTrue(conversation.get(i), conversation.get(i).startsWith(i % 2 == 0 ? "user:" : "assistant:"));
        }
    }

    /** Runs a task on the executor the way a managed executor does, propagating the workflow context. */
    private static void runAsManagedTask(ExecutorService executor, Runnable task) {
        ThreadContextSnapshot workflow = new WorkflowContextProvider().currentContext(Map.of());
        try {
            executor.submit(() -> inContext(workflow, task)).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void inContext(ThreadContextSnapshot snapshot, Runnable task) {
        ThreadContextRestorer restorer = snapshot.begin();
        try {
            task.run();
        } finally {
            restorer.endContext();
        }
    }

    private static void inWorkflowOf(WorkflowScopeContext context, Runnable workflow) {
        WorkflowScopeManager manager = new WorkflowScopeManager(context);
        manager.activate();
        try {
            workflow.run();
        } finally {
            manager.deactivate();
        }
    }

    private static final class RecordingBackend implements LlmBackend {
        volatile List<String> lastConversation;

        @Override
        public String chat(String systemPrompt, List<Turn> conversation) {
            lastConversation = conversation.stream().map(turn -> turn.role() + ":" + turn.content()).toList();
            return "reply";
        }
    }
}
