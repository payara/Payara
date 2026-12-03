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

package fish.payara.samples.otel.bridge;

import fish.payara.samples.CliCommands;
import fish.payara.samples.otel.spanname.AbstractSpanNameTest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertEquals;

/**
 * Legacy Request Tracing is fed by the OpenTelemetry bridge. Traces are read back through the
 * {@code list-requesttraces} admin command, so the test does not depend on a notifier. Every request carries a fresh
 * W3C trace id, so a test can only match the trace of its own request. Runs as a client because it drives asadmin.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class RequestTracingBridgeIT extends AbstractSpanNameTest {
    private static final Logger LOG = Logger.getLogger(RequestTracingBridgeIT.class.getName());

    public static class BridgeConfig extends Conf {
        public BridgeConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), BridgeConfig.class).addClass(BridgeResource.class);
    }

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @BeforeClass
    public static void enableRequestTracing() {
        int rc = CliCommands.payaraGlassFish(
                "set-requesttracing-configuration",
                "--thresholdValue=1",
                "--thresholdUnit=NANOSECONDS",
                "--enabled=true",
                "--target=server-config",
                "--dynamic=true");
        assertEquals("set-requesttracing-configuration failed", 0, rc);
    }

    @AfterClass
    public static void disableRequestTracing() {
        // Back to the defaults, so later tests that enable Request Tracing do not inherit the 1 ns threshold.
        int rc = CliCommands.payaraGlassFish(
                "set-requesttracing-configuration",
                "--thresholdValue=30",
                "--thresholdUnit=SECONDS",
                "--enabled=false",
                "--target=server-config",
                "--dynamic=true");
        if (rc != 0) {
            LOG.warning("set-requesttracing-configuration disable failed with exit code " + rc);
        }
    }

    @Test
    public void inboundTraceparentContinuesTheRemoteTraceWithOtelAttributesAsTags() throws Exception {
        String traceId = newTraceId();
        get("jaxrs/bridge/child", traceId);

        String trace = awaitTrace(traceId, t -> t.contains("http.response.status_code"));

        assertThat(trace).contains("\"operationName\":\"GET");
        assertThat(trace).contains("\"relationshipType\":\"ChildOf\"");
        assertThat(trace).containsPattern("\\{\"url.path\": \"[^\"]*/jaxrs/bridge/child\"\\}");
        assertThat(trace).contains("{\"http.request.method\": \"GET\"}");
        assertThat(trace).contains("{\"http.response.status_code\": \"200\"}");
    }

    @Test
    public void childSpanAndItsEventAreStoredInTheTraceOfTheirRequest() throws Exception {
        String traceId = newTraceId();
        get("jaxrs/bridge/child", traceId);

        String trace = awaitTrace(traceId, t -> t.contains("http.response.status_code"));

        // The root must still be there: a child recorded as a trace start would have wiped it.
        assertThat(trace).contains("\"operationName\":\"GET");
        assertThat(trace).contains("\"operationName\":\"bridge-child\"");
        assertThat(trace).contains("{\"payara.test.marker\": \"child\"}");
        assertThat(trace).contains("bridge-event");
        assertThat(trace).contains("{\"payara.test.detail\":\"detail\"}");
    }

    @Test
    public void asyncRequestIsStoredAndLaterRequestsAreUnaffected() throws Exception {
        String asyncTraceId = newTraceId();
        get("jaxrs/bridge/async", asyncTraceId);
        // The server span ends on another thread; the bridge reports that root there, with its final status.
        assertThat(awaitTrace(asyncTraceId, t -> t.contains("http.response.status_code")))
                .containsPattern("\\{\"url.path\": \"[^\"]*/jaxrs/bridge/async\"\\}");

        String laterTraceId = newTraceId();
        get("jaxrs/bridge/child", laterTraceId);
        assertThat(awaitTrace(laterTraceId, t -> t.contains("bridge-child")))
                .contains("\"operationName\":\"GET");
    }

    private String uri(String path) {
        return baseUri.toString().replaceAll("/+$", "") + "/" + path;
    }

    /** A fresh W3C trace id per request. */
    private static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** Request Tracing prints the 128-bit trace id as a UUID. */
    private static String asUuid(String traceId) {
        return traceId.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5");
    }

    private void get(String path, String traceId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(new URI(uri(path))).GET()
                .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01").build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
    }

    private String listTraces() {
        List<String> output = new ArrayList<>();
        int rc = CliCommands.payaraGlassFish(
                List.of("list-requesttraces", "--historicTraces=false", "--first=500"), output);
        assertEquals("list-requesttraces failed: " + output, 0, rc);
        return String.join("\n", output);
    }

    /** Polls the store until a trace with the given id matching {@code accept} is stored; returns that trace's text. */
    private String awaitTrace(String traceId, Predicate<String> accept) throws Exception {
        String uuid = asUuid(traceId);
        long deadline = System.currentTimeMillis() + 20_000;
        String listing = "";
        while (System.currentTimeMillis() < deadline) {
            listing = listTraces();
            for (String trace : listing.split(Pattern.quote("{\"traceSpans\":["))) {
                if (trace.contains("\"traceId\":\"" + uuid + "\"") && accept.test(trace)) {
                    return trace;
                }
            }
            Thread.sleep(500);
        }
        throw new AssertionError("Request Tracing store never showed a matching trace " + uuid + "\n" + listing);
    }
}
