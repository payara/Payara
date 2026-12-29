/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 * The contents of this file are subject to the terms of either the GNU
 * General Public License Version 2 only ("GPL") or the Common Development
 * and Distribution License("CDDL") (collectively, the "License").  You
 * may not use this file except in compliance with the License.  You can
 * obtain a copy of the License at
 * https://github.com/payara/Payara/blob/main/LICENSE.txt
 * See the License for the specific
 * language governing permissions and limitations under the License.
 *
 * When distributing the software, include this License Header Notice in each
 * file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 * GPL Classpath Exception:
 * The Payara Foundation designates this particular file as subject to the "Classpath"
 * exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 * file that accompanied this code.
 *
 * Modifications:
 * If applicable, add the following below the License Header, with the fields
 * enclosed by brackets [] replaced by your own identifying information:
 * "Portions Copyright [year] [name of copyright owner]"
 *
 * Contributor(s):
 * If you wish your version of this file to be governed by only the CDDL or
 * only the GPL Version 2, indicate your decision by adding "[Contributor]
 * elects to include this software in this distribution under the [CDDL or GPL
 * Version 2] license."  If you don't indicate a single choice of license, a
 * recipient has the option to distribute your version of this file under
 * either the CDDL, the GPL Version 2 or to extend the choice of license to
 * its licensees as provided above.  However, if you add GPL Version 2 code
 * and therefore, elected the GPL Version 2 license, then the option applies
 * only if the new code is made subject to such option by the copyright
 * holder.
 */
package fish.payara.samples.probeejb;

import jakarta.ejb.EJB;
import jakarta.ejb.EJBException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import javax.naming.InitialContext;
import javax.naming.NamingException;

/**
 * Drives the beans of the EJB fixture: {@code ?op=stateless&n=5} calls the stateless bean five times,
 * {@code stateful} creates, uses and removes n stateful beans, {@code timer} creates n timers and answers when
 * they all fired, {@code fail} calls the failing method n times.
 */
@WebServlet("/ejb")
public class EjbServlet extends HttpServlet {

    @EJB
    private StatelessCounter stateless;

    @EJB
    private TimerBean timers;

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String op = request.getParameter("op");
        int n = Integer.parseInt(request.getParameter("n") == null ? "1" : request.getParameter("n"));
        response.setContentType("text/plain");
        try {
            switch (op) {
                case "stateless":
                    for (int i = 0; i < n; i++) {
                        stateless.ping();
                    }
                    break;
                case "add":
                    for (int i = 0; i < n; i++) {
                        stateless.add(i, 1);
                    }
                    break;
                case "fail":
                    for (int i = 0; i < n; i++) {
                        try {
                            stateless.fail();
                        } catch (EJBException expected) {
                            // the call is counted as a failed method call
                        }
                    }
                    break;
                case "stateful":
                    for (int i = 0; i < n; i++) {
                        StatefulCart cart = (StatefulCart) new InitialContext().lookup("java:module/StatefulCart");
                        cart.add(2);
                        cart.checkout();
                    }
                    break;
                case "timer":
                    int firedBefore = timers.fired();
                    timers.schedule(n);
                    long deadline = System.currentTimeMillis() + 10_000;
                    while (timers.fired() < firedBefore + n && System.currentTimeMillis() < deadline) {
                        Thread.sleep(25);
                    }
                    response.getWriter().write("fired=" + (timers.fired() - firedBefore));
                    return;
                default:
                    response.sendError(HttpServletResponse.SC_BAD_REQUEST, "unknown op " + op);
                    return;
            }
        } catch (NamingException | InterruptedException e) {
            throw new IOException(e);
        }
        response.getWriter().write("ok");
    }
}
