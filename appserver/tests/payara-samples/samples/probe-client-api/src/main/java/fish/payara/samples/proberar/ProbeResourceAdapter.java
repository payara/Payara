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
package fish.payara.samples.proberar;

import jakarta.resource.ResourceException;
import jakarta.resource.spi.ActivationSpec;
import jakarta.resource.spi.BootstrapContext;
import jakarta.resource.spi.ResourceAdapter;
import jakarta.resource.spi.ResourceAdapterInternalException;
import jakarta.resource.spi.endpoint.MessageEndpointFactory;
import jakarta.resource.spi.work.Work;
import jakarta.resource.spi.work.WorkException;
import javax.transaction.xa.XAResource;
import java.util.logging.Logger;

/**
 * Resource adapter of the probe suite: keeps its bootstrap context to submit works through the work manager of
 * the server, and reports whether its class loader sees the Flashlight dispatch package.
 */
public class ProbeResourceAdapter implements ResourceAdapter {

    private static final Logger LOGGER = Logger.getLogger("probe-rar");
    private static final String[] DISPATCH_CLASSES = {
        "org.glassfish.flashlight.dispatch.ProbeDispatchers",
        "org.glassfish.flashlight.dispatch.AbstractProbeDispatch",
        "org.glassfish.flashlight.dispatch.AbstractClientBridge"
    };

    private static volatile BootstrapContext context;

    @Override
    public void start(BootstrapContext bootstrapContext) throws ResourceAdapterInternalException {
        context = bootstrapContext;
        LOGGER.info("probe-rar dispatch package " + dispatchVisibility());
    }

    @Override
    public void stop() {
        context = null;
    }

    /** Whether the class loader of the adapter loads the classes that generated dispatchers extend. */
    static String dispatchVisibility() {
        ClassLoader loader = ProbeResourceAdapter.class.getClassLoader();
        StringBuilder answer = new StringBuilder();
        try {
            for (String name : DISPATCH_CLASSES) {
                Class<?> loaded = Class.forName(name, false, loader);
                answer.append(answer.length() == 0 ? "visible: " : ", ")
                        .append(loaded.getSimpleName()).append(" loaded by ").append(loaded.getClassLoader());
            }
            return answer + "; adapter loader chain " + chain(loader);
        } catch (ClassNotFoundException | LinkageError e) {
            return "not visible: " + e + "; adapter loader chain " + chain(loader);
        }
    }

    private static String chain(ClassLoader loader) {
        StringBuilder chain = new StringBuilder();
        for (ClassLoader each = loader; each != null; each = each.getParent()) {
            chain.append(chain.length() == 0 ? "" : " -> ").append(each.getClass().getName());
        }
        return chain.toString();
    }

    /** Runs one trivial work through the work manager of the server and waits for it. */
    static void runWork() throws WorkException {
        context.getWorkManager().doWork(new Work() {
            @Override
            public void run() {
            }

            @Override
            public void release() {
            }
        });
    }

    @Override
    public void endpointActivation(MessageEndpointFactory factory, ActivationSpec spec) throws ResourceException {
        throw new ResourceException("no inbound communication");
    }

    @Override
    public void endpointDeactivation(MessageEndpointFactory factory, ActivationSpec spec) {
    }

    @Override
    public XAResource[] getXAResources(ActivationSpec[] specs) {
        return null;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ProbeResourceAdapter;
    }

    @Override
    public int hashCode() {
        return ProbeResourceAdapter.class.hashCode();
    }
}
