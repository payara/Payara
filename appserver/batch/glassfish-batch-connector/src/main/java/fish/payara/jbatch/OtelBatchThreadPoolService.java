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

import com.ibm.jbatch.container.exception.BatchContainerServiceException;
import com.ibm.jbatch.container.util.BatchParallelWorkUnit;
import com.ibm.jbatch.container.util.BatchWorkUnit;
import com.ibm.jbatch.spi.BatchSPIManager;
import com.ibm.jbatch.spi.services.IBatchConfig;
import com.ibm.jbatch.spi.services.IBatchThreadPoolService;
import com.ibm.jbatch.spi.services.ParallelTaskResult;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import org.glassfish.internal.api.Globals;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * OpenTelemetry-enabled thread pool service for JBatch job execution.
 * One span per job execution, not per partition or flow-in-split: those work units run without a span of their own, so
 * telemetry created inside them is not nested under the job span unless the managed executor propagates the context.
 */
public class OtelBatchThreadPoolService implements IBatchThreadPoolService {

    private static final Logger LOGGER = Logger.getLogger(OtelBatchThreadPoolService.class.getName());

    volatile OpenTelemetryService otelService; // package-private: set by the unit test

    @Override
    public void init(IBatchConfig config) throws BatchContainerServiceException {
        // no-op
    }

    @Override
    public void shutdown() throws BatchContainerServiceException {
        executor().shutdownNow();
    }

    @Override
    public void executeTask(Runnable work, Object config) throws BatchContainerServiceException {
        Runnable r = traced(work);
        executor().execute(r);
    }

    @Override
    public ParallelTaskResult executeParallelTask(Runnable work, Object config) throws BatchContainerServiceException {
        Future<?> f = executor().submit(work);
        return new ParallelTaskResult() {
            // Same behaviour as the JBatch default adapter: a failed partition/flow is recorded in its own work unit's
            // status, so the failure is only logged here and does not propagate out of waitForResult().
            @Override
            public void waitForResult() {
                try {
                    f.get();
                } catch (InterruptedException e) {
                    throw new BatchContainerServiceException("Parallel thread was interrupted while waiting for result.", e);
                } catch (ExecutionException e) {
                    LOGGER.log(Level.FINE, "Parallel thread failed", e.getCause());
                } catch (CancellationException e) {
                    throw new BatchContainerServiceException("Parallel thread was canceled before completion.", e);
                }
            }
        };
    }

    private Runnable traced(Runnable work) {
        // Only trace BatchWorkUnit (top-level job), not BatchParallelWorkUnit (partitions/flows)
        if (!(work instanceof BatchWorkUnit) || work instanceof BatchParallelWorkUnit) {
            return work;
        }

        // Check if OpenTelemetry is available and enabled
        OpenTelemetryService otel = getOpenTelemetryService();
        if (otel == null || otel.getCurrentContext() == null) {
            return work;
        }

        // Capture submitter context on the caller thread (before job runs)
        SpanContext submitter = Span.current().getSpanContext();

        // Return a traced wrapper
        BatchWorkUnit batchWork = (BatchWorkUnit) work;
        return () -> {
            // One lookup on the worker thread: the context decides both "is it on" and which tracer to use
            TelemetryContext telemetry = otel.getCurrentContext();
            JBatchTelemetry.Execution execution = telemetry == null ? null : executionOf(batchWork);
            if (execution == null) {
                batchWork.run();
                return;
            }
            JBatchTelemetry.run(telemetry.tracer(), submitter, execution, batchWork);
        };
    }

    private JBatchTelemetry.Execution executionOf(BatchWorkUnit work) {
        var jobExecImpl = work.getJobExecutionImpl();
        if (jobExecImpl == null || jobExecImpl.getJobInstance() == null) {
            return null; // nothing to name the span after: run the job untraced rather than fail before it starts
        }
        String jobName = jobExecImpl.getJobInstance().getJobName();
        if (jobName == null) {
            return null;
        }
        long executionId = jobExecImpl.getExecutionId();
        return new JBatchTelemetry.Execution() {
            @Override
            public String jobName() {
                return jobName;
            }

            @Override
            public long executionId() {
                return executionId;
            }

            @Override
            public String batchStatus() {
                // getBatchStatus() on the execution dereferences the job context without a null check
                var context = jobExecImpl.getJobContext();
                var status = context == null ? null : context.getBatchStatus();
                return status == null ? null : status.name();
            }
        };
    }

    private OpenTelemetryService getOpenTelemetryService() {
        if (otelService != null) {
            return otelService;
        }
        var habitat = Globals.getDefaultHabitat();
        if (habitat != null) {
            otelService = habitat.getService(OpenTelemetryService.class);
        }
        return otelService;
    }

    private ExecutorService executor() {
        return BatchSPIManager.getInstance().getExecutorServiceProvider().getExecutorService();
    }
}
