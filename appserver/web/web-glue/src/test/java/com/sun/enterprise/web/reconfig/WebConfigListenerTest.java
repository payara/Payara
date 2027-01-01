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
package com.sun.enterprise.web.reconfig;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;

import com.sun.enterprise.config.serverbeans.VirtualServer;
import com.sun.enterprise.web.WebContainer;
import java.beans.PropertyChangeEvent;
import java.util.logging.Logger;
import org.junit.Before;
import org.junit.Test;
import org.jvnet.hk2.config.UnprocessedChangeEvents;

/**
 * A web module that is the {@code default-web-module} of its virtual server is
 * the one that serves "/" and, with it, the server level endpoints (such as
 * MicroProfile Metrics, Health and OpenAPI) that are registered while that
 * module starts. Changing the default web module on a running server swaps the
 * module serving "/" without restarting it, which leaves those endpoints
 * unregistered and answering 404. The change must therefore only be applied on
 * restart, and the administrator told so.
 */
public class WebConfigListenerTest {

    private WebConfigListener listener;
    private VirtualServer virtualServer;

    @Before
    public void setUp() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);

        listener = new WebConfigListener();
        listener.setLogger(logger);
        listener.setContainer(mock(WebContainer.class));

        virtualServer = mock(VirtualServer.class);
    }

    @Test
    public void changingDefaultWebModuleIsReportedAsRequiringRestart() {
        PropertyChangeEvent event = new PropertyChangeEvent(virtualServer, "default-web-module", null, "clusterjsp");

        UnprocessedChangeEvents unprocessed = listener.changed(new PropertyChangeEvent[] { event });

        assertEquals(1, unprocessed.size());
        assertSame(event, unprocessed.getUnprocessed().get(0).getEvent());
    }

    @Test
    public void changingOtherVirtualServerAttributeIsNotReportedAsRequiringRestart() {
        PropertyChangeEvent event = new PropertyChangeEvent(virtualServer, "docroot", "/old", "/new");

        UnprocessedChangeEvents unprocessed = listener.changed(new PropertyChangeEvent[] { event });

        assertEquals(0, unprocessed.size());
    }
}
