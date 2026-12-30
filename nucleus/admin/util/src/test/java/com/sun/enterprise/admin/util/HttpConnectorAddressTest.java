/*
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
 */

package com.sun.enterprise.admin.util;

import java.util.Base64;
import org.junit.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class HttpConnectorAddressTest {

    private static String basicAuthFor(String user, String password) {
        HttpConnectorAddress address = new HttpConnectorAddress("localhost", 4848);
        address.setAuthenticationInfo(new AuthenticationInfo(user, password));
        return address.getBasicAuthString();
    }

    private static void assertValidHeaderValue(String user, String password) {
        String header = basicAuthFor(user, password);
        assertFalse("header must not contain CR: " + header.replace("\r", "\\r"), header.contains("\r"));
        assertFalse("header must not contain LF: " + header.replace("\n", "\\n"), header.contains("\n"));

        String expected = "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        assertEquals(expected, header);
    }

    @Test
    public void shortCredentialsAreEncoded() {
        assertValidHeaderValue("admin", "secret");
    }

    @Test
    public void credentialsOf58BytesDoNotLeakLineBreaks() {
        // 58 bytes of input is the first length at which the MIME encoder inserts a line break
        String user = "internaladminuser";
        String password = "p".repeat(58 - user.length() - 1);
        assertValidHeaderValue(user, password);
    }

    @Test
    public void veryLongCredentialsDoNotLeakLineBreaks() {
        assertValidHeaderValue("internaladminuser", "p".repeat(200));
    }
}
