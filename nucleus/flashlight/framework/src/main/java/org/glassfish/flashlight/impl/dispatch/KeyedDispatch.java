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

package org.glassfish.flashlight.impl.dispatch;

import java.util.List;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;

/**
 * Keyed dispatch entry points for the factory and the mediator. This package is not exported
 * by the bundle; the implementation is installed by ProbeDispatchers.
 */
public final class KeyedDispatch {

    public interface Access {
        <T> T get(Class<T> providerInterface, String key);
        void release(Object dispatcher);
        List<ProbeClientMethodHandle> bindListener(Object listener, String key);
    }

    private static volatile Access access;

    private KeyedDispatch() {
    }

    /** Called once from the static initializer of ProbeDispatchers. */
    public static void install(Access implementation) {
        access = implementation;
    }

    public static <T> T get(Class<T> providerInterface, String key) {
        return access().get(providerInterface, key);
    }

    public static void release(Object dispatcher) {
        access().release(dispatcher);
    }

    public static List<ProbeClientMethodHandle> bindListener(Object listener, String key) {
        return access().bindListener(listener, key);
    }

    private static Access access() {
        Access current = access;
        if (current == null) {
            try {
                Class.forName("org.glassfish.flashlight.dispatch.ProbeDispatchers", true,
                        KeyedDispatch.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
            current = access;
        }
        return current;
    }
}
