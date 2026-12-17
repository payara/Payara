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

import fish.payara.samples.otel.httproot.HttpRootFilter;
import fish.payara.samples.otel.httproot.HttpRootResource;
import fish.payara.samples.otel.httproot.HttpRootServlet;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Request Tracing no longer opens its own trace for an HTTP request: the trace of a request is the bridged
 * OpenTelemetry SERVER span of the servlet. Traces are read back through {@code list-requesttraces}. Runs as a client
 * because it drives asadmin.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class HttpRootTraceIT extends AbstractRequestTracingIT {
    private static final String[] LEGACY_SPAN_NAMES = {"processContainerRequest", "processServletRequest",
            "processWebserviceRequest"};

    public static class HttpRootConfig extends Conf {
        public HttpRootConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), HttpRootConfig.class)
                .addClasses(HttpRootServlet.class, HttpRootFilter.class, HttpRootResource.class);
    }

    private static String servletPath() {
        return "http-root/servlet/" + UUID.randomUUID();
    }

    @Test
    public void servletRequestIsOneTraceRootedAtTheServerSpanWithHttpTags() throws Exception {
        String traceId = newTraceId();
        String path = servletPath();
        get(path, traceId);

        String trace = awaitTrace(traceId, t -> t.contains("http.response.status_code"));

        assertThat(trace).contains("\"operationName\":\"GET");
        assertThat(trace).containsPattern("\\{\"url.path\": \"[^\"]*/" + Pattern.quote(path) + "\"\\}");
        assertThat(trace).contains("{\"http.response.status_code\": \"200\"}");
    }

    @Test
    public void noTraceCarriesTheLegacyRequestTracingSpanNames() throws Exception {
        String servletTrace = newTraceId();
        get(servletPath(), servletTrace);
        String jaxrsTrace = newTraceId();
        get("jaxrs/http-root/slow", jaxrsTrace);
        awaitTrace(servletTrace, t -> t.contains("http.response.status_code"));
        awaitTrace(jaxrsTrace, t -> t.contains("http.response.status_code"));

        String all = listTraces();
        for (String name : LEGACY_SPAN_NAMES) {
            assertThat(all).as("no trace contains " + name).doesNotContain(name);
        }
    }

    @Test
    public void requestWithOnlyLegacyPropagationHeadersDoesNotContinueThatTrace() throws Exception {
        String legacyTraceId = UUID.randomUUID().toString();
        String path = servletPath();
        send(HttpRequest.newBuilder(new URI(uri(path))).GET()
                .header("Payara-Tracing-TraceId", legacyTraceId)
                .header("Payara-Tracing-ParentId", UUID.randomUUID().toString())
                .header("Payara-Tracing-RelationshipType", "ChildOf").build());

        String marker = path.substring(path.lastIndexOf('/') + 1);
        String trace = awaitTraceContaining(marker, t -> t.contains("http.response.status_code"));

        assertThat(trace).doesNotContain(legacyTraceId);
        assertThat(listTraces()).as("the legacy trace id is not adopted anywhere").doesNotContain(legacyTraceId);
    }

    @Test
    public void outboundClientCallWritesNoLegacyPropagationHeaders() throws Exception {
        HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(new URI(uri("jaxrs/http-root/client-call"))).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);

        assertThat(response.body()).as("the client instrumentation is active: the OpenTelemetry header is sent")
                .contains("traceparent");
        assertThat(response.body()).doesNotContainIgnoringCase("payara-tracing");
    }

    @Test
    public void workBeforeTheServletSpanIsNotPartOfTheRequestTrace() throws Exception {
        // pins the documented loss: the trace of a request starts with the servlet's span, so what a filter does
        // before it (here a JDBC call) is no longer inside it. Two controls make the absence meaningful: the filter
        // announces in the response that it ran its query, and the same kind of query inside the servlet is in the trace.
        String traceId = newTraceId();
        HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(new URI(uri(servletPath()))).GET()
                        .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue(HttpRootFilter.RAN_HEADER)).as("the filter ran its query")
                .contains("ran");

        String requestTrace = awaitTrace(traceId, t -> t.contains("http.response.status_code"));

        assertThat(requestTrace).as("JDBC work inside the servlet is in the request's trace")
                .contains(HttpRootServlet.MARKER);
        assertThat(requestTrace).as("JDBC work before the servlet is not").doesNotContain(HttpRootFilter.MARKER);
    }

    /** Polls the store until a trace containing {@code text} and accepted by {@code accept} is stored. */
    private String awaitTraceContaining(String text, Predicate<String> accept) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String listing = "";
        while (System.currentTimeMillis() < deadline) {
            listing = listTraces();
            for (String trace : listing.split(Pattern.quote("{\"traceSpans\":["))) {
                if (trace.contains(text) && accept.test(trace)) {
                    return trace;
                }
            }
            Thread.sleep(500);
        }
        throw new AssertionError("Request Tracing store never showed a trace containing " + text + "\n" + listing);
    }
}
