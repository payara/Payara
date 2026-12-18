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

package fish.payara.samples.otel.websocket;

import fish.payara.samples.otel.spanname.AbstractSpanNameTest;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.trace.data.SpanData;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.jboss.arquillian.container.test.api.Deployment;
import org.jboss.arquillian.junit.Arquillian;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.assertj.core.api.Assertions.assertThat;

/** Every {@code onDataAvailable} callback of a WebSocket connection is an entry point with a span of its own. */
@RunWith(Arquillian.class)
public class WebSocketSpanIT extends AbstractSpanNameTest {
    public static class WebSocketConfig extends Conf {
        public WebSocketConfig() {
            super(Map.of(SPAN_NAMING_KEY, "opentelemetry"));
        }
    }

    @Deployment
    public static WebArchive deployment() {
        return configSource(base(), WebSocketConfig.class).addClass(EchoEndpoint.class);
    }

    private String wsUri(String path) {
        String httpUri = baseUri.toString().replaceAll("/+$", "") + "/" + path.replaceAll("^/+", "");
        return "ws" + httpUri.substring(4); // http -> ws
    }

    @Test
    public void aMessageGetsAReceiveSpanThatIsAnEntryPoint() throws Exception {
        exporter.reset();
        EchoEndpoint.lastSpanId = null;
        CompletableFuture<String> echoed = new CompletableFuture<>();
        WebSocket webSocket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(wsUri("websocket-echo")), new WebSocket.Listener() {
                    @Override
                    public void onOpen(WebSocket ws) {
                        ws.request(1);
                    }

                    @Override
                    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        echoed.complete(data.toString());
                        ws.request(1);
                        return null;
                    }

                    @Override
                    public void onError(WebSocket ws, Throwable error) {
                        echoed.completeExceptionally(error);
                    }
                }).join();

        List<SpanData> all = new ArrayList<>();
        SpanData receive = null;
        try {
            webSocket.sendText("ping", true);
            assertThat(echoed.get(15, TimeUnit.SECONDS)).isEqualTo("ping");

            long deadline = System.currentTimeMillis() + 15_000;
            while (receive == null && System.currentTimeMillis() < deadline) {
                all.addAll(exporter.getSpans());
                receive = all.stream().filter(s -> s.getName().equals("WebSocket receive")).findFirst().orElse(null);
                if (receive == null) {
                    Thread.sleep(100);
                }
            }
        } finally {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").join();
        }

        assertThat(receive).as("a span named 'WebSocket receive'").isNotNull();
        assertThat(receive.getKind()).isEqualTo(SpanKind.INTERNAL);
        assertThat(receive.getParentSpanContext().isValid()).as("entry point: no parent").isFalse();
        assertThat(receive.getAttributes().asMap().keySet().stream().map(k -> k.getKey()).toList())
                .as("the span sets no attribute of its own, the server only adds thread attributes")
                .isSubsetOf("thread.id", "thread.name");
        assertThat(EchoEndpoint.lastSpanId).as("the receive span is current in the @OnMessage method")
                .isEqualTo(receive.getSpanId());
        assertThat(receive.getEvents()).as("no failure on the happy path").isEmpty();
    }
}
