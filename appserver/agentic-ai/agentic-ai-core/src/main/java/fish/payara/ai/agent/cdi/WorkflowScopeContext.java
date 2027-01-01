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

import jakarta.ai.agent.WorkflowScoped;
import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.context.spi.AlterableContext;
import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;

import java.lang.annotation.Annotation;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * CDI {@link AlterableContext} backing the {@code @WorkflowScoped} normal scope.
 * <p>
 * Bean instances are stored per thread in a {@link ThreadLocal} so that each
 * workflow invocation — which runs on its own thread — gets an isolated set of
 * {@code @WorkflowScoped} beans. The context is activated before a workflow
 * starts and deactivated when it ends (see {@link WorkflowScopeManager}); while
 * inactive, any bean access raises {@link ContextNotActiveException}.
 * <p>
 * A phase may fire an event that starts another workflow on the same thread.
 * Each activation therefore pushes its own frame onto a per-thread stack: the
 * nested workflow gets fresh beans and attributes, and deactivating it pops its
 * frame and leaves the enclosing workflow's frame intact.
 */
public class WorkflowScopeContext implements AlterableContext {
    private static final ThreadLocal<Deque<Frame>> FRAMES = new ThreadLocal<>();

    /**
     * The beans and attributes of one workflow execution.
     */
    private record Frame(Map<Contextual<?>, BeanInstance<?>> beans, Map<Object, Object> attributes) {
        Frame() {
            this(new HashMap<>(), new HashMap<>());
        }
    }

    /**
     * Returns the attributes of the innermost workflow active on this thread, or
     * {@code null} when no workflow is active.
     */
    public static Map<Object, Object> currentAttributes() {
        Frame frame = currentFrame();
        return frame == null ? null : frame.attributes();
    }

    @Override
    public Class<? extends Annotation> getScope() {
        return WorkflowScoped.class;
    }

    /**
     * Returns the contextual instance for the current workflow, creating and
     * storing it on first access.
     *
     * @return the existing instance, or a newly created one if none exists yet
     * @throws ContextNotActiveException if no workflow context is active on this thread
     */
    @Override
    public <T> T get(Contextual<T> contextual, CreationalContext<T> creationalContext) {
        Map<Contextual<?>, BeanInstance<?>> map = currentBeans();
        BeanInstance<T> existing = (BeanInstance<T>) map.get(contextual);
        if (existing != null) {
            return existing.instance;
        }
        T instance = contextual.create(creationalContext);
        map.put(contextual, new BeanInstance<>(contextual, instance, creationalContext));
        return instance;
    }

    @Override
    public <T> T get(Contextual<T> contextual) {
        BeanInstance<T> bi = (BeanInstance<T>) currentBeans().get(contextual);
        return bi == null ? null : bi.instance;
    }

    @Override
    public boolean isActive() {
        return currentFrame() != null;
    }

    @Override
    public void destroy(Contextual<?> contextual) {
        Frame frame = currentFrame();
        if (frame == null) {
            return;
        }
        BeanInstance<?> bi = frame.beans().remove(contextual);
        if (bi != null) {
            bi.destroy();
        }
    }

    /**
     * Activates a fresh, empty workflow context for the current thread, nested
     * inside the workflow already active on it, if any. Must be called before a
     * workflow starts using {@code @WorkflowScoped} beans.
     */
    void activate() {
        Deque<Frame> frames = FRAMES.get();
        if (frames == null) {
            frames = new ArrayDeque<>();
            FRAMES.set(frames);
        }
        frames.push(new Frame());
    }

    /**
     * Destroys every bean held in the innermost workflow context (invoking their
     * {@code @PreDestroy} callbacks) and detaches it from the thread, making the
     * enclosing workflow's context current again. Called when the workflow ends,
     * on success or failure.
     */
    void deactivate() {
        Deque<Frame> frames = FRAMES.get();
        if (frames == null) {
            return;
        }
        Frame frame = frames.peek();
        try {
            if (frame != null) {
                // destroyed while the frame is still current, so a @PreDestroy can use the workflow's other beans
                frame.beans().values().forEach(BeanInstance::destroy);
            }
        } finally {
            frames.poll();
            if (frames.isEmpty()) {
                FRAMES.remove();
            }
        }
    }

    private static Frame currentFrame() {
        Deque<Frame> frames = FRAMES.get();
        return frames == null ? null : frames.peek();
    }

    private Map<Contextual<?>, BeanInstance<?>> currentBeans() {
        Frame frame = currentFrame();
        if (frame == null) {
            throw new ContextNotActiveException(
                    "WorkflowScoped context is not active on this thread");
        }
        return frame.beans();
    }
}
