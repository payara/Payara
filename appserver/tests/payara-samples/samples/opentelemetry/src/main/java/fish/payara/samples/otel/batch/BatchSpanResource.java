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
 *  its licensees are provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */

package fish.payara.samples.otel.batch;

import jakarta.batch.operations.JobOperator;
import jakarta.batch.runtime.BatchRuntime;
import jakarta.batch.runtime.BatchStatus;
import jakarta.enterprise.context.RequestScoped;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

@Path("/batch-spans")
@RequestScoped
public class BatchSpanResource {

    /** Starts the job from inside a request, so the job span has a submitter to link to. Returns the execution id. */
    @GET
    @Path("/start/{job}")
    public String start(@PathParam("job") String job) {
        JobOperator operator = BatchRuntime.getJobOperator();
        return Long.toString(operator.start(job, null));
    }

    /**
     * Starts the job and waits for it to end before answering, so the request span that submitted the job is still
     * open while the job runs. Returns the execution id.
     */
    @GET
    @Path("/run/{job}")
    public String run(@PathParam("job") String job) throws InterruptedException {
        JobOperator operator = BatchRuntime.getJobOperator();
        long executionId = operator.start(job, null);
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            BatchStatus status = operator.getJobExecution(executionId).getBatchStatus();
            if (status != BatchStatus.STARTING && status != BatchStatus.STARTED) {
                return Long.toString(executionId);
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("job " + job + " did not end within 30s");
    }

    /** Restarts a failed execution from inside a request. Returns the new execution id. */
    @GET
    @Path("/restart/{executionId}")
    public String restart(@PathParam("executionId") long executionId) {
        return Long.toString(BatchRuntime.getJobOperator().restart(executionId, null));
    }
}
