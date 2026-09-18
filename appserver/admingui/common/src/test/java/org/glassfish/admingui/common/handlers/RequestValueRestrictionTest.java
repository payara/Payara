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
 */
package org.glassfish.admingui.common.handlers;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

/**
 * Unit tests for {@link RequestValueRestriction}.
 */
public class RequestValueRestrictionTest {

    // -------------------------------------------------------------------------
    // effectiveRestriction
    // -------------------------------------------------------------------------

    @Test
    public void explicitRestrictionWinsOverDefaultMap() {
        assertEquals(RequestValueRestriction.Restriction.URL, RequestValueRestriction.effectiveRestriction("cancelPage", "url"));
    }

    @Test
    public void explicitRestrictionWinsOverFallback() {
        assertEquals(RequestValueRestriction.Restriction.HTML, RequestValueRestriction.effectiveRestriction("anyKey", "html"));
    }

    @Test
    public void defaultMapAppliedForKnownRedirectKeys() {
        assertEquals(RequestValueRestriction.Restriction.REDIRECT, RequestValueRestriction.effectiveRestriction("cancelPage", null));
        assertEquals(RequestValueRestriction.Restriction.REDIRECT, RequestValueRestriction.effectiveRestriction("cancelTo", null));
        assertEquals(RequestValueRestriction.Restriction.REDIRECT, RequestValueRestriction.effectiveRestriction("listPageLink", null));
    }

    @Test
    public void defaultMapAppliedForKnownHtmlKeys() {
        assertEquals(RequestValueRestriction.Restriction.HTML, RequestValueRestriction.effectiveRestriction("alertSummary", null));
        assertEquals(RequestValueRestriction.Restriction.HTML, RequestValueRestriction.effectiveRestriction("alertDetail", null));
        assertEquals(RequestValueRestriction.Restriction.HTML, RequestValueRestriction.effectiveRestriction("alertType", null));
        assertEquals(RequestValueRestriction.Restriction.HTML, RequestValueRestriction.effectiveRestriction("filterValue", null));
    }

    @Test
    public void unknownKeyFallsBackToIdentifier() {
        assertEquals(RequestValueRestriction.Restriction.IDENTIFIER, RequestValueRestriction.effectiveRestriction("configName", null));
        assertEquals(RequestValueRestriction.Restriction.IDENTIFIER, RequestValueRestriction.effectiveRestriction("name", null));
    }

    @Test
    public void emptyExplicitRestrictionFallsBackToDefaultMap() {
        assertEquals(RequestValueRestriction.Restriction.REDIRECT, RequestValueRestriction.effectiveRestriction("cancelPage", ""));
    }

    // -------------------------------------------------------------------------
    // apply — null (missing value)
    // -------------------------------------------------------------------------

    @Test
    public void nullValueReturnedAsNullForAllRestrictions() {
        assertNull(RequestValueRestriction.apply(null, "identifier" ));
        assertNull(RequestValueRestriction.apply(null, "html"));
        assertNull(RequestValueRestriction.apply(null, "url"));
        assertNull(RequestValueRestriction.apply(null, "redirect"));
    }

    // -------------------------------------------------------------------------
    // apply — identifier
    // -------------------------------------------------------------------------

    @Test
    public void identifierAcceptsSimpleName() {
        assertEquals("myApp", RequestValueRestriction.apply("myApp", "identifier"));
    }

    @Test
    public void identifierAcceptsAllowedSpecialChars() {
        assertEquals("my-app.1/v2;tag:label#ref",
                RequestValueRestriction.apply("my-app.1/v2;tag:label#ref", "identifier"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void identifierRejectsValueStartingWithSpecialChar() {
        RequestValueRestriction.apply("-badstart", "identifier");
    }

    @Test(expected = IllegalArgumentException.class)
    public void identifierRejectsValueWithAngleBracket() {
        RequestValueRestriction.apply("a<script>", "identifier");
    }

    @Test(expected = IllegalArgumentException.class)
    public void identifierRejectsValueWithAmpersand() {
        RequestValueRestriction.apply("foo&bar", "identifier");
    }

    @Test(expected = IllegalArgumentException.class)
    public void identifierRejectsValueWithSpace() {
        RequestValueRestriction.apply("hello world", "identifier");
    }

    // -------------------------------------------------------------------------
    // apply — html
    // -------------------------------------------------------------------------

    @Test
    public void htmlEscapesSpecialChars() {
        assertEquals("&lt;b&gt;hello &amp; world&lt;/b&gt; say &quot;hi&quot;",
                RequestValueRestriction.apply("<b>hello & world</b> say \"hi\"", "html"));
    }

    @Test
    public void htmlPassesThroughSafeText() {
        assertEquals("hello world", RequestValueRestriction.apply("hello world", "html"));
    }

    @Test
    public void htmlNeutralizesHashEL() {
        // #{...} should be broken by inserting zero-width space after #
        String result = RequestValueRestriction.apply("#{malicious}", "html");
        assertEquals("#\u200B{malicious}", result);
    }

    @Test
    public void htmlNeutralizesDollarEL() {
        // ${...} should be broken by inserting zero-width space after $
        String result = RequestValueRestriction.apply("${malicious}", "html");
        assertEquals("$\u200B{malicious}", result);
    }

    @Test
    public void htmlNeutralizesELInComplexContent() {
        // HTML escaping plus EL neutralization
        String result = RequestValueRestriction.apply("<img src='x' onerror='alert(#{code})'>", "html");
        assertEquals("&lt;img src='x' onerror='alert(#\u200B{code})'&gt;", result);
    }

    // -------------------------------------------------------------------------
    // apply — url
    // -------------------------------------------------------------------------

    @Test
    public void urlEncodesReservedChars() {
        assertEquals("hello+world%2Fa%3Db%26c%3Dd", RequestValueRestriction.apply("hello world/a=b&c=d", "url"));
    }

    @Test
    public void urlPassesThroughUnreservedChars() {
        assertEquals("abc123", RequestValueRestriction.apply("abc123", "url"));
    }

    // -------------------------------------------------------------------------
    // apply — redirect
    // -------------------------------------------------------------------------

    @Test
    public void redirectAcceptsRelativePath() {
        assertEquals("/some/page?a=b", RequestValueRestriction.apply("/some/page?a=b", "redirect"));
    }

    @Test
    public void redirectEscapesHtmlCharsInValidPath() {
        assertEquals("/page?x=&lt;v&gt;&amp;y=&quot;q&quot;",
                RequestValueRestriction.apply("/page?x=<v>&y=\"q\"", "redirect"));
    }

    @Test
    public void redirectRejectsHttpScheme() {
        assertRejects("http://evil.com", "redirect");
        assertRejects("HTTP://evil.com", "redirect");
        assertRejects("hTtP://evil.com", "redirect");
    }

    @Test
    public void redirectRejectsHttpsScheme() {
        assertRejects("https://evil.com", "redirect");
        assertRejects("HTTPS://evil.com", "redirect");
        assertRejects("hTtPs://evil.com", "redirect");
    }

    @Test(expected = IllegalArgumentException.class)
    public void redirectRejectsProtocolRelativeUrl() {
        RequestValueRestriction.apply("//evil.com/path", "redirect");
    }

    @Test(expected = IllegalArgumentException.class)
    public void redirectRejectsSingleQuote() {
        RequestValueRestriction.apply("/page?x=foo'bar", "redirect");
    }

    @Test(expected = IllegalArgumentException.class)
    public void redirectRejectsBackslash() {
        RequestValueRestriction.apply("/page\\evil", "redirect");
    }

    @Test
    public void redirectAcceptsSimpleRelativePath() {
        assertEquals("someRelativePage.jsf",
                RequestValueRestriction.apply("someRelativePage.jsf", "redirect"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void redirectRejectsHashEL() {
        RequestValueRestriction.apply("/page?redir=#{evil}", "redirect");
    }

    @Test(expected = IllegalArgumentException.class)
    public void redirectRejectsDollarEL() {
        RequestValueRestriction.apply("/page?redir=${evil}", "redirect");
    }

    // -------------------------------------------------------------------------
    // apply — unknown restriction throws
    // -------------------------------------------------------------------------

    @Test(expected = IllegalArgumentException.class)
    public void unknownRestrictionThrows() {
        RequestValueRestriction.apply("validName", "bogus");
    }

    private static void assertRejects(String value, String restriction) {
        try {
            RequestValueRestriction.apply(value, restriction);
            fail("Expected IllegalArgumentException for: " + value);
        } catch (IllegalArgumentException e) {
            // expected
        }
    }
}
