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
package fish.payara.ai.agent.extension;

import fish.payara.ai.agent.cdi.WorkflowScopeContext;
import fish.payara.ai.agent.cdi.WorkflowScopeManager;
import fish.payara.ai.agent.engine.AgentMetadata;
import fish.payara.ai.agent.engine.PhaseMethod;
import fish.payara.ai.agent.engine.PhaseType;
import fish.payara.ai.agent.engine.ClassMethodOrder;
import fish.payara.ai.agent.engine.WorkflowEngine;
import fish.payara.ai.agent.llm.LargeLanguageModelImpl;
import fish.payara.ai.agent.llm.LlmBackend;
import fish.payara.ai.agent.llm.LlmBackendFactory;
import jakarta.ai.agent.Action;
import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Decision;
import jakarta.ai.agent.LargeLanguageModel;
import jakarta.ai.agent.OnException;
import jakarta.ai.agent.Outcome;
import jakarta.ai.agent.Trigger;
import jakarta.ai.agent.WorkflowScoped;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.BeforeShutdown;
import jakarta.enterprise.inject.spi.DefinitionException;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.enterprise.inject.spi.ProcessAnnotatedType;
import jakarta.enterprise.inject.spi.ProcessManagedBean;
import jakarta.enterprise.inject.spi.WithAnnotations;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.executable.ExecutableValidator;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.eclipse.microprofile.config.ConfigProvider;

/**
 * CDI portable extension that wires Jakarta Agentic AI agents into the runtime.
 * <p>
 * During bean discovery it finds {@code @Agent} classes, rewires their
 * {@code @Trigger} method (see {@link #processAgent}) and rejects agents whose
 * scope is neither {@code @WorkflowScoped} nor {@code @ApplicationScoped}; the
 * {@code @Agent} stereotype itself supplies {@code @WorkflowScoped} as the
 * default scope. After bean discovery it
 * registers the {@code @WorkflowScoped} context and one synthetic observer per
 * agent so that firing the trigger event drives the whole workflow through the
 * {@link WorkflowEngine}.
 */
public class AgenticAIExtension implements Extension {

    private final List<Class<?>> agentClasses = new ArrayList<>();
    private boolean appProvidesLlm = false;
    private ValidatorFactory validatorFactory;

    /**
     * Collects each {@code @Agent} class; the {@code @Agent} stereotype supplies
     * {@code @WorkflowScoped} as its default scope.
     * <p>
     * Removes {@code @Observes} from the {@code @Trigger} method, so the trigger
     * runs once, through the engine's observer, not a second time by the container.
     * <p>
     * Performance optimization: only called for {@code @Agent} classes, i.e. in
     * agentic apps.
     */
    <X> void processAgent(@Observes @WithAnnotations(Agent.class) ProcessAnnotatedType<X> processAnnotatedType) {
        var annotatedType = processAnnotatedType.getAnnotatedType();
        if (!annotatedType.isAnnotationPresent(Agent.class)) {
            return;
        }

        var xAnnotatedTypeConfigurator = processAnnotatedType.configureAnnotatedType();
        xAnnotatedTypeConfigurator
                .filterMethods(m -> m.isAnnotationPresent(Trigger.class))
                .forEach(m -> m.params()
                        .forEach(p -> p.remove(a -> a.annotationType().equals(Observes.class))));

        agentClasses.add(annotatedType.getJavaClass());
    }

    /**
     * Tracks whether the deployed application supplies its own
     * {@link LargeLanguageModel} bean.
     * <p>
     * Synthetic beans (such as the runtime's default LLM registered in
     * {@link #afterBeanDiscovery}) are not observed here, so only application
     * managed beans flip this flag. The result drives the self-vetoing default
     * LLM: if the application provides an {@code LargeLanguageModel} (e.g. the TCK
     * stub or a real LangChain4j-backed bean), Payara does not register its own,
     * avoiding an {@code AmbiguousResolutionException}.
     *
     * @param processManagedBean the managed bean being processed
     * @param <X>                the bean's Java type
     */
    <X> void watchForLlm(@Observes ProcessManagedBean<X> processManagedBean) {
        if (processManagedBean.getBean().getTypes().contains(LargeLanguageModel.class)) {
            appProvidesLlm = true;
        }
        validateAgentScope(processManagedBean);
    }

    /**
     * Registers the {@code @WorkflowScoped} context and, for each agent, an
     * observer that runs its workflow when the {@code @Trigger} event fires.
     * Agents whose trigger has no event type are skipped.
     * <p>
     * Registers a default {@link LargeLanguageModel} if the app doesn't provide
     * its own.
     * <p>
     * Performance optimization: the engine and validator are only created for
     * agentic apps. The LLM backend is created at deployment for agentic apps,
     * failing fast on a bad configuration.
     */
    void afterBeanDiscovery(@Observes AfterBeanDiscovery afterBeanDiscovery, BeanManager beanManager) {
        WorkflowScopeContext workflowScopeContext = new WorkflowScopeContext();
        afterBeanDiscovery.addContext(workflowScopeContext);

        if (!agentClasses.isEmpty()) {
            WorkflowScopeManager workflowScopeManager = new WorkflowScopeManager(workflowScopeContext);
            WorkflowEngine workflowEngine = new WorkflowEngine(beanManager, workflowScopeManager, resolveExecutableValidator());

            for (Class<?> agentClass : agentClasses) {
                AgentMetadata agentMetadata = buildMetadata(agentClass);
                Class<?> eventType = agentMetadata.getTriggerEventType();
                if (eventType == null) {
                    continue;
                }
                afterBeanDiscovery.addObserverMethod()
                        .beanClass(agentClass)
                        .observedType(eventType)
                        .notifyWith(eventContext -> workflowEngine.execute(agentMetadata, eventContext.getEvent()));
            }
        }

        if (!appProvidesLlm) {
            // the backend may be created later on another thread, so remember whose config to read
            ClassLoader applicationClassLoader = Thread.currentThread().getContextClassLoader();
            var llmBackend = new AtomicReference<LlmBackend>();
            Supplier<LlmBackend> backend = () -> llmBackend.updateAndGet(existing -> existing != null ? existing
                    : LlmBackendFactory.create(ConfigProvider.getConfig(applicationClassLoader)));
            if (!agentClasses.isEmpty()) {
                // fail the deployment on a bad LLM configuration
                backend.get();
            }
            afterBeanDiscovery.addBean()
                    .types(LargeLanguageModel.class, Object.class)
                    .scope(Dependent.class)
                    .createWith(creationalContext -> new LargeLanguageModelImpl(backend.get(), workflowScopeContext));
        }
    }

    void beforeShutdown(@Observes BeforeShutdown beforeShutdown) {
        if (validatorFactory != null) {
            validatorFactory.close();
            validatorFactory = null;
        }
    }

    /**
     * Scans an agent class and builds its validated {@link AgentMetadata}.
     * <p>
     * Collects the {@code @Trigger}, {@code @Decision}, {@code @Action},
     * {@code @Outcome} and {@code @OnException} methods across the agent's
     * class hierarchy (so phase methods inherited from a superclass participate),
     * then validates the agent's structure at deploy time, raising
     * {@link DefinitionException} when: a method declares more than one phase
     * annotation, there is more than one {@code @Trigger} or {@code @Outcome}, no
     * {@code @Trigger} at all, the {@code @Trigger} declares more than one event
     * parameter, a {@code @WorkflowScoped} agent declares a general
     * {@code @Observes} method outside the trigger, or phase ordering is
     * inconsistent. Phases are sorted into execution order and exception handlers
     * are sorted most-specific-first.
     */
    private AgentMetadata buildMetadata(Class<?> agentClass) {
        Map<String, Integer> declarationOrder = ClassMethodOrder.of(agentClass);
        List<PhaseMethod> phases = new ArrayList<>();
        List<Method> handlerMethods = new ArrayList<>();
        Method trigger = null;
        Method outcome = null;

        boolean applicationScoped = agentClass.isAnnotationPresent(ApplicationScoped.class);
        for (Method method : collectAgentMethods(agentClass)) {
            if (countPhaseAnnotations(method) > 1) {
                throw new DefinitionException("@Agent " + agentClass.getName() + " method "
                        + method.getName() + " cannot declare more than one phase annotation");
            }
            if (method.isAnnotationPresent(Trigger.class)) {
                if (trigger != null) {
                    throw new DefinitionException("@Agent " +  agentClass.getName() + " cannot have more than one @Trigger annotation");
                }
                if (countEventParameters(method) > 1) {
                    throw new DefinitionException("@Agent " + agentClass.getName()
                            + " @Trigger method cannot declare more than one event parameter");
                }
                trigger = method;
            } else if (method.isAnnotationPresent(Decision.class)) {
                phases.add(new PhaseMethod(method, PhaseType.DECISION));
            } else if (method.isAnnotationPresent(Action.class)) {
                phases.add(new PhaseMethod(method, PhaseType.ACTION));
            } else if (method.isAnnotationPresent(Outcome.class)) {
                if (outcome != null) {
                    throw new DefinitionException("@Agent " +  agentClass.getName() + " cannot have more than one @Outcome annotation");
                }
                outcome = method;
            } else if (method.isAnnotationPresent(OnException.class)) {
                handlerMethods.add(method);
            } else if (!applicationScoped && hasObservesParam(method)) {
                throw new DefinitionException(
                  "@WorkflowScoped @Agent " + agentClass.getName() + " cannot declare @Observes out of @Trigger"
                );
            }
        }

        if (trigger == null) {
            throw new DefinitionException(
                    "@Agent " + agentClass.getName() + " must declare @Trigger");
        }

        validateOrdering(phases, agentClass);
        sortPhases(phases, declarationOrder);
        sortHandlers(handlerMethods);

        return new AgentMetadata(agentClass, resolveAgentName(agentClass), trigger,
                extractTriggerEventType(trigger), phases, outcome, handlerMethods);
    }

    /**
     * Builds the {@link ExecutableValidator} used to validate phase-method
     * parameters. Returns {@code null} when no Bean Validation provider is
     * available, in which case the engine simply skips parameter validation.
     */
    private ExecutableValidator resolveExecutableValidator() {
        try {
            validatorFactory = Validation.buildDefaultValidatorFactory();
            return validatorFactory.getValidator().forExecutables();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean hasObservesParam(Method method) {
        for (Parameter parameter : method.getParameters()) {
            if (parameter.isAnnotationPresent(Observes.class)) return true;
        }
        return false;
    }

    /**
     * Collects the agent's methods across its class hierarchy, most-derived
     * first, so that phase methods inherited from a (possibly non-{@code @Agent})
     * superclass participate in the workflow. A method overridden in a subclass
     * shadows the superclass declaration, so an unannotated override correctly
     * drops an inherited phase.
     */
    private List<Method> collectAgentMethods(Class<?> agentClass) {
        List<Method> methods = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Class<?> c = agentClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                if (method.isSynthetic() || method.isBridge()) {
                    continue;
                }
                String signature = method.getName() + Arrays.toString(method.getParameterTypes());
                if (seen.add(signature)) {
                    methods.add(method);
                }
            }
        }
        return methods;
    }

    /**
     * Counts how many phase annotations ({@code @Trigger}, {@code @Decision},
     * {@code @Action}, {@code @Outcome}, {@code @OnException}) a method
     * declares. The specification allows at most one phase annotation per method.
     */
    private int countPhaseAnnotations(Method method) {
        int count = 0;
        if (method.isAnnotationPresent(Trigger.class)) count++;
        if (method.isAnnotationPresent(Decision.class)) count++;
        if (method.isAnnotationPresent(Action.class)) count++;
        if (method.isAnnotationPresent(Outcome.class)) count++;
        if (method.isAnnotationPresent(OnException.class)) count++;
        return count;
    }

    /**
     * Counts the event parameters of a {@code @Trigger} method, i.e. every
     * parameter that is not an injected {@link LargeLanguageModel}. The
     * specification permits at most one event parameter.
     */
    private int countEventParameters(Method method) {
        int count = 0;
        for (Parameter parameter : method.getParameters()) {
            if (!LargeLanguageModel.class.isAssignableFrom(parameter.getType())) {
                count++;
            }
        }
        return count;
    }

    /**
     * Determines the CDI event type that triggers the workflow.
     * <p>
     * Prefers a parameter explicitly annotated with {@code @Observes}; otherwise
     * falls back to the first parameter that is not a {@link LargeLanguageModel}.
     * Returns {@code null} when the trigger declares no event parameter.
     */
    private Class<?> extractTriggerEventType(Method trigger) {
        for (Parameter parameter : trigger.getParameters()) {
            if (parameter.isAnnotationPresent(Observes.class)) {
                return parameter.getType();
            }
        }
        for (Parameter parameter : trigger.getParameters()) {
            if (!LargeLanguageModel.class.isAssignableFrom(parameter.getType())) {
                return parameter.getType();
            }
        }
        return null;
    }

    private String resolveAgentName(Class<?> agentClass) {
        String name = agentClass.getAnnotation(Agent.class).name();
        if (name.isEmpty()) {
            String s = agentClass.getSimpleName();
            return Character.toLowerCase(s.charAt(0)) + s.substring(1);
        }
        return name;
    }

    private void sortHandlers(List<Method> handlerMethods) {
        handlerMethods.sort((a, b) -> {
            Class<?> aClass = findExceptionParamType(a);
            Class<?> bClass = findExceptionParamType(b);
            if (aClass == null || bClass == null) {
                return 0;
            } else if (aClass.isAssignableFrom(bClass)) {
                return 1;
            } else if (bClass.isAssignableFrom(aClass)) {
                return -1;
            } else  {
                return 0;
            }
        });
    }

    private Class<?> findExceptionParamType(Method method) {
        for (Class<?> pt : method.getParameterTypes()) {
            if (Throwable.class.isAssignableFrom(pt))  {
                 return pt;
            }
        }
        return null;
    }

    /**
     * Sorts phases into execution order.
     *
     * <p>When any phase carries an explicit ordering ({@code @Priority} or a
     * non-zero {@code order()}) the list is sorted by {@link PhaseMethod#getSortKey()}.
     * Otherwise phases are sorted by their source-file declaration order, obtained
     * from the class file's methods table via {@link ClassMethodOrder}. The
     * specification mandates declaration order when no explicit ordering is given
     * (AGENTICAI-ORCHESTRATION-BHV-002).</p>
     */
    private void sortPhases(List<PhaseMethod> phases, Map<String, Integer> declarationOrder) {
        if (phases.stream().anyMatch(PhaseMethod::isExplicitlyOrdered)) {
            phases.sort(Comparator.comparingInt(PhaseMethod::getSortKey));
        } else {
            phases.sort(Comparator.comparingInt(
                    p -> declarationOrder.getOrDefault(p.getMethod().getName(), Integer.MAX_VALUE)));
        }
    }

    private void validateOrdering(List<PhaseMethod> phases, Class<?> agentClass) {
        long explicit = phases.stream().filter(PhaseMethod::isExplicitlyOrdered).count();
        if (explicit > 0 && explicit < phases.size()) {
            throw new DefinitionException("Inconsistent order at @Agent " + agentClass.getName() +
                    ": all @Decision/@Action should declare @Priority or order or nothing.");
        }
    }

    /**
     * Rejects an {@code @Agent} bean whose effective scope is neither
     * {@code @WorkflowScoped} nor {@code @ApplicationScoped}, the two scopes the
     * specification supports.
     */
    private <X> void validateAgentScope(ProcessManagedBean<X> processManagedBean) {
        Class<?> beanClass = processManagedBean.getAnnotatedBeanClass().getJavaClass();
        if (!beanClass.isAnnotationPresent(Agent.class)) {
            return;
        }
        Class<? extends Annotation> scope = processManagedBean.getBean().getScope();
        if (scope != WorkflowScoped.class && scope != ApplicationScoped.class) {
            processManagedBean.addDefinitionError(new DefinitionException("@Agent " + beanClass.getName()
                    + " must be @WorkflowScoped or @ApplicationScoped, but is @" + scope.getSimpleName()));
        }
    }
}
