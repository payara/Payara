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
package fish.payara.samples.otel.ejb;

import io.opentelemetry.api.trace.Span;
import jakarta.annotation.Resource;
import jakarta.ejb.AsyncResult;
import jakarta.ejb.Asynchronous;
import jakarta.ejb.SessionContext;
import jakarta.ejb.Stateless;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.interceptor.Interceptors;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;

import java.util.concurrent.Future;

/** Stateless bean with one method per transaction attribute under test. */
@Stateless
public class TxBean {

    /** Span that was current, and still recording, during afterCompletion: proves the commit ran inside the span. */
    public static volatile String afterCompletionSpanId;
    public static volatile boolean afterCompletionRecording;

    @Resource
    SessionContext ctx;

    @Resource
    TransactionSynchronizationRegistry registry;

    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public void required() {
    }

    @TransactionAttribute(TransactionAttributeType.REQUIRES_NEW)
    public void requiresNew() {
    }

    @TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
    public void notSupported() {
    }

    /** Starts the transaction, then only joins it in the nested call. */
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public void outerJoin() {
        ctx.getBusinessObject(TxBean.class).required();
    }

    /** Starts a transaction, the nested call starts another one. */
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public void outerNew() {
        ctx.getBusinessObject(TxBean.class).requiresNew();
    }

    /** Runs on a container thread with a cloned invocation; returns the name of that thread. */
    @Asynchronous
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public Future<String> async() {
        return new AsyncResult<>(Thread.currentThread().getName());
    }

    @Asynchronous
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public Future<String> asyncFail() {
        throw new IllegalStateException("async boom");
    }

    /** An interceptor around the call: still one span, not one per pass through the interceptor chain. */
    @Interceptors(SampleInterceptor.class)
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public void intercepted() {
    }

    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public void fail() {
        throw new IllegalStateException("boom");
    }

    /** The commit fails: beforeCompletion throws, so the container's commit rolls back. */
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    public void commitFails() {
        registry.registerInterposedSynchronization(new Synchronization() {
            @Override
            public void beforeCompletion() {
                throw new IllegalStateException("commit refused");
            }

            @Override
            public void afterCompletion(int status) {
                afterCompletionSpanId = Span.current().getSpanContext().getSpanId();
                afterCompletionRecording = Span.current().isRecording();
            }
        });
    }
}
