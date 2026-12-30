/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 * Portions Copyright [2019] Payara Foundation and/or its affiliates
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

package org.glassfish.flashlight.dispatch;

import java.util.Objects;
import org.glassfish.flashlight.FlashlightUtils;

/**
 * Base class of a generated {@code <Name>_ClientBridge}: adapts one {@code @ProbeListener}
 * client to the provider interface through final {@code MethodHandle} fields bound to the
 * client ({@code null} for a probe the client does not listen to). Immutable.
 */
public abstract class AbstractClientBridge {

    /** The client; the identity of this bridge for the duplicate rule of {@link AbstractProbeDispatch#add}. */
    final Object client;
    private final Class<?> clientClass;

    protected AbstractClientBridge(Object client) {
        this.client = Objects.requireNonNull(client, "client");
        this.clientClass = client.getClass();
    }

    /** The monitoring-enabled gate, read on every call; overridden by tests that run without a server. */
    protected boolean gate() {
        return FlashlightUtils.isMonitoringEnabled();
    }

    /** Isolation of one client call: rethrows a VirtualMachineError, else one WARNING per client class. */
    protected final void failed(Throwable failure) {
        AbstractProbeDispatch.reportOnce(clientClass, failure);
    }
}
