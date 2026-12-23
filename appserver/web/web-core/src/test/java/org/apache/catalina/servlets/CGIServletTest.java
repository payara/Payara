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
package org.apache.catalina.servlets;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class CGIServletTest {
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");

    private static final String[] WINDOWS_META_CHARACTER_QUERIES = {
            "%26echo+INJECTED",   // &
            "x%7Cdir",            // |
            "%25PATH%25",         // %
            "%22quoted%22",       // "
            "x%3Eout.txt",        // >
            "x%3Cin.txt",         // <
            "a%5E%26b",           // ^ and &
            "foo+%26calc"         // &
    };

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private ServletContext context;

    @Before
    public void setUp() throws IOException {
        File webAppRoot = tempFolder.newFolder("webapp");
        File cgiDir = new File(webAppRoot, "WEB-INF" + File.separator + "cgi");
        assertTrue(cgiDir.mkdirs());
        assertTrue(new File(cgiDir, "test.cmd").createNewFile());

        context = mock(ServletContext.class);
        when(context.getRealPath("/")).thenReturn(webAppRoot.getAbsolutePath());
    }

    @Test
    public void argumentsAreNotPassedWhenDisabled() throws Exception {
        CGIServlet.CGIEnvironment env = environment(createServlet("false"), "foo+bar");

        assertTrue(env.isValid());
        assertTrue(env.getParameters().isEmpty());
    }

    @Test
    public void safeArgumentsArePassedWhenEnabled() throws Exception {
        CGIServlet.CGIEnvironment env = environment(createServlet("true"), "foo+bar.txt+C%3A%5Cdir%2Fsub_1-2");

        assertTrue(env.isValid());
        assertEquals(Arrays.asList("foo", "bar.txt", "C:\\dir/sub_1-2"), env.getParameters());
    }

    @Test
    public void windowsMetaCharactersAreRejectedOnWindows() throws Exception {
        assumeTrue("Windows-only argument filtering", WINDOWS);
        CGIServlet servlet = createServlet("true");

        for (String qs : WINDOWS_META_CHARACTER_QUERIES) {
            assertFalse("Query string should be rejected: " + qs, environment(servlet, qs).isValid());
        }
    }

    private CGIServlet createServlet(String enableCmdLineArguments) throws ServletException {
        ServletConfig config = mock(ServletConfig.class);
        when(config.getServletName()).thenReturn("cgi");
        when(config.getServletContext()).thenReturn(context);
        when(config.getInitParameter("enableCmdLineArguments")).thenReturn(enableCmdLineArguments);

        CGIServlet servlet = new CGIServlet();
        servlet.init(config);
        return servlet;
    }

    private CGIServlet.CGIEnvironment environment(CGIServlet servlet, String queryString) throws IOException {
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getMethod()).thenReturn("GET");
        when(req.getContextPath()).thenReturn("/cgi-test");
        when(req.getServletPath()).thenReturn("/cgi-bin");
        when(req.getPathInfo()).thenReturn("/test.cmd");
        when(req.getQueryString()).thenReturn(queryString);
        when(req.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        return servlet.new CGIEnvironment(req, context);
    }
}
