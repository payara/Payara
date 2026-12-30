/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 1997-2013 Oracle and/or its affiliates. All rights reserved.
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
// Portions Copyright 2019-2026 Payara Foundation and/or its affiliates

package org.glassfish.flashlight.provider;

import org.glassfish.api.monitoring.ProbeInfo;
import org.glassfish.flashlight.client.ProbeHandle;

/**
 * The description of a probe. Probes are delivered by generated dispatchers, nothing in the server
 * creates a {@code FlashlightProbe} any more or fires it; the type is kept so that code that
 * implements {@code ProbeClientMediator.transformProbes(Object, List<FlashlightProbe>)}
 * still compiles.
 */
public class FlashlightProbe
        implements ProbeHandle, ProbeInfo{

    public FlashlightProbe(int id, Class providerClazz, String moduleProviderName,
            String moduleName, String probeProviderName, String probeName,
            String[] probeParamNames, Class[] paramTypes, String [] profileNames) {
        this.id = id;
        this.providerClazz = providerClazz;
        this.moduleProviderName = moduleProviderName;
        this.moduleName = moduleName;
        this.probeProviderName = probeProviderName;
        this.probeName = probeName;
        this.probeDesc = moduleProviderName + ":" + moduleName + ":" +
                probeProviderName + ":" + probeName;
        this.profileNames = profileNames;
        this.probeParamNames = probeParamNames;
        this.paramTypes = paramTypes;
    }

    public int getId() {
        return id;
    }

    public String getModuleProviderName() {
        return moduleProviderName;
    }

    public String getModuleName() {
        return moduleName;
    }

    public String getProbeProviderName() {
        return probeProviderName;
    }

    public String getProbeName() {
        return probeName;
    }

    public String[] getProbeParamNames() {
        return probeParamNames;
    }

    public Class[] getParamTypes() {
        return paramTypes;
    }

    public String getProviderJavaMethodName() {
        return providerJavaMethodName;
    }

    public void setProviderJavaMethodName(String providerJavaMethodName) {
        this.providerJavaMethodName = providerJavaMethodName;
    }

    public String getProbeDesc() {
        return probeDesc;
    }

    public static String getProbeDesc(String moduleProviderName,
                                    String moduleName,
                                    String probeProviderName,
                                    String probeName){
        return (moduleProviderName + ":" + moduleName + ":" +
                probeProviderName + ":" + probeName);
    }

    public Class getProviderClazz() {
        return providerClazz;
    }

    public String[] getProfileNames() {
        return profileNames;
    }

    @Override
    public String toString() {
        StringBuilder sbldr = new StringBuilder(probeDesc);
        String delim = " (";
        for (int i = 0; i < paramTypes.length; i++) {
            sbldr.append(delim).append((paramTypes[i] == null) ? " " : paramTypes[i].getName());
            sbldr.append(" ").append((probeParamNames[i] == null) ? " " : probeParamNames[i]);
            delim = ", ";
        }
        if (paramTypes.length == 0)
            sbldr.append(" (");
        sbldr.append(")");

        return sbldr.toString();
    }

    private final int id;
    private final Class providerClazz;
    private final String moduleProviderName;
    private final String moduleName;
    private final String probeName;
    private final String probeProviderName;
    private final String[] probeParamNames;
    private final Class[] paramTypes;
    private String providerJavaMethodName;
    private final String probeDesc;
    private final String[] profileNames;
}
