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
// Portions Copyright 2026 Payara Foundation and/or its affiliates
package org.glassfish.flashlight;

import java.util.logging.Logger;
import org.glassfish.logging.annotation.LogMessageInfo;
import org.glassfish.logging.annotation.LogMessagesResourceBundle;
import org.glassfish.logging.annotation.LoggerInfo;

/**
 * Logger information for the flashlight module.
 * @author  Jennifer Galloway
 */
/* Module private */
public class FlashlightLoggerInfo {
    public static final String LOGMSG_PREFIX = "NCLS-MON";
    
    @LogMessagesResourceBundle
    public static final String SHARED_LOGMESSAGE_RESOURCE = "org.glassfish.flashlight.LogMessages";
    
    @LoggerInfo(subsystem = "MON", description = "Flashlight Services", publish = true)
    public static final String MONITORING_LOGGER = "javax.enterprise.system.tools.monitor";
    private static final Logger monitoringLogger = Logger.getLogger(
                MONITORING_LOGGER, SHARED_LOGMESSAGE_RESOURCE);

    public static Logger getLogger() {
        return monitoringLogger;
    }
    
    @LogMessageInfo(
            message = "Listener class {0} implements the migrated probe provider interface(s) {1}; its @ProbeListener methods {2} for those probes are ignored",
            cause = "The class both implements a probe provider interface and declares @ProbeListener methods for its probes",
            action = "Remove the @ProbeListener methods, the interface methods receive the events",
            level = "WARNING")
    public static final String LISTENER_METHODS_SKIPPED = LOGMSG_PREFIX + "-00516";

    @LogMessageInfo(
            message = "Probe listener {0} threw {1}; further failures of this listener are not logged",
            cause = "A listener of a migrated probe provider threw an exception while an event was delivered",
            action = "Fix the listener; the exception did not reach the probing code or the other listeners",
            level = "WARNING")
    public static final String LISTENER_FAILED = LOGMSG_PREFIX + "-00517";

    @LogMessageInfo(
            message = "Listener class {0} has @ProbeListener methods for probes that no generated probe provider serves (yet): {1}; the listener is not registered until a provider for them is loaded",
            cause = "The probes belong to a probe provider class that the removed Flashlight agent used to serve, or the interface of the provider is not loaded yet",
            action = "Declare the probe provider as an interface, so that its dispatcher is generated at build time",
            level = "WARNING")
    public static final String LISTENER_PROBES_NOT_SERVED = LOGMSG_PREFIX + "-00518";

    @LogMessageInfo(
            message = "The enable-monitoring option(s) {0} have no effect in this release and are ignored",
            cause = "The options belonged to the removed Flashlight agent and DTrace support; they are only accepted so that existing scripts keep working",
            action = "Remove the option(s) from the command",
            level = "WARNING")
    public static final String IGNORED_OPTIONS = LOGMSG_PREFIX + "-00519";

}
