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

package fish.payara.samples.otel.jdbc;

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.SpanData;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/** One CLIENT span per statement execution, on by default. */
@RunWith(Arquillian.class)
public class JdbcSpanIT extends AbstractSpanNameTest {
    public static class JdbcConfig extends Conf {
        public JdbcConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), JdbcConfig.class)
                .addClass(JdbcSpanResource.class);
    }

    private final HttpClient httpClient = HttpClient.newHttpClient();

    private String get(String path) throws Exception {
        HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(new URI(baseUri.toString().replaceAll("/+$", "") + "/jaxrs/jdbc-spans/" + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return response.body();
    }

    private static String str(SpanData span, String key) {
        return span.getAttributes().get(AttributeKey.stringKey(key));
    }

    private static List<SpanData> dbSpans(List<SpanData> spans) {
        return spans.stream().filter(s -> s.getKind() == SpanKind.CLIENT && str(s, "db.system.name") != null).toList();
    }

    @Test
    public void preparedStatementsAreClientSpansWithQueryTextButNoParameterValues() throws Exception {
        exporter.reset();
        assertThat(get("prepared")).isEqualTo("found");

        List<SpanData> all = exporter.getSpans();
        List<SpanData> db = dbSpans(all);
        assertThat(db).as("one span per EXECUTION: create table, merge, select").hasSize(3);
        assertThat(db).allSatisfy(span -> {
            assertThat(span.getKind()).isEqualTo(SpanKind.CLIENT);
            assertThat(str(span, "db.system.name")).isEqualTo("h2database");
            assertThat(span.getParentSpanContext().isValid()).as("child of the request span").isTrue();
            assertThat(span.getAttributes().asMap().keySet().stream().map(AttributeKey::getKey))
                    .doesNotContain("db.operation.name", "db.collection.name", "db.query.summary");
        });

        SpanData select = db.stream().filter(s -> "select name from otel_jdbc_sample where name = ?".equals(str(s, "db.query.text")))
                .findFirst().orElseThrow(() -> new AssertionError("no span for the prepared select: " + db));
        assertThat(select.getName()).isNotBlank();
        assertThat(select.getTraceId()).isEqualTo(all.stream().filter(s -> s.getKind() == SpanKind.SERVER)
                .filter(s -> String.valueOf(str(s, "url.path")).endsWith("/jaxrs/jdbc-spans/prepared"))
                .findFirst().orElseThrow().getTraceId());
        assertThat(str(select, "db.client.connection.pool.name")).as("pool name is known").isNotBlank();

        assertThat(db).as("plain Statement text is never exported")
                .noneMatch(s -> String.valueOf(str(s, "db.query.text")).contains("create table"));
        assertThat(all).as("a bind parameter value never appears in any span attribute or event")
                .noneMatch(s -> s.getAttributes().asMap().values().stream().anyMatch(v -> String.valueOf(v).contains(JdbcSpanResource.SECRET))
                        || s.getEvents().stream().anyMatch(e -> e.getAttributes().asMap().values().stream()
                                .anyMatch(v -> String.valueOf(v).contains(JdbcSpanResource.SECRET))));
    }

    @Test
    public void batchRecordsItsSizeInOneSpan() throws Exception {
        exporter.reset();
        assertThat(get("batch")).isEqualTo("3");

        // the endpoint's own create-table is a plain statement, which exports no query text
        List<SpanData> db = dbSpans(exporter.getSpans()).stream()
                .filter(s -> str(s, "db.query.text") != null).toList();
        assertThat(db).as("three addBatch calls, one execution, one span").hasSize(1);
        assertThat(db.get(0).getAttributes().get(AttributeKey.longKey("db.operation.batch.size"))).isEqualTo(3L);
    }

    @Test
    public void failingStatementEndsWithErrorStatusAndSqlState() throws Exception {
        exporter.reset();
        String body = get("failing");
        assertThat(body).startsWith("failed:");
        String sqlState = body.substring("failed:".length());

        List<SpanData> db = dbSpans(exporter.getSpans());
        List<SpanData> failed = db.stream().filter(s -> s.getStatus().getStatusCode() == StatusCode.ERROR).toList();
        assertThat(db).as("2 DDL + 2 inserts, the second one fails").hasSize(4);
        assertThat(failed).hasSize(1);
        SpanData span = failed.get(0);
        assertThat(str(span, "db.query.text")).isEqualTo("insert into otel_jdbc_unique_text values (?)");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(str(span, "db.response.status_code")).isEqualTo(sqlState);
        assertThat(str(span, "error.type")).isEqualTo(sqlState);
        assertThat(span.getEvents()).anyMatch(e -> "exception".equals(e.getName()));
        assertThat(exporter.getSpans()).as("the driver's message quotes the duplicate key; it must not be exported")
                .allSatisfy(s -> {
                    assertThat(s.getAttributes().asMap().values()).noneMatch(v -> String.valueOf(v).contains(JdbcSpanResource.SECRET));
                    assertThat(s.getEvents()).allSatisfy(e -> assertThat(e.getAttributes().asMap().values())
                            .noneMatch(v -> String.valueOf(v).contains(JdbcSpanResource.SECRET)));
                });
    }
}
