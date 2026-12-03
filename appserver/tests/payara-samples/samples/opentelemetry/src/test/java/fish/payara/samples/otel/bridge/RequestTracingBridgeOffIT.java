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
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With OpenTelemetry off for the application, the bridge feeds Request Tracing nothing: the request is still traced by
 * the legacy root trace, but none of the OpenTelemetry spans or attributes reach it.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class RequestTracingBridgeOffIT extends AbstractRequestTracingIT {

    public static class OffConfig extends Conf {
        public OffConfig() {
            super(Map.of("otel.sdk.disabled", "true"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), OffConfig.class).addClass(BridgeResource.class);
    }

    @Test
    public void openTelemetryOffMeansRequestTracingGetsNothingFromTheBridge() throws Exception {
        // The legacy root trace takes the Payara propagation headers; storing a trace under this id proves that Request
        // Tracing handled the request, so its lack of OpenTelemetry data is not just a missing trace.
        UUID legacyTraceId = UUID.randomUUID();
        send(HttpRequest.newBuilder(new URI(uri("jaxrs/bridge/child"))).GET()
                .header("Payara-Tracing-TraceId", legacyTraceId.toString())
                .header("Payara-Tracing-ParentId", UUID.randomUUID().toString())
                .header("Payara-Tracing-RelationshipType", "ChildOf")
                .build());

        String trace = awaitTraceByUuid(legacyTraceId.toString(), t -> t.contains("processContainerRequest"));

        assertThat(trace).doesNotContain("bridge-child")
                .doesNotContain("url.path")
                .doesNotContain("http.response.status_code")
                .doesNotContain("payara.test.marker");
    }
}
