/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 1997-2012 Oracle and/or its affiliates. All rights reserved.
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
 *
 * Portions Copyright 2017-2026 Payara Foundation and/or its affiliates
 */

package org.glassfish.ejb.mdb;

import com.sun.appserv.connectors.internal.api.ResourceHandle;
import fish.payara.nucleus.healthcheck.stuck.StuckThreadsStore;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.opentracing.TelemetryContext;
import java.lang.reflect.Method;
import org.glassfish.ejb.api.MessageBeanListener;
import org.glassfish.ejb.mdb.MessageBeanContainer.MessageDeliveryType;
import org.glassfish.internal.api.Globals;


/**
 *
 *
 * @author Kenneth Saks
 */
public class MessageBeanListenerImpl implements MessageBeanListener {

    private final MessageBeanContainer container_;
    private ResourceHandle resourceHandle_;
    private final OpenTelemetryService openTelemetryService;
    private final StuckThreadsStore stuckThreadsStore;

    /**
     * The span of the delivery in progress on this thread. beforeMessageDelivery, deliverMessage and
     * afterMessageDelivery run on one thread, one after the other; the container commits or rolls back the
     * transaction of the delivery in afterMessageDelivery, so the span stays open until that call is done.
     * Static, so that the next delivery on the thread ends a span that was left open, whichever listener it is for.
     */
    private static final ThreadLocal<MdbTelemetry.Open> DELIVERY = new ThreadLocal<>();

    MessageBeanListenerImpl(MessageBeanContainer container, 
                            ResourceHandle handle) {
        container_ = container;

        // can be null
        resourceHandle_ = handle;
        
        openTelemetryService = Globals.getDefaultHabitat().getService(OpenTelemetryService.class);
        stuckThreadsStore = Globals.getDefaultHabitat().getService(StuckThreadsStore.class);
    }

    @Override
    public void setResourceHandle(ResourceHandle handle) {
        resourceHandle_ = handle;
    }

    @Override
    public ResourceHandle getResourceHandle() {
        return resourceHandle_;
    }

    @Override
    public void beforeMessageDelivery(Method method, boolean txImported) {
        container_.onEnteringContainer();   //Notify Callflow Agent
        container_.beforeMessageDelivery(method, MessageDeliveryType.Message, txImported, resourceHandle_);
    }
    
    @Override
    public Object deliverMessage(Object[] params) throws Throwable {
        if (stuckThreadsStore != null){
            stuckThreadsStore.registerThread(Thread.currentThread().getId());
        }
        try {
            // A span whose afterMessageDelivery never came must not stay current for this message.
            endDeliverySpan();
            // beforeMessageDelivery pushed the application's invocation, so its OpenTelemetry SDK is the current one.
            // The listener type is arbitrary: anything that is not a JMS message is delivered without a span.
            if (openTelemetryService != null && params != null && params.length > 0
                    && params[0] instanceof jakarta.jms.Message) {
                TelemetryContext telemetry = openTelemetryService.getCurrentContext();
                if (telemetry != null) {
                    MdbTelemetry.Open span = MdbTelemetry.open(telemetry.tracer(),
                            telemetry.sdk().getPropagators().getTextMapPropagator(), (jakarta.jms.Message) params[0],
                            container_.getEjbDescriptor().getEjbClassName());
                    DELIVERY.set(span);
                }
            }
            return container_.deliverMessage(params);
        } finally {
            if (stuckThreadsStore != null){
                stuckThreadsStore.deregisterThread(Thread.currentThread().getId());
            }
        }
    }

    @Override
    public void afterMessageDelivery() {
        try {
            // The container logs a failure of the bean or of the commit instead of throwing it: it is handed back here.
            Throwable failure = container_.completeMessageDelivery(resourceHandle_);
            MdbTelemetry.Open span = DELIVERY.get();
            if (failure != null && span != null) {
                span.recordFailure(failure);
            }
        } catch (RuntimeException | Error t) {
            MdbTelemetry.Open span = DELIVERY.get();
            if (span != null) {
                span.recordFailure(t);
            }
            throw t;
        } finally {
            container_.onLeavingContainer();    //Notify Callflow Agent
            endDeliverySpan();
        }
    }

    private void endDeliverySpan() {
        endOpenDeliverySpan();
    }

    /** Ends the span of the delivery on this thread, if there is one. */
    static void endOpenDeliverySpan() {
        MdbTelemetry.Open span = DELIVERY.get();
        if (span != null) {
            DELIVERY.remove();
            span.end();
        }
    }

}
