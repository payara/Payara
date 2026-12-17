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

package fish.payara.samples.otel.httproot;

import jakarta.enterprise.context.RequestScoped;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.UriInfo;

import java.util.Locale;
import java.util.stream.Collectors;

/** Endpoints for {@code HttpRootTraceIT}: what an outbound JAX-RS client call sends on the wire. */
@Path("/http-root")
@RequestScoped
public class HttpRootResource {

    @Context
    private HttpHeaders headers;

    @Context
    private UriInfo uriInfo;

    /** The names of the request headers received, lowercase, comma separated. */
    @GET
    @Path("/echo-headers")
    public String echoHeaders() {
        return headers.getRequestHeaders().keySet().stream()
                .map(name -> name.toLowerCase(Locale.ROOT)).sorted().collect(Collectors.joining(","));
    }

    /** Takes a few milliseconds: Request Tracing stores only traces of at least a millisecond. */
    @GET
    @Path("/slow")
    public String slow() throws InterruptedException {
        Thread.sleep(10);
        return "ok";
    }

    /** Calls {@code echo-headers} of this application with a JAX-RS client and returns what that request carried. */
    @GET
    @Path("/client-call")
    public String clientCall() {
        Client client = ClientBuilder.newClient();
        try {
            return client.target(uriInfo.getBaseUri()).path("http-root/echo-headers").request().get(String.class);
        } finally {
            client.close();
        }
    }
}
