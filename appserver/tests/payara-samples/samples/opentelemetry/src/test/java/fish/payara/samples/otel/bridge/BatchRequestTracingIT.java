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

package fish.payara.samples.otel.bridge;

import fish.payara.samples.otel.batch.BatchSpanResource;
import fish.payara.samples.otel.batch.SampleBatchlet;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.regex.Pattern;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A batch job submitted from a request that is still in flight must reach Request Tracing as a trace of its own. The
 * managed executor restores the submitter's context on the batch thread, and the bridge decides from the ambient scope
 * whether a span is a root: if the job span started inside that scope, the bridge would take it for a child of the
 * request's trace and drop the job's trace. The request waits for the job, so it is certainly still open while the
 * job starts. Runs as a client because it drives asadmin.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class BatchRequestTracingIT extends AbstractRequestTracingIT {

    public static class BatchBridgeConfig extends Conf {
        public BatchBridgeConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), BatchBridgeConfig.class)
                .addClasses(BatchSpanResource.class, SampleBatchlet.class)
                .addAsResource("META-INF/batch-jobs/otel-sample-job.xml");
    }

    @Test
    public void jobSubmittedFromAnInFlightRequestGetsATraceOfItsOwn() throws Exception {
        String requestTraceId = newTraceId();
        HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(new URI(uri("jaxrs/batch-spans/run/otel-sample-job"))).GET()
                        .header("traceparent", "00-" + requestTraceId + "-00f067aa0ba902b7-01").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        String executionId = response.body().trim();

        String tag = "{\"payara.batch.job.execution_id\": \"" + executionId + "\"}";
        String trace = awaitJobTrace(tag);

        assertThat(trace).contains("\"operationName\":\"batch job otel-sample-job\"");
        assertThat(trace).contains("{\"payara.batch.status\": \"completed\"}");
        assertThat(trace).as("a trace of its own, not part of the request's").doesNotContain(asUuid(requestTraceId));
        assertThat(trace).doesNotContain("jBatchExecutionContextEvent");

        // The removed event was logged on the thread of JobOperator.start, so it would have been in the trace of the
        // submitting request, not in the job's own trace.
        String requestTrace = awaitTrace(requestTraceId, t -> t.contains("http.response.status_code"));
        assertThat(requestTrace).as("the legacy event is gone").doesNotContain("jBatchExecutionContextEvent");
    }

    /** The job trace has a trace id of its own, so it is found by the execution id its span carries. */
    private String awaitJobTrace(String tag) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String listing = "";
        while (System.currentTimeMillis() < deadline) {
            listing = listTraces();
            for (String trace : listing.split(Pattern.quote("{\"traceSpans\":["))) {
                if (trace.contains(tag)) {
                    return trace;
                }
            }
            Thread.sleep(500);
        }
        throw new AssertionError("Request Tracing store never showed the job trace " + tag + "\n" + listing);
    }
}
