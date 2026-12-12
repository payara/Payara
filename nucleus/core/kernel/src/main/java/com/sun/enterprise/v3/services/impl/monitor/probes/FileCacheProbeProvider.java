/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 1997-2010 Oracle and/or its affiliates. All rights reserved.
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

// Portions Copyright 2026 Payara Foundation and/or its affiliates

package com.sun.enterprise.v3.services.impl.monitor.probes;

import org.glassfish.external.probe.provider.annotations.Probe;
import org.glassfish.external.probe.provider.annotations.ProbeParam;
import org.glassfish.external.probe.provider.annotations.ProbeProvider;

/**
 * Probe provider interface for file-cache related events.
 * 
 * @author Alexey Stashok
 */
@ProbeProvider (moduleProviderName="glassfish", moduleName="kernel", probeProviderName="file-cache")
public interface FileCacheProbeProvider {
    @Probe(name="countHitEvent")
    default void countHitEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="countMissEvent")
    default void countMissEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="countInfoHitEvent")
    default void countInfoHitEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="countInfoMissEvent")
    default void countInfoMissEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="countContentHitEvent")
    default void countContentHitEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="countContentMissEvent")
    default void countContentMissEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="incOpenCacheEntriesEvent")
    default void incOpenCacheEntriesEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="decOpenCacheEntriesEvent")
    default void decOpenCacheEntriesEvent(@ProbeParam("fileCacheName") String fileCacheName) {}

    @Probe(name="addHeapSizeEvent")
    default void addHeapSizeEvent(@ProbeParam("fileCacheName") String fileCacheName,
            @ProbeParam("size") long size) {}

    @Probe(name="subHeapSizeEvent")
    default void subHeapSizeEvent(@ProbeParam("fileCacheName") String fileCacheName,
            @ProbeParam("size") long size) {}

    @Probe(name="addMappedMemorySizeEvent")
    default void addMappedMemorySizeEvent(
            @ProbeParam("fileCacheName") String fileCacheName,
            @ProbeParam("size") long size) {}

    @Probe(name="subMappedMemorySizeEvent")
    default void subMappedMemorySizeEvent(
            @ProbeParam("fileCacheName") String fileCacheName,
            @ProbeParam("size") long size) {}
}
