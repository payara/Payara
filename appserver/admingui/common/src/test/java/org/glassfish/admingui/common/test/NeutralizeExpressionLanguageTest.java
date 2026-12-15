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
 * Oracle designates this particular file as subject to the "Classpath"
 * exception as provided by Oracle in the GPL Version 2 section of the License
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
package org.glassfish.admingui.common.test;

import org.glassfish.admingui.common.util.GuiUtil;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

/**
 * Verifies that {@link GuiUtil#neutralizeExpressionLanguage(String)} defeats
 * EL injection payloads that would otherwise reach the JSFTemplating
 * {@code $attribute{}} / {@code resolveValue} re-evaluation sink.
 *
 * <p>CVE context: alertSummary and alertDetail request parameters are
 * URL-decoded and inlined into JSFTemplating handler inputs via
 * {@code $attribute{alertSummary}}.  If the resolved value contains {@code #{} or
 * {@code ${}, jsftemplating's {@code ComponentUtil.isValueReference} wraps it in a
 * live {@code ValueExpression}, leading to authenticated RCE.
 */
public class NeutralizeExpressionLanguageTest {

    private static final String ZWS = "\u200B"; // zero-width space

    // --- null / empty / benign --------------------------------------------------

    @Test
    public void nullInputReturnsNull() {
        assertNull(GuiUtil.neutralizeExpressionLanguage(null));
    }

    @Test
    public void emptyInputReturnsEmpty() {
        assertEquals("", GuiUtil.neutralizeExpressionLanguage(""));
    }

    @Test
    public void benignIdentifierIsUnchanged() {
        String id = "server-config";
        assertEquals(id, GuiUtil.neutralizeExpressionLanguage(id));
    }

    @Test
    public void benignMessageIsUnchanged() {
        String msg = "Configuration saved successfully.";
        assertEquals(msg, GuiUtil.neutralizeExpressionLanguage(msg));
    }

    // --- #{} deferred EL (single-encoded attack vector) ------------------------

    @Test
    public void deferredElIntroducerIsBroken() {
        String payload = "#{''.class.forName('java.lang.Runtime').getMethod('getRuntime').invoke(null).exec('id')}";
        String result = GuiUtil.neutralizeExpressionLanguage(payload);
        assertFalse("Result must not contain raw #{", result.contains("#{"));
        // Verify it starts with the neutralized form
        assertEquals("#" + ZWS + "{", result.substring(0, 3));
    }

    @Test
    public void multipleDeferredElIntroducersAreAllBroken() {
        String payload = "#{a} and #{b}";
        String result = GuiUtil.neutralizeExpressionLanguage(payload);
        assertFalse(result.contains("#{"));
        assertEquals(2, countOccurrences(result, "#" + ZWS + "{"));
    }

    // --- ${} immediate EL (alternate attack vector) ----------------------------

    @Test
    public void immediateElIntroducerIsBroken() {
        String payload = "${''.class.forName('java.lang.Runtime')}";
        String result = GuiUtil.neutralizeExpressionLanguage(payload);
        assertFalse("Result must not contain raw ${", result.contains("${"));
        assertEquals("$" + ZWS + "{", result.substring(0, 3));
    }

    // --- double-encoding bypass: after URLDecoder.decode the #{} re-appears ----

    @Test
    public void neutralizedAfterDecodeClosesDoubleEncodingBypass() throws Exception {
        // Simulates a payload that survived getRequestValue as %23%7B...%7D
        // and was then decoded by UtilHandlers.decodeString.
        String decodedPayload = java.net.URLDecoder.decode(
                "%23%7B''.class.forName('java.lang.Runtime')%7D", "UTF-8");
        // decodedPayload is now: #{''.class.forName('java.lang.Runtime')}
        String result = GuiUtil.neutralizeExpressionLanguage(decodedPayload);
        assertFalse("Decoded+neutralized result must not contain raw #{", result.contains("#{"));
    }

    // --- helper ----------------------------------------------------------------

    private static int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) != -1) {
            count++;
            idx += sub.length();
        }
        return count;
    }
}
