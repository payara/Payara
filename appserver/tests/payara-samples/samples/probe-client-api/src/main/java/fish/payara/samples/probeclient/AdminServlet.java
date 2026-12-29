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
package fish.payara.samples.probeclient;

import com.sun.enterprise.admin.report.PlainTextActionReporter;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.glassfish.api.ActionReport;
import org.glassfish.api.admin.CommandRunner;
import org.glassfish.api.admin.ParameterMap;
import org.glassfish.internal.api.Globals;
import org.glassfish.internal.api.InternalSystemAdministrator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Runs the admin commands {@code set} and {@code get} for tests that run as client against a server without
 * an admin listener (Payara Micro). Parameters: {@code command}, {@code arg} (the main operand) and
 * {@code monitor}. The first line of the answer is the exit code of the command, the rest is its output.
 */
@WebServlet("/admin")
public class AdminServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String command = request.getParameter("command");
        if (!"set".equals(command) && !"get".equals(command)) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "only set and get");
            return;
        }
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", request.getParameter("arg"));
        if (request.getParameter("monitor") != null) {
            parameters.add("monitor", request.getParameter("monitor"));
        }
        ActionReport report = new PlainTextActionReporter();
        InternalSystemAdministrator administrator =
                Globals.getDefaultBaseServiceLocator().getService(InternalSystemAdministrator.class);
        Globals.getDefaultBaseServiceLocator().getService(CommandRunner.class)
                .getCommandInvocation(command, report, administrator.getSubject())
                .parameters(parameters)
                .execute();
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        report.writeReport(text);
        response.setContentType("text/plain");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(report.getActionExitCode() + "\n"
                + new String(text.toByteArray(), StandardCharsets.UTF_8));
    }
}
