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

import fish.payara.samples.otel.JaxrsApp;
import fish.payara.samples.otel.httproot.HttpRootResource;
import fish.payara.samples.otel.httproot.HttpRootServlet;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.container.test.api.RunAsClient;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An application that says nothing about OpenTelemetry still gets its HTTP requests into Request Tracing when Request
 * Tracing is enabled: enabling Request Tracing enables OpenTelemetry for the application, and the bridge feeds Request
 * Tracing from it. Request Tracing no longer opens a trace of its own for an HTTP request, so without this the
 * application would have no trace at all. The deployment has no OpenTelemetry configuration, unlike the other tests.
 * It has a CDI bean: the application SDK is created by the MicroProfile Telemetry CDI extension, which runs only for
 * applications that have a bean archive.
 */
@RunWith(Arquillian.class)
@RunAsClient
public class DefaultConfigHttpTraceIT extends AbstractRequestTracingIT {

    @Deployment
    public static WebArchive deployment() {
        // The application's SDK is decided when it deploys, and Arquillian deploys before the @BeforeClass of the
        // test class runs: Request Tracing has to be on before the application starts.
        setRequestTracing(true);
        return ShrinkWrap.create(WebArchive.class).addClasses(JaxrsApp.class, HttpRootServlet.class, HttpRootResource.class);
    }

    @Test
    public void applicationWithoutOpenTelemetryConfigurationIsTracedWhenRequestTracingIsEnabled() throws Exception {
        String traceId = newTraceId();
        get("http-root/servlet/default-config", traceId);

        String trace = awaitTrace(traceId, t -> t.contains("http.response.status_code"));

        assertThat(trace).contains("\"operationName\":\"GET");
        assertThat(trace).containsPattern("\\{\"url.path\": \"[^\"]*/http-root/servlet/default-config\"\\}");
    }
}
