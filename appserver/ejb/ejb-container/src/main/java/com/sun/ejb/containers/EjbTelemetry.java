/*
 *
 *  DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *  Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *  The contents of this file are subject to the terms of either the GNU
 *  General Public License Version 2 only ("GPL") or the Common Development
 *  and Distribution License("CDDL") (collectively, the "License").  You
 *  may not use this file except in compliance with the License.  You can
 *  obtain a copy of the License at
 *  https://github.com/payara/Payara/blob/main/LICENSE.txt
 *  See the License for the specific
 *  language governing permissions and limitations under the License.
 *
 *  When distributing the software, include this License Header Notice in each
 *  file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *  GPL Classpath Exception:
 *  The Payara Foundation designates this particular file as subject to the "Classpath"
 *  exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *  file that accompanied this code.
 *
 *  Modifications:
 *  If applicable, add the following below the License Header, with the fields
 *  enclosed by brackets [] replaced by your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed by only the CDDL or
 *  only the GPL Version 2, indicate your decision by adding "[Contributor]
 *  elects to include this software in this distribution under the [CDDL or GPL
 *  Version 2] license."  If you don't indicate a single choice of license, a
 *  recipient has the option to distribute your version of this file under
 *  either the CDDL, the GPL Version 2 or to extend the choice of license to
 *  its licensees as provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */
package com.sun.ejb.containers;

import com.sun.ejb.EjbInvocation;
import fish.payara.opentracing.InstrumentationAttributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;

import jakarta.ejb.ScheduleExpression;
import java.lang.reflect.InvocationTargetException;

/**
 * One INTERNAL span per container-managed transaction or timer callback of an EJB invocation.
 */
final class EjbTelemetry {

    private EjbTelemetry() {
    }

    /**
     * A timer callback always gets a span. Otherwise only a call that started a container-managed
     * transaction does, and never an MDB delivery (it has its own CONSUMER span).
     */
    static boolean traced(EjbInvocation inv) {
        // Home create/find calls stay untraced by design. Every JAX-WS EJB endpoint, with or without @WithSpan, is
        // skipped: it already owns a SERVER span that @WithSpan enriches through Span.current(), so no second span may
        // become current there. (A @Stateless JAX-RS resource still gets its JAX-RS span plus this transaction span.)
        return inv.isTimerCallback
                || (inv.startedContainerTx && !inv.isMessageDriven && !inv.isHome && !inv.isWebService);
    }

    /**
     * Starts and activates the span. A timer callback is an entry point and gets an explicit
     * "no parent" so stale thread context cannot become its parent.
     *
     * @param automatic timer only: true for @Schedule; null for other calls
     * @param schedule  timer only: calendar expression; null when not a calendar timer
     */
    static Started start(Tracer tracer, Class<?> beanClass, String method, boolean entryPoint,
            Boolean automatic, String schedule) {
        SpanBuilder builder = tracer.spanBuilder(beanClass.getSimpleName() + "." + method)
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute(InstrumentationAttributes.CODE_FUNCTION_NAME, beanClass.getName() + "." + method);
        if (automatic != null) {
            builder.setAttribute(InstrumentationAttributes.EJB_TIMER_AUTOMATIC, automatic);
        }
        if (schedule != null) {
            builder.setAttribute(InstrumentationAttributes.EJB_TIMER_SCHEDULE, schedule);
        }
        if (entryPoint) {
            builder.setNoParent();
        }
        Span span = builder.startSpan();
        return new Started(span, span.makeCurrent());
    }

    /** Records the failure (unwrapped) as exception and ERROR, then closes the scope and ends the span. */
    static void end(Span span, Scope scope, Throwable failure) {
        try {
            if (failure != null) {
                span.recordException(unwrap(failure));
                span.setStatus(StatusCode.ERROR);
            }
        } finally {
            try {
                scope.close();
            } finally {
                span.end();
            }
        }
    }

    /** The timeout will be redelivered: the callback did not succeed. */
    static void markRedelivery(Span span) {
        if (span != null) {
            span.setStatus(StatusCode.ERROR);
        }
    }

    static String scheduleToString(ScheduleExpression e) {
        return String.join(" ", e.getSecond(), e.getMinute(), e.getHour(), e.getDayOfMonth(), e.getMonth(),
                e.getDayOfWeek(), e.getYear());
    }

    static Throwable unwrap(Throwable t) {
        while ((t instanceof InvocationTargetException || t instanceof BaseContainer.PreInvokeException)
                && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    static final class Started {
        final Span span;
        final Scope scope;

        Started(Span span, Scope scope) {
            this.span = span;
            this.scope = scope;
        }
    }
}
