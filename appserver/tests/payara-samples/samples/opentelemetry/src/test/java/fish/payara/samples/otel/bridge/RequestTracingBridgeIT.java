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

import java.util.Map;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Legacy Request Tracing is fed by the OpenTelemetry bridge. Traces are read back through the
 * {@code list-requesttraces} admin command, so the test does not depend on a notifier. Every request carries a fresh
 * W3C trace id, so a test can only match the trace of its own request. Runs as a client because it drives asadmin.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class RequestTracingBridgeIT extends AbstractRequestTracingIT {

    public static class BridgeConfig extends Conf {
        public BridgeConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), BridgeConfig.class).addClass(BridgeResource.class);
    }

    @Test
    public void inboundTraceparentContinuesTheRemoteTraceWithOtelAttributesAsTags() throws Exception {
        String traceId = newTraceId();
        get("jaxrs/bridge/child", traceId);

        // The trace is found under the id of the inbound traceparent: that is what shows the remote trace continued.
        String trace = awaitTrace(traceId, t -> t.contains("http.response.status_code"));

        assertThat(trace).contains("\"operationName\":\"GET");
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

    @Test
    public void enablingRequestTracingDynamicallyActivatesTheAlreadyRegisteredBridge() throws Exception {
        String whileOff = newTraceId();
        setRequestTracing(false);
        try {
            get("jaxrs/bridge/child", whileOff);
        } finally {
            setRequestTracing(true);
        }

        String afterEnabling = newTraceId();
        get("jaxrs/bridge/child", afterEnabling);

        assertThat(awaitTrace(afterEnabling, t -> t.contains("bridge-child")))
                .contains("\"operationName\":\"GET");
        assertThat(listTraces()).as("a request served while Request Tracing was off leaves no trace")
                .doesNotContain(asUuid(whileOff));
    }
}
