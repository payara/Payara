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
 *  enclosed by brackets [] replaced with your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed under only the CDDL or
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

package fish.payara.jbatch;

import static fish.payara.opentracing.InstrumentationAttributes.BATCH_JOB_EXECUTION_ID;
import static fish.payara.opentracing.InstrumentationAttributes.BATCH_JOB_NAME;
import static fish.payara.opentracing.InstrumentationAttributes.BATCH_STATUS;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;

import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/** One span per JBatch job execution. A job execution is an entry point: it links to its submitter, never parents to it. */
final class JBatchTelemetry {
    private static final Logger LOGGER = Logger.getLogger(JBatchTelemetry.class.getName());

    /**
     * What the span needs to know about the execution: the job name and the execution id are read before the job
     * runs, the final batch status after it returned.
     */
    interface Execution {
        String jobName();
        long executionId();
        /** Final status name as given by BatchStatus.name(), or null if unknown. */
        String batchStatus();
    }

    private JBatchTelemetry() {
    }

    /**
     * The final status, or null if it cannot be read. This runs after the job returned normally: a problem of the
     * telemetry read must not turn a finished job into an error.
     */
    private static String statusOf(Execution execution) {
        try {
            return execution.batchStatus();
        } catch (RuntimeException e) {
            LOGGER.log(Level.FINE, "Could not read the batch status of the job execution, it is left out of the span", e);
            return null;
        }
    }

    private static void recordOutcome(Span span, String status) {
        if (status == null) {
            return;
        }
        span.setAttribute(BATCH_STATUS, status.toLowerCase(Locale.ROOT));
        if ("FAILED".equals(status)) {
            span.setStatus(StatusCode.ERROR, "batch job failed");
        }
    }

    /**
     * Runs the work unit inside a job span. {@code submitter} is the span context captured on the thread that
     * submitted the job (may be invalid). The job name and execution id of {@code execution} are read before
     * {@code work} runs, its final batch status after {@code work} returns.
     */
    static void run(Tracer tracer, SpanContext submitter, Execution execution, Runnable work) {
        String jobName = execution.jobName();
        var builder = tracer.spanBuilder("batch job " + jobName)
                .setSpanKind(SpanKind.INTERNAL)
                .setNoParent()
                .setAttribute(BATCH_JOB_NAME, jobName)
                .setAttribute(BATCH_JOB_EXECUTION_ID, execution.executionId());
        if (submitter.isValid()) {
            builder.addLink(submitter);
        }
        // The managed executor restores the submitter's context on this thread. The whole job runs from the root
        // context: the Request Tracing bridge decides from the ambient scope whether a span is a root, so a submitter
        // span still in flight would make it drop the job's trace, and an entry point does not inherit the submitting
        // request's baggage either.
        try (Scope detached = Context.root().makeCurrent()) {
            Span span = builder.startSpan();
            try (Scope ignored = span.makeCurrent()) {
                work.run();
                // read only after a normal return: if the work threw, the status may not be set and must not mask the failure
                if (span.isRecording()) {
                    recordOutcome(span, statusOf(execution));
                }
            } catch (RuntimeException | Error t) {
                span.recordException(t);
                span.setStatus(StatusCode.ERROR);
                throw t;
            } finally {
                span.end();
            }
        }
    }
}
