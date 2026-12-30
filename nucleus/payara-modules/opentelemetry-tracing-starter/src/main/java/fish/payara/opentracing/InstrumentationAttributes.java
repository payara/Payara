/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *    Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *     The contents of this file are subject to the terms of either the GNU
 *     General Public License Version 2 only ("GPL") or the Common Development
 *     and Distribution License("CDDL") (collectively, the "License").  You
 *     may not use this file except in compliance with the License.  You can
 *     obtain a copy of the License at
 *     https://github.com/payara/Payara/blob/main/LICENSE.txt
 *     See the License for the specific
 *     language governing permissions and limitations under the License.
 *
 *     When distributing the software, include this License Header Notice in each
 *     file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *     GPL Classpath Exception:
 *     The Payara Foundation designates this particular file as subject to the "Classpath"
 *     exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *     file that accompanied this code.
 *
 *     Modifications:
 *     If applicable, add the following below the License Header, with the fields
 *     enclosed by brackets [] replaced by your own identifying information:
 *     "Portions Copyright [year] [name of copyright owner]"
 *
 *     Contributor(s):
 *     If you wish your version of this file to be governed by only the CDDL or
 *     only the GPL Version 2, indicate your decision by adding "[Contributor]
 *     elects to include this software in this distribution under the [CDDL or GPL
 *     Version 2] license."  If you don't indicate a single choice of license, a
 *     recipient has the option to distribute your version of this file under
 *     either the CDDL, the GPL Version 2 or to extend the choice of license to
 *     its licensees as provided above.  However, if you add GPL Version 2 code
 *     and therefore, elected the GPL Version 2 license, then the option applies
 *     only if the new code is made subject to such option by the copyright
 *     holder.
 */
package fish.payara.opentracing;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.semconv.CodeAttributes;

/**
 * Span attribute keys shared by Payara's instrumented subsystems. Keys defined by the semantic conventions are aliased,
 * the others use the {@code payara.} prefix.
 */
public final class InstrumentationAttributes {

    private InstrumentationAttributes() {
    }

    /** Fully qualified {@code Class.method} of the code that runs inside the span. */
    public static final AttributeKey<String> CODE_FUNCTION_NAME = CodeAttributes.CODE_FUNCTION_NAME;

    // Messaging attributes: semantic conventions 1.45.0 (in development). The incubating artifact is not a declared
    // dependency, so the keys are defined here.

    /** The messaging system: {@code jms}. */
    public static final AttributeKey<String> MESSAGING_SYSTEM = AttributeKey.stringKey("messaging.system");

    /** The kind of operation, for example {@code process} for a delivery to a consumer. */
    public static final AttributeKey<String> MESSAGING_OPERATION_TYPE = AttributeKey.stringKey("messaging.operation.type");

    /** The system-specific name of the operation. */
    public static final AttributeKey<String> MESSAGING_OPERATION_NAME = AttributeKey.stringKey("messaging.operation.name");

    /** The name of the queue or topic. Not set for temporary and anonymous destinations. */
    public static final AttributeKey<String> MESSAGING_DESTINATION_NAME = AttributeKey.stringKey("messaging.destination.name");

    /** True for a temporary queue or topic. */
    public static final AttributeKey<Boolean> MESSAGING_DESTINATION_TEMPORARY =
            AttributeKey.booleanKey("messaging.destination.temporary");

    /** The id the provider gave the message. */
    public static final AttributeKey<String> MESSAGING_MESSAGE_ID = AttributeKey.stringKey("messaging.message.id");

    /** The correlation id of the message. */
    public static final AttributeKey<String> MESSAGING_MESSAGE_CONVERSATION_ID =
            AttributeKey.stringKey("messaging.message.conversation_id");

    /** Event on the current span when a transaction was rolled back (by the application, a timeout or a failed commit). */
    public static final String TRANSACTION_ROLLBACK_EVENT = "payara.transaction.rollback";

    /** Transaction rollback event: true when the transaction timed out. */
    public static final AttributeKey<Boolean> TRANSACTION_TIMED_OUT = AttributeKey.booleanKey("payara.transaction.timed_out");

    /** EJB timer callback: true for an automatic ({@code @Schedule}) timer. */
    public static final AttributeKey<Boolean> EJB_TIMER_AUTOMATIC = AttributeKey.booleanKey("payara.ejb.timer.automatic");

    /** EJB timer callback: the calendar expression, calendar timers only. */
    public static final AttributeKey<String> EJB_TIMER_SCHEDULE = AttributeKey.stringKey("payara.ejb.timer.schedule");

    /** Jakarta Batch job execution: the job name. */
    public static final AttributeKey<String> BATCH_JOB_NAME = AttributeKey.stringKey("payara.batch.job.name");

    /** Jakarta Batch job execution: the execution id, as listed by {@code list-batch-job-executions} and {@code JobOperator}. */
    public static final AttributeKey<Long> BATCH_JOB_EXECUTION_ID = AttributeKey.longKey("payara.batch.job.execution_id");

    /** Jakarta Batch job execution: the final batch status, lowercase. Set when the job ends. */
    public static final AttributeKey<String> BATCH_STATUS = AttributeKey.stringKey("payara.batch.status");
}
