/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *    Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *     The contents of this file are subject to the terms of either the GNU
 *     General Public License Version 2 only ("GPL") or the Common Development
 *     and Distribution License("CDDL") (collectively, the "License").  You
 *     may not use this file except in compliance with the License.  You can
 *     obtain a copy of the License at
 *     https://github.com/payara/Payara/blob/main/LICENSE.txt
 *     See the License for the specific
 *     language governing permissions and limitations under the License.
 *
 *     When distributing the software, include this License Header Notice in each
 *     file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *     GPL Classpath Exception:
 *     The Payara Foundation designates this particular file as subject to the "Classpath"
 *     exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *     file that accompanied this code.
 *
 *     Modifications:
 *     If applicable, add the following below the License Header, with the fields
 *     enclosed by brackets [] replaced by your own identifying information:
 *     "Portions Copyright [year] [name of copyright owner]"
 *
 *     Contributor(s):
 *     If you wish your version of this file to be governed by only the CDDL or
 *     only the GPL Version 2, indicate your decision by adding "[Contributor]
 *     elects to include this software in this distribution under the [CDDL or GPL
 *     Version 2] license."  If you don't indicate a single choice of license, a
 *     recipient has the option to distribute your version of this file under
 *     either the CDDL, the GPL Version 2 or to extend the choice of license to
 *     its licensees as provided above.  However, if you add GPL Version 2 code
 *     and therefore, elected the GPL Version 2 license, then the option applies
 *     only if the new code is made subject to such option by the copyright
 *     holder.
 */
package org.glassfish.ejb.mdb;

import fish.payara.opentracing.InstrumentationAttributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import jakarta.jms.Destination;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.Queue;
import jakarta.jms.TemporaryQueue;
import jakarta.jms.TemporaryTopic;
import jakarta.jms.Topic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Delivers a JMS message to a message-driven bean inside a CONSUMER span. The trace context the producer put into the
 * message properties is extracted, so the trace continues from the producer to the bean.
 * <p>
 * The span is opened when the message is delivered and ends when the delivery is complete. For a container-managed
 * transaction that includes the commit or rollback, which the container does after the bean returned (see
 * {@link #open}), so a rollback is reported on this span.
 */
final class MdbTelemetry {

    private static final Logger LOGGER = Logger.getLogger(MdbTelemetry.class.getName());

    /** JMS property names cannot contain a dash, so the propagation keys are stored with this instead. */
    private static final String DASH = "__dash__";

    /** The code that delivers the message; it may throw anything. */
    @FunctionalInterface
    interface Delivery {
        Object deliver() throws Throwable;
    }

    /** Reads the propagation keys from the message properties. Only String values are propagation data. */
    private static final TextMapGetter<Message> GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Message message) {
            try {
                List<String> keys = new ArrayList<>();
                Enumeration<?> names = message.getPropertyNames();
                while (names != null && names.hasMoreElements()) {
                    keys.add(names.nextElement().toString().replace(DASH, "-"));
                }
                return keys;
            } catch (JMSException e) {
                LOGGER.log(Level.WARNING, "The properties of the message could not be read for trace propagation: "
                        + e.getMessage(), e);
                return Collections.emptyList();
            }
        }

        @Override
        public String get(Message message, String key) {
            if (message == null) {
                return null;
            }
            try {
                Object value = message.getObjectProperty(key.replace("-", DASH));
                return value instanceof String ? (String) value : null;
            } catch (JMSException e) {
                LOGGER.log(Level.WARNING, "The property " + key + " of the message could not be read for trace "
                        + "propagation: " + e.getMessage(), e);
                return null;
            }
        }
    };

    private MdbTelemetry() {
    }

    /** A delivery span that is current on the thread until {@link #end()}. */
    static final class Open {
        private final Span span;
        private final Scope scope;

        private Open(Span span, Scope scope) {
            this.span = span;
            this.scope = scope;
        }

        void recordFailure(Throwable failure) {
            span.recordException(failure);
            span.setStatus(StatusCode.ERROR);
        }

        /** Closes the scope on the thread that opened it, then ends the span. */
        void end() {
            try {
                scope.close();
            } finally {
                span.end();
            }
        }
    }

    /**
     * Runs the delivery in a span that ends when it is done. A failure is recorded and rethrown unchanged.
     *
     * @param mdbClass the name of the bean class
     */
    static Object deliver(Tracer tracer, TextMapPropagator propagator, Message message, String mdbClass,
            Delivery body) throws Throwable {
        Open open = open(tracer, propagator, message, mdbClass);
        try {
            return body.deliver();
        } catch (Throwable t) {
            open.recordFailure(t);
            throw t;
        } finally {
            open.end();
        }
    }

    /**
     * Starts the delivery span and makes it current; the caller ends it. The listener uses this form because the
     * container commits or rolls back the transaction of the delivery after the bean returned, in a later call on the
     * same thread: ending the span at the end of the bean would leave a rollback outside of it.
     */
    static Open open(Tracer tracer, TextMapPropagator propagator, Message message, String mdbClass) {
        Context producer = propagator.extract(Context.root(), message, GETTER);
        SpanContext producerSpan = Span.fromContext(producer).getSpanContext();
        boolean ambient = Span.current().getSpanContext().isValid();

        Destination destination = destinationOf(message);
        boolean temporary = destination instanceof TemporaryQueue || destination instanceof TemporaryTopic;
        String destinationName = temporary ? null : nameOf(destination);

        SpanBuilder builder = tracer.spanBuilder(destinationName == null ? "process" : "process " + destinationName)
                .setSpanKind(SpanKind.CONSUMER)
                .setAttribute(InstrumentationAttributes.MESSAGING_SYSTEM, "jms")
                .setAttribute(InstrumentationAttributes.MESSAGING_OPERATION_TYPE, "process")
                .setAttribute(InstrumentationAttributes.MESSAGING_OPERATION_NAME, "onMessage")
                .setAttribute(InstrumentationAttributes.CODE_FUNCTION_NAME, mdbClass + ".onMessage");
        if (destinationName != null) {
            builder.setAttribute(InstrumentationAttributes.MESSAGING_DESTINATION_NAME, destinationName);
        }
        if (temporary) {
            builder.setAttribute(InstrumentationAttributes.MESSAGING_DESTINATION_TEMPORARY, true);
        }
        String messageId = read("JMSMessageID", message::getJMSMessageID);
        if (messageId != null) {
            builder.setAttribute(InstrumentationAttributes.MESSAGING_MESSAGE_ID, messageId);
        }
        String conversationId = read("JMSCorrelationID", message::getJMSCorrelationID);
        if (conversationId != null) {
            builder.setAttribute(InstrumentationAttributes.MESSAGING_MESSAGE_CONVERSATION_ID, conversationId);
        }

        // A link to the producer is the default. One-to-one push delivery with no span around it (the MDB case) is
        // also a child of the producer; with a span already open, that span stays the parent.
        if (producerSpan.isValid()) {
            builder.addLink(producerSpan);
            if (!ambient) {
                builder.setParent(producer);
            }
        } else if (!ambient) {
            builder.setNoParent();
        }

        Span span = builder.startSpan();
        return new Open(span, span.makeCurrent());
    }

    private interface Read {
        String read() throws JMSException;
    }

    /** A header the provider could not read is left out: the delivery of the message does not depend on it. */
    private static String read(String header, Read read) {
        try {
            return read.read();
        } catch (JMSException e) {
            LOGGER.log(Level.WARNING, "The header " + header + " of the message could not be read for telemetry: "
                    + e.getMessage(), e);
            return null;
        }
    }

    private static Destination destinationOf(Message message) {
        try {
            return message.getJMSDestination();
        } catch (JMSException e) {
            LOGGER.log(Level.WARNING, "The destination of the message could not be read for telemetry: "
                    + e.getMessage(), e);
            return null;
        }
    }

    private static String nameOf(Destination destination) {
        try {
            if (destination instanceof Queue) {
                return ((Queue) destination).getQueueName();
            } else if (destination instanceof Topic) {
                return ((Topic) destination).getTopicName();
            }
        } catch (JMSException e) {
            LOGGER.log(Level.WARNING, "The name of the destination could not be read for telemetry: "
                    + e.getMessage(), e);
        }
        return null;
    }
}
