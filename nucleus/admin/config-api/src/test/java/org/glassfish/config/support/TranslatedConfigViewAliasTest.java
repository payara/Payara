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
package org.glassfish.config.support;

import com.sun.enterprise.security.store.DomainScopedPasswordAliasStore;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.hk2.utilities.ServiceLocatorUtilities;
import org.glassfish.tests.utils.Utils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * This test evaluate that getRealPasswordFromAlias must not rely on the alias store having been lazily loaded
 * by an earlier call.
 */
public class TranslatedConfigViewAliasTest {

    private ServiceLocator habitat;

    @Before
    public void setup() throws Exception {
        resetCachedAliasStore();
        habitat = Utils.getNewHabitat();
        TranslatedConfigView.setHabitat(habitat);
    }

    @After
    public void teardown() throws Exception {
        habitat.shutdown();
        TranslatedConfigView.setHabitat(null);
        resetCachedAliasStore();
    }

    @Test
    public void realPasswordResolvedWithoutPriorLazyInitialisation() throws Exception {
        ServiceLocatorUtilities.addOneConstant(habitat, aliasStoreWith("AWS_ACCESS_KEY_ID", "secret"),
                null, DomainScopedPasswordAliasStore.class);

        assertEquals("secret", TranslatedConfigView.getRealPasswordFromAlias("${ALIAS=AWS_ACCESS_KEY_ID}"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingAliasThrowsIllegalArgumentException() throws Exception {
        ServiceLocatorUtilities.addOneConstant(habitat, aliasStoreWith("OTHER", "secret"),
                null, DomainScopedPasswordAliasStore.class);

        TranslatedConfigView.getRealPasswordFromAlias("${ALIAS=AWS_ACCESS_KEY_ID}");
    }

    @Test(expected = IllegalStateException.class)
    public void unavailableAliasStoreThrowsIllegalStateException() throws Exception {
        TranslatedConfigView.getRealPasswordFromAlias("${ALIAS=AWS_ACCESS_KEY_ID}");
    }

    private static DomainScopedPasswordAliasStore aliasStoreWith(String alias, String password) {
        return (DomainScopedPasswordAliasStore) Proxy.newProxyInstance(
                DomainScopedPasswordAliasStore.class.getClassLoader(),
                new Class<?>[] {DomainScopedPasswordAliasStore.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "containsKey":
                            return alias.equals(args[0]);
                        case "get":
                            return alias.equals(args[0]) ? password.toCharArray() : null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private static void resetCachedAliasStore() throws Exception {
        Field field = TranslatedConfigView.class.getDeclaredField("domainPasswordAliasStore");
        field.setAccessible(true);
        field.set(null, null);
    }
}
