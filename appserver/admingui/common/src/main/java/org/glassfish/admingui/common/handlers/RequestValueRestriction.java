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

import org.glassfish.config.support.Constants;
import org.glassfish.admingui.common.util.GuiUtil;

import java.net.URLEncoder;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Pure-function helpers for the {@code valueRestriction} parameter of
 * {@code getRequestValue}.
 *
 * <p>All HTML-escaped outputs are further processed to neutralize EL
 * expression introducers ({@code #{} and ${}) via
 * {@link GuiUtil#neutralizeExpressionLanguage(String)}. This prevents
 * JSFTemplating's variable substitution from evaluating user-supplied data
 * as EL expressions.</p>
 *
 * <p>Supported restriction values:</p>
 * <ul>
 *   <li><b>identifier</b> (default) — value must match
 *       {@code [A-Za-z0-9_][A-Za-z0-9\-_./;:#]*}; HTTP 400 on mismatch;
 *       HTML-escapes {@code < > &} and neutralizes EL introducers</li>
 *   <li><b>html</b> — HTML-escapes {@code < > & "} and neutralizes EL introducers</li>
 *   <li><b>url</b> — {@code URLEncoder.encode(UTF-8)}</li>
 *   <li><b>redirect</b> — rejects values that start with {@code http://},
 *       {@code https://}, or {@code //}, or that contain {@code '}, {@code \},
 *       {@code #{}, or {@code ${}}; HTTP 400 on mismatch; HTML-escapes
 *       {@code < > & "} and neutralizes EL introducers</li>
 * </ul>
 */
class RequestValueRestriction {

    enum Restriction {
        IDENTIFIER, HTML, URL, REDIRECT;

        String apply(String value) {
            if (value == null) {
                return null;
            }
            return switch (this) {
                case IDENTIFIER -> applyIdentifier(value);
                case HTML       -> escapeHtml(value);
                case URL        -> URLEncoder.encode(value, StandardCharsets.UTF_8);
                case REDIRECT   -> applyRedirect(value);
            };
        }
    }

    /**
     * Accepts the same inputs as {@code NAME_APP_REGEX} in
     * {@code org.glassfish.config.support.Constants}.
     */
    static final Pattern IDENTIFIER_PATTERN = Pattern.compile(Constants.NAME_APP_REGEX);


    static final String[] PARAMS_REDIRECT = {"listPageLink", "cancelTo", "cancelPage", "contextRef", "contextRoot",
            "targetPageLink", "extraArgs", "generalPage", "parentPage" };
    static final String[] PARAMS_HTML = {"alertType", "alertSummary", "alertDetail", "filterValue", "description"};
    static {
        Map<String,Restriction> mapping = new HashMap<>();
        Stream.of(PARAMS_REDIRECT).forEach(p -> mapping.put(p, Restriction.REDIRECT));
        Stream.of(PARAMS_HTML).forEach(p -> mapping.put(p, Restriction.HTML));
        DEFAULT_RESTRICTIONS = Map.copyOf(mapping);
    }
    /**
     * Keys that carry a well-known default restriction even when the template
     * does not specify {@code valueRestriction} explicitly.
     */
    static final Map<String, Restriction> DEFAULT_RESTRICTIONS;

    private RequestValueRestriction() {
    }

    /**
     * Resolves the effective restriction for a given key and optional explicit
     * override.  Explicit {@code valueRestriction} wins; otherwise the
     * {@link #DEFAULT_RESTRICTIONS} map is consulted; falling back to
     * {@code "identifier"}.
     */
    static Restriction effectiveRestriction(String key, String explicitRestriction) {
        if (explicitRestriction != null && !explicitRestriction.isEmpty()) {
            return Restriction.valueOf(explicitRestriction.toUpperCase());
        }
        return DEFAULT_RESTRICTIONS.getOrDefault(key, Restriction.IDENTIFIER);
    }

    static String apply(String value, String restriction) {
        return apply(null, value, restriction);
    }

    /**
     * Validates and transforms a raw HTTP request parameter value according to
     * the given restriction.
     *
     * @return {@code null} if {@code value} is {@code null} (key absent from request)
     * @throws IllegalArgumentException if the value fails the restriction's
     *         validation rules; the caller should respond with HTTP 400
     */
    static String apply(String key, String value, String restriction) {
        if (value == null) {
            return null;
        }
        Restriction restr = effectiveRestriction(key, restriction);
        return restr.apply(value);
    }

    private static String applyIdentifier(String value) {
        if (!IDENTIFIER_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Request parameter value '" + value + "' does not match the identifier restriction pattern");
        }
        return escapeHtml(value);
    }

    private static String applyRedirect(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || value.startsWith("//")) {
            throw new IllegalArgumentException(
                    "Request parameter value must not be an absolute URL");
        }
        if (value.contains("'") || value.contains("\\")) {
            throw new IllegalArgumentException(
                    "Request parameter value must not contain quote or backslash characters");
        }
        if (value.contains("#{") || value.contains("${")) {
            throw new IllegalArgumentException(
                    "Request parameter value must not contain EL expression introducers");
        }
        return escapeHtml(value);
    }

    private static String escapeHtml(String s) {
        String escaped = s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
        // Neutralize EL introducers to prevent evaluation via JSFTemplating variable substitution
        return GuiUtil.neutralizeExpressionLanguage(escaped);
    }
}
