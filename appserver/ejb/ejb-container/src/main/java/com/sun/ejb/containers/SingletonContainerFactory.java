/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2012-2013 Oracle and/or its affiliates. All rights reserved.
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

// Portions Copyright 2026 Payara Foundation and/or its affiliates.

package com.sun.ejb.containers;

import com.sun.ejb.Container;
import com.sun.ejb.ContainerFactory;
import com.sun.enterprise.security.SecurityManager;
import jakarta.inject.Singleton;
import org.glassfish.api.deployment.DeploymentContext;
import org.glassfish.ejb.deployment.descriptor.EjbDescriptor;
import org.glassfish.ejb.deployment.descriptor.EjbSessionDescriptor;
import org.jvnet.hk2.annotations.Service;

@Service(name = "SingletonContainerFactory")
@Singleton
public class SingletonContainerFactory extends BaseContainerFactory
        implements ContainerFactory {
    @Override
    public Container createContainer(EjbDescriptor ejbDescriptor,
                                     ClassLoader loader,
                                     DeploymentContext deployContext)
            throws Exception {
        // EjbApplication got this ContainerFactory by ejbDescriptor type
        // hence we can always cast
        assert ejbDescriptor instanceof EjbSessionDescriptor;
        EjbSessionDescriptor sd = (EjbSessionDescriptor) ejbDescriptor;
        AbstractSingletonContainer container;
        SecurityManager sm = getSecurityManager(ejbDescriptor);
        if (sd.hasContainerManagedConcurrency()) {
            container = new CMCSingletonContainer(ejbDescriptor, loader, sm);
        } else {
            container = new BMCSingletonContainer(ejbDescriptor, loader, sm);
        }
        try {
            container.initializeHome();
        } catch (Exception | Error e) {
            // a container that fails to create is never undeployed: shut it down to close its pool or cache
            // and its timers, and release what its monitoring registered even if the shutdown stopped early
            container.onShutdown();
            container.unregisterProbeListeners();
            throw e;
        }
        return container;
    }
}
