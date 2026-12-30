/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2023-2024 Payara Foundation and/or its affiliates. All rights reserved.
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

package fish.payara.embedded;

import java.io.File;
import java.io.IOException;
import java.util.logging.FileHandler;
import java.util.logging.Handler;
import java.util.logging.Logger;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.glassfish.embeddable.GlassFish;
import org.glassfish.embeddable.GlassFishRuntime;
import org.glassfish.embeddable.GlassFishProperties;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class EmbeddedDeploymentIT {

    private static final String SUCCESS_MESSAGE = "clusterjsp was successfully deployed";

    @Test
    public void DeployCluster() throws Exception {
        // failsafe sets "basedir" to this module's directory, whatever the working directory is
        File basedir = new File(System.getProperty("basedir", ".")).getCanonicalFile();
        File war = new File(basedir, "../test-apps/clusterjsp.war").getCanonicalFile();
        assertTrue(war.isFile(), "Test application not found: " + war);

        File logFile = new File(basedir, "target/testEmbeddedDeploymentLog.xml");
        logFile.getParentFile().mkdirs();

        Logger rootLogger = Logger.getLogger("");
        Handler[] originalHandlers = rootLogger.getHandlers();
        FileHandler handler = new FileHandler(logFile.getPath(), false);
        GlassFishRuntime runtime = null;
        GlassFish glassfish = null;
        try {
            runtime = GlassFishRuntime.bootstrap();
            GlassFishProperties glassfishProperties = new GlassFishProperties();
            glassfishProperties.setPort("http-listener", 9080);
            glassfishProperties.setPort("https-listener", 9845);
            glassfish = runtime.newGlassFish(glassfishProperties);

            // capture the server log in a file, instead of the console, to check it afterwards
            for (Handler original : originalHandlers) {
                rootLogger.removeHandler(original);
            }
            rootLogger.addHandler(handler);

            glassfish.start();
            String appName = glassfish.getDeployer().deploy(war);
            // the embedded Deployer reports a failed deployment by returning null, not by throwing
            assertNotNull(appName, "Deployment of " + war + " failed, see " + logFile);
        } finally {
            rootLogger.removeHandler(handler);
            handler.close();
            for (Handler original : originalHandlers) {
                rootLogger.addHandler(original);
            }
            if (glassfish != null) {
                glassfish.stop();
                glassfish.dispose();
            }
            if (runtime != null) {
                // the runtime is a singleton per JVM, so a later bootstrap would fail without this
                runtime.shutdown();
            }
        }

        assertTrue(parseLog(logFile), "Log " + logFile + " does not contain: " + SUCCESS_MESSAGE);
    }

    public boolean parseLog(File file) throws Exception {
        boolean testSuccess = false;
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        // the log declares a relative logger.dtd, which is not next to the log file generated under target/
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        DocumentBuilder db = dbf.newDocumentBuilder();
        Document doc = db.parse(file);
        doc.getDocumentElement().normalize();
        NodeList nodeList = doc.getElementsByTagName("record");
        // nodeList is not iterable, so we are using a for loop
        for (int itr = 0; itr < nodeList.getLength(); itr++) {
            Node node = nodeList.item(itr);
            Element eElement = (Element) node;
            String logLevel = eElement.getElementsByTagName("level").item(0).getTextContent();
            String logMessage = eElement.getElementsByTagName("message").item(0).getTextContent();

            if (!logLevel.equals("INFO")) {
                System.out.println(logLevel + " - " + logMessage);
            }
            if (logMessage.contains(SUCCESS_MESSAGE)) {
                System.out.println("RESULT = " + SUCCESS_MESSAGE);
                testSuccess = true;
            }
        }
        return testSuccess;
    }

}
