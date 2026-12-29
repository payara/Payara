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

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.UUID;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.Deployer;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.arquillian.test.api.ArquillianResource;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With OpenTelemetry off for the application, Request Tracing gets nothing: an HTTP request has no legacy root trace of
 * its own any more, the legacy {@code Payara-Tracing-*} headers are not read, and the bridge has no span to forward.
 * <p>
 * A second deployment with OpenTelemetry on is the positive control: once Request Tracing has stored the trace of a
 * request to that application, it is certainly recording, and what the first application did not leave behind is
 * missing for a reason.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class RequestTracingBridgeOffIT extends AbstractRequestTracingIT {

    public static class OffConfig extends Conf {
        public OffConfig() {
            super(Map.of("otel.sdk.disabled", "true"));
        }
    }

    public static class OnConfig extends Conf {
        public OnConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    private static final String ON_NAME = "otel-on";
    private static final String ON_CONTEXT_ROOT = "otel-bridge-control";

    /** The application under test: OpenTelemetry is off for it. */
    @Deployment
    public static WebArchive off() {
        return configSource(base(), OffConfig.class).addClass(BridgeResource.class);
    }

    /** The control, deployed by the test once the requests to the first application were made. */
    @Deployment(name = ON_NAME, managed = false)
    public static WebArchive on() {
        // a fixed archive name gives a context root that the test can address
        return ShrinkWrap.create(WebArchive.class, ON_CONTEXT_ROOT + ".war")
                .merge(configSource(base(), OnConfig.class).addClass(BridgeResource.class));
    }

    @ArquillianResource
    private Deployer deployer;

    private HttpRequest.Builder offRequest() throws Exception {
        return HttpRequest.newBuilder(new URI(uri("jaxrs/bridge/child"))).GET();
    }

    /** The control application takes its context root from the name of the archive, on the same host and port. */
    private HttpRequest.Builder onRequest() throws Exception {
        String root = baseUri.getScheme() + "://" + baseUri.getAuthority();
        return HttpRequest.newBuilder(new URI(root + "/" + ON_CONTEXT_ROOT + "/jaxrs/bridge/child")).GET();
    }

    @Test
    public void openTelemetryOffMeansRequestTracingGetsNothingForTheRequest() throws Exception {
        // the requests to the application with OpenTelemetry off: one with a W3C traceparent, one with the legacy headers
        String traceId = newTraceId();
        send(offRequest().header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01").build());
        UUID legacyTraceId = UUID.randomUUID();
        send(offRequest().header("Payara-Tracing-TraceId", legacyTraceId.toString())
                .header("Payara-Tracing-ParentId", UUID.randomUUID().toString())
                .header("Payara-Tracing-RelationshipType", "ChildOf").build());

        // the positive control: a request to an application with OpenTelemetry on, afterwards
        String controlTraceId = newTraceId();
        deployer.deploy(ON_NAME);
        try {
            send(onRequest().header("traceparent", "00-" + controlTraceId + "-00f067aa0ba902b7-01").build());
            awaitTrace(controlTraceId, t -> t.contains("http.response.status_code"));
        } finally {
            deployer.undeploy(ON_NAME);
        }

        String listing = listTraces();
        assertThat(listing).doesNotContain(asUuid(traceId)).doesNotContain(traceId);
        assertThat(listing).as("the legacy trace id is not adopted").doesNotContain(legacyTraceId.toString());
        assertThat(listing).as("no direct Request Tracing root trace of the HTTP request")
                .doesNotContain("processContainerRequest");
    }
}
