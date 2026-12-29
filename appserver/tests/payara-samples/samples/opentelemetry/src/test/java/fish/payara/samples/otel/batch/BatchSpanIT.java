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

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.SpanData;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A job execution is an entry point: it gets its own root span that links to the request that submitted it, instead of
 * hanging under a request span that may have ended long before the job finishes.
 */
@RunWith(Arquillian.class)
public class BatchSpanIT extends AbstractSpanNameTest {
    public static class BatchConfig extends Conf {
        public BatchConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), BatchConfig.class)
                .addClass(BatchSpanResource.class)
                .addClass(SampleBatchlet.class)
                .addClass(FailingBatchlet.class)
                .addAsResource("META-INF/batch-jobs/otel-sample-job.xml")
                .addAsResource("META-INF/batch-jobs/otel-sample-failing-job.xml")
                .addAsResource("META-INF/batch-jobs/otel-sample-partitioned-job.xml");
    }

    private final HttpClient httpClient = HttpClient.newHttpClient();

    private String get(String path) throws Exception {
        HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(new URI(baseUri.toString().replaceAll("/+$", "") + "/jaxrs/batch-spans/" + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return response.body();
    }

    /**
     * Starts the job and returns everything exported until both the job span and the request span that started it have
     * appeared (the request's SERVER span ends only after the response was sent, so it can arrive after the job span).
     */
    private List<SpanData> runJob(String job) throws Exception {
        exporter.reset();
        String action = "start/" + job;
        long executionId = Long.parseLong(get(action));
        return await(job, action, executionId);
    }

    private List<SpanData> await(String job, String action, long executionId) {
        List<SpanData> all = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            all.addAll(exporter.getSpans());
            boolean jobSpan = all.stream().anyMatch(s -> s.getName().equals("batch job " + job));
            boolean requestSpan = all.stream().anyMatch(s -> s.getKind() == SpanKind.SERVER && isRequest(s, action));
            if (jobSpan && requestSpan) {
                return all;
            }
        }
        assertThat(all).as("job span for execution " + executionId + " within 30s")
                .anyMatch(s -> s.getName().equals("batch job " + job));
        assertThat(all).as("SERVER span of the request " + action).anyMatch(s -> isRequest(s, action));
        return all;
    }

    private static boolean isRequest(SpanData span, String action) {
        String path = span.getAttributes().get(AttributeKey.stringKey("url.path"));
        return path != null && path.endsWith("/jaxrs/batch-spans/" + action);
    }

    private static SpanData jobSpan(List<SpanData> spans, String job) {
        return spans.stream().filter(s -> s.getName().equals("batch job " + job)).findFirst().orElseThrow();
    }

    private static SpanData requestSpan(List<SpanData> spans, String job) {
        return spans.stream()
                .filter(s -> s.getKind() == SpanKind.SERVER)
                .filter(s -> isRequest(s, "start/" + job))
                .findFirst().orElseThrow(() -> new AssertionError("no SERVER span for the request that started " + job));
    }

    @Test
    public void completedJobGetsARootSpanLinkedToTheSubmittingRequest() throws Exception {
        List<SpanData> spans = runJob("otel-sample-job");
        SpanData job = jobSpan(spans, "otel-sample-job");
        SpanData request = requestSpan(spans, "otel-sample-job");

        assertThat(job.getKind()).isEqualTo(SpanKind.INTERNAL);
        assertThat(job.getParentSpanContext().isValid()).as("entry point: not a child of the request").isFalse();
        assertThat(job.getTraceId()).as("its own trace").isNotEqualTo(request.getTraceId());
        assertThat(job.getLinks()).hasSize(1);
        assertThat(job.getLinks().get(0).getSpanContext().getTraceId())
                .as("link points at the submitting request's trace").isEqualTo(request.getTraceId());

        assertThat(job.getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
        assertThat(job.getAttributes().get(AttributeKey.stringKey("payara.batch.job.name"))).isEqualTo("otel-sample-job");
        assertThat(job.getAttributes().get(AttributeKey.longKey("payara.batch.job.execution_id"))).isNotNull().isPositive();
        assertThat(job.getAttributes().get(AttributeKey.stringKey("payara.batch.status"))).isEqualTo("completed");
        assertThat(job.getAttributes().asMap().keySet().stream().map(AttributeKey::getKey))
                .as("job parameters are user data and are not exported")
                .noneMatch(k -> k.toLowerCase().contains("param"));
        assertThat(spans).as("one span per job execution, not per partition or step")
                .filteredOn(s -> s.getName().startsWith("batch job ")).hasSize(1);
    }

    @Test
    public void failedJobSpanEndsWithErrorStatusAndFailedBatchStatus() throws Exception {
        SpanData job = jobSpan(runJob("otel-sample-failing-job"), "otel-sample-failing-job");

        assertThat(job.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(job.getAttributes().get(AttributeKey.stringKey("payara.batch.status"))).isEqualTo("failed");
        assertThat(job.getParentSpanContext().isValid()).isFalse();
    }

    @Test
    public void restartedJobGetsItsOwnSpan() throws Exception {
        List<SpanData> first = runJob("otel-sample-failing-job");
        Long firstId = jobSpan(first, "otel-sample-failing-job").getAttributes()
                .get(AttributeKey.longKey("payara.batch.job.execution_id"));

        exporter.reset();
        long restartedId = Long.parseLong(get("restart/" + firstId));
        List<SpanData> second = await("otel-sample-failing-job", "restart/" + firstId, restartedId);
        SpanData job = jobSpan(second, "otel-sample-failing-job");
        SpanData request = second.stream().filter(s -> s.getKind() == SpanKind.SERVER)
                .filter(s -> isRequest(s, "restart/" + firstId)).findFirst().orElseThrow();
        assertThat(job.getAttributes().get(AttributeKey.longKey("payara.batch.job.execution_id")))
                .isEqualTo(restartedId).isNotEqualTo(firstId);
        assertThat(job.getParentSpanContext().isValid()).isFalse();
        assertThat(job.getLinks()).hasSize(1);
        assertThat(job.getLinks().get(0).getSpanContext().getTraceId())
                .as("linked to the request that restarted it").isEqualTo(request.getTraceId());
        assertThat(second).filteredOn(s -> s.getName().startsWith("batch job ")).hasSize(1);
    }

    @Test
    public void partitionedJobYieldsOneJobSpanNotOnePerPartition() throws Exception {
        List<SpanData> spans = runJob("otel-sample-partitioned-job");
        SpanData job = jobSpan(spans, "otel-sample-partitioned-job");

        assertThat(job.getAttributes().get(AttributeKey.stringKey("payara.batch.status"))).isEqualTo("completed");
        assertThat(spans).as("partitions get no span of their own")
                .filteredOn(s -> s.getName().startsWith("batch job ")).hasSize(1);
    }
}
