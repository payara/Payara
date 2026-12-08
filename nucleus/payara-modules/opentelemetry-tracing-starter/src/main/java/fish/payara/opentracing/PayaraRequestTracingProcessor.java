/*
 *
 *  DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *  Copyright (c) 2023-2026 Payara Foundation and/or its affiliates. All rights reserved.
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
 *
 */

package fish.payara.opentracing;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import fish.payara.notification.requesttracing.EventType;
import fish.payara.notification.requesttracing.RequestTraceSpan;
import fish.payara.notification.requesttracing.RequestTraceSpanLog;
import fish.payara.nucleus.requesttracing.RequestTracingService;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;

/**
 * Maps OpenTelemetry spans to Payara Tracing Spans.
 * The models are quite different, OTEL one being much more precise. In order to keep Payara Tracing running, we feed it
 * with following data:
 * <ul>
 *     <li>Sampled root spans, and propagated spans are created as root spans in tracing service.</li>
 *     <li>Payara spans are created with parent reference to OTEL spans</li>
 *     <li>non-root spans are traced as "request spans", which should make them included in current trace</li>
 *     <li>Nesting is decided by the ambient scope (Context.current()): a span created inside an open scope belongs to that trace. A span created without making it current (no open scope) is not recognised as nested and starts a new legacy trace, which replaces any trace open on that thread.</li>
 *     <li>A root span whose trace is no longer the one open on the ending thread (async completion on another
 *     thread, or the trace was already ended, e.g. by the legacy HTTP root in ContainerMapper) is reported as a
 *     root-only trace from a fresh copy, so a span that may already be published is never mutated. If another
 *     request's trace is open on that thread, the root is dropped instead of replacing that trace.</li>
 *     <li>A SERVER span whose parent is a stale local context (not part of a tracked trace) is also reported as the start of a legacy trace.</li>
 * </ul>
 */
class PayaraRequestTracingProcessor implements SpanProcessor {
    private static final Logger LOG = Logger.getLogger(PayaraRequestTracingProcessor.class.getName());
    private final RequestTracingService requestTracingService;

    private static final class RootState {
        /** The span Request Tracing started, or {@code null} if it declined the trace. */
        final RequestTraceSpan span;
        final String traceId;

        RootState(RequestTraceSpan span, String traceId) {
            this.span = span;
            this.traceId = traceId;
        }
    }

    // Keyed by span id so an unended span is not pinned in memory. A root that never ends still leaves its
    // small entry here until shutdown(); add expiry if that ever shows up in practice.
    private final ConcurrentMap<String, RootState> rootInProgressSpans = new ConcurrentHashMap<>();

    public PayaraRequestTracingProcessor(RequestTracingService requestTracingService) {
        this.requestTracingService = requestTracingService;
    }

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
        if (!span.getSpanContext().isSampled() || !requestTracingService.isRequestTracingEnabled()) {
            return;
        }
        // If an open scope on this thread belongs to a tracked trace, the span is nested in it and must not start (and wipe) a trace.
        Span current = Span.fromContext(Context.current());
        if (current.getSpanContext().isValid() && hasTrackedRoot(current.getSpanContext().getTraceId())) {
            return;
        }
        var parent = span.getParentSpanContext();
        String traceId = span.getSpanContext().getTraceId();

        // Rule 1: parent is not valid (local root)
        // Rule 2: parent is valid AND remote
        // Rule 3: span kind is SERVER AND parent is valid and local AND no tracked root with same trace id
        boolean isRule1 = !parent.isValid();
        boolean isRule2 = parent.isValid() && parent.isRemote();
        boolean isRule3 = span.getKind() == SpanKind.SERVER && parent.isValid() && !parent.isRemote() && !hasTrackedRoot(traceId);

        if (isRule1 || isRule2 || isRule3) {
            // The trace store is thread-bound: drop a trace left open on this thread (e.g. its root ended on another thread).
            requestTracingService.discardTrace();
            EventType eventType = (parent.isValid() && parent.isRemote()) ? EventType.PROPAGATED_TRACE : EventType.TRACE_START;
            // null when Request Tracing declines the trace (sampling, admin listener); the root is still tracked so its
            // children are not taken for roots, and its end reports nothing.
            RequestTraceSpan started = requestTracingService.startTrace(createSpan(span, eventType));
            // Tracked only once startTrace returned: if it throws, the span is never handed out and onEnd never runs.
            rootInProgressSpans.put(span.getSpanContext().getSpanId(), new RootState(started, traceId));
        }
    }

    /** Whether the trace open on this thread is the one this root started. */
    private boolean ownsOpenTrace(RootState root, boolean traceOpen) {
        return traceOpen && root.span.getId().equals(requestTracingService.getStartingTraceID());
    }

    // Linear scan over in-flight roots per sampled span start; index by trace id if that ever shows up in profiles.
    private boolean hasTrackedRoot(String traceId) {
        for (RootState root : rootInProgressSpans.values()) {
            if (root.traceId.equals(traceId)) {
                return true;
            }
        }
        return false;
    }

    private static RequestTraceSpan createSpan(ReadableSpan span, EventType type) {
        return new RequestTraceSpan(type, span.getName(), parseTraceId(span.getSpanContext().getTraceId()),
                parseTraceId(span.getSpanContext().getSpanId()), RequestTraceSpan.SpanContextRelationshipType.ChildOf);
    }

    @Override
    public boolean isStartRequired() {
        return true;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        if (!span.getSpanContext().isSampled()) {
            return;
        }
        RootState root = rootInProgressSpans.remove(span.getSpanContext().getSpanId());
        if (!requestTracingService.isRequestTracingEnabled()) {
            return;
        }
        // Decide whether the span is reported before toSpanData(): it copies every attribute and event under the
        // span's lock, and most of the paths below throw the result away.
        boolean traceOpen = requestTracingService.isTraceInProgress();
        if (root == null) {
            if (!traceOpen) {
                return; // a plain event outside any trace is discarded by Request Tracing anyway
            }
            var data = span.toSpanData();
            requestTracingService.traceSpan(fill(data, createTraceSpan(data)), endMillis(data));
            return;
        }
        if (root.span == null) {
            // Declined at start; deciding again here would sample the same request twice.
            return;
        }
        if (ownsOpenTrace(root, traceOpen)) {
            var data = span.toSpanData();
            requestTracingService.traceSpan(fill(data, root.span), endMillis(data));
            return;
        }
        if (traceOpen) {
            // Another request's trace is open on this thread (e.g. async completion inside it); the thread-bound store
            // cannot hold two traces, and reporting this root would replace that one.
            if (LOG.isLoggable(Level.FINE)) { // the name is read under the span's lock
                LOG.log(Level.FINE, "Dropping root span {0}: another trace is open on this thread", span.getName());
            }
            return;
        }
        var data = span.toSpanData();
        RequestTraceSpan copy = fill(data, createSpan(span, root.span.getEventType()));
        // startTrace samples again, so with sampleRate < 1 a root ending on another thread is sampled twice;
        // add an unconditional start in RequestTracingService if that matters.
        if (requestTracingService.startTrace(copy) != null) {
            requestTracingService.traceSpan(copy, endMillis(data));
        }
    }

    /**
     * End time in milliseconds, rounded up: Request Tracing computes the duration as end minus the span's
     * nanosecond start, so truncating would give a negative duration to a span that ends within its first millisecond.
     */
    private static long endMillis(SpanData data) {
        return (data.getEndEpochNanos() + 999_999L) / 1_000_000L;
    }

    @Override
    public CompletableResultCode shutdown() {
        rootInProgressSpans.clear();
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    private static final long NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    private RequestTraceSpan fill(SpanData data, RequestTraceSpan result) {
        // The name can change after start (e.g. the HTTP route is added when the server span ends).
        result.setEventName(data.getName());
        result.setStartInstant(Instant.ofEpochSecond(
                data.getStartEpochNanos() / NANOS_PER_SECOND,
                data.getStartEpochNanos() % NANOS_PER_SECOND));
        result.setTraceEndTime(Instant.ofEpochSecond(data.getEndEpochNanos() / NANOS_PER_SECOND,
                data.getEndEpochNanos() % NANOS_PER_SECOND));
        result.setSpanDuration(data.getEndEpochNanos() - data.getStartEpochNanos());
        data.getAttributes().forEach((key, value) -> result.addSpanTag(key.getKey(), value.toString()));
        data.getEvents().forEach(ev -> result.addSpanLog(convert(ev)));
        // exporter has no access to baggage, that goes to propagators only.
        return result;
    }

    private RequestTraceSpan createTraceSpan(SpanData data) {
        // A plain event: TRACE_START and PROPAGATED_TRACE make RequestTrace drop everything recorded so far.
        RequestTraceSpan result = new RequestTraceSpan(EventType.REQUEST_EVENT, data.getName(), parseTraceId(data),
                parseTraceId(data.getSpanId()), RequestTraceSpan.SpanContextRelationshipType.ChildOf);
        return result;
    }

    private RequestTraceSpanLog convert(EventData ev) {
        var result = new RequestTraceSpanLog(TimeUnit.NANOSECONDS.toMillis(ev.getEpochNanos()), ev.getName());
        ev.getAttributes().forEach((k, v) -> result.addLogEntry(k.getKey(), String.valueOf(v)));
        return result;
    }

    private UUID parseTraceId(SpanData data) {
        return parseTraceId(data.getTraceId());
    }

    static UUID parseTraceId(String traceId) {
        if (traceId.length() >= 32) {
            // Long.parseLong does not like unsigned data
            // we trim everything beyond 32nd byte
            long high = parseUnsignedHex(traceId, 0, 0);
            long low = parseUnsignedHex(traceId, 16, 0);
            return new UUID(high, low);
        } else {
            long high = 0;
            if (traceId.length() > 16) {
                high = parseUnsignedHex(traceId, 0, 32 - traceId.length());
            }
            long low = parseUnsignedHex(traceId, Math.max(traceId.length() - 16, 0), Math.max(16 - traceId.length(), 0));
            return new UUID(high, low);
        }
    }

    static long parseUnsignedHex(CharSequence input, int start, int padding) {
        long result = 0;
        for (int i = start, shift = 60 - 4 * padding; shift >= 0; i++, shift -= 4) {
            long digit = Character.digit(input.charAt(i), 16);
            result |= digit << shift;
        }
        return result;
    }
}
