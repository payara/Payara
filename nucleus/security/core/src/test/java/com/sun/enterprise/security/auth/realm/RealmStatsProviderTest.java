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

package com.sun.enterprise.security.auth.realm;

import static org.junit.Assert.assertEquals;

import com.sun.enterprise.config.serverbeans.Config;
import com.sun.enterprise.security.auth.realm.certificate.CertificateRealm;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import org.junit.Before;
import org.junit.Test;

/**
 * The realm count is the number of realms the {@link RealmsManager} holds, no matter when the
 * statistics provider was created or bound relative to the realm events.
 */
public class RealmStatsProviderTest {

    private static final String OWN_CONFIG = "server-config";

    private RealmsManager manager;

    @Before
    public void createManager() throws Exception {
        manager = new RealmsManager();
        Config config = (Config) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Config.class},
                (proxy, method, args) -> method.getName().equals("getName") ? OWN_CONFIG : null);
        Field field = RealmsManager.class.getDeclaredField("config");
        field.setAccessible(true);
        field.set(manager, config);
    }

    @Test
    public void countIncludesRealmsLoadedBeforeTheStatsProviderExists() {
        manager.putIntoLoadedRealms("admin-realm", new CertificateRealm());
        manager.putIntoLoadedRealms("file", new CertificateRealm());
        manager.putIntoLoadedRealms("certificate", new CertificateRealm());

        RealmStatsProvider provider = new RealmStatsProvider(manager);

        assertEquals(3, provider.getRealmCount().getCount());
    }

    @Test
    public void countFollowsAddReplaceRemoveAndIgnoresOtherConfigs() {
        RealmStatsProvider provider = new RealmStatsProvider(manager);
        assertEquals(0, provider.getRealmCount().getCount());

        manager.putIntoLoadedRealms("admin-realm", new CertificateRealm());
        manager.putIntoLoadedRealms("file", new CertificateRealm());
        assertEquals(2, provider.getRealmCount().getCount());

        manager.putIntoLoadedRealms("file", new CertificateRealm());
        manager.putIntoLoadedRealms("other-config", "file", new CertificateRealm());
        assertEquals(2, provider.getRealmCount().getCount());

        manager.removeFromLoadedRealms("file");
        manager.removeFromLoadedRealms("file");
        assertEquals(1, provider.getRealmCount().getCount());

        manager.removeFromLoadedRealms("admin-realm");
        assertEquals(0, provider.getRealmCount().getCount());
    }

    @Test
    public void realmEventsDoNotChangeTheCount() {
        RealmStatsProvider provider = new RealmStatsProvider(manager);
        manager.putIntoLoadedRealms("admin-realm", new CertificateRealm());

        provider.realmAddedEvent("admin-realm");
        provider.realmAddedEvent("admin-realm");
        provider.realmRemovedEvent("unknown");

        assertEquals(1, provider.getRealmCount().getCount());
    }
}
