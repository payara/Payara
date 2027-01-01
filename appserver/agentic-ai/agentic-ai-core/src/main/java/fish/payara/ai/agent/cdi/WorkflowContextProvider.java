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

import jakarta.enterprise.concurrent.spi.ThreadContextProvider;
import jakarta.enterprise.concurrent.spi.ThreadContextRestorer;
import jakarta.enterprise.concurrent.spi.ThreadContextSnapshot;

import java.util.Deque;
import java.util.Map;

/**
 * Propagates the workflow context to tasks that agent logic submits to a managed
 * executor, so that a task continues the workflow it was submitted from: it sees
 * the same {@code @WorkflowScoped} beans and the same {@code LargeLanguageModel}
 * conversation.
 * <p>
 * Managed executors propagate third-party thread contexts unless configured
 * otherwise, and the runtime discovers this provider through the
 * {@link java.util.ServiceLoader}.
 */
public class WorkflowContextProvider implements ThreadContextProvider {

    /** The thread context type name of the workflow context. */
    public static final String WORKFLOW = "Workflow";

    @Override
    public ThreadContextSnapshot currentContext(Map<String, String> props) {
        return install(WorkflowScopeContext.copyFrames());
    }

    @Override
    public ThreadContextSnapshot clearedContext(Map<String, String> props) {
        return install(null);
    }

    @Override
    public String getThreadContextType() {
        return WORKFLOW;
    }

    private static ThreadContextSnapshot install(Deque<WorkflowScopeContext.Frame> frames) {
        return () -> {
            Deque<WorkflowScopeContext.Frame> previous = WorkflowScopeContext.replaceFrames(frames);
            ThreadContextRestorer restorer = () -> WorkflowScopeContext.replaceFrames(previous);
            return restorer;
        };
    }
}
