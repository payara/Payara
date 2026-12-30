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
package fish.payara.samples.probeclient;

import fish.payara.samples.proberar.ProbeConnection;
import fish.payara.samples.proberar.ProbeConnectionFactory;
import fish.payara.samples.proberar.ProbeConnectionFactoryImpl;
import fish.payara.samples.proberar.ProbeConnectionImpl;
import fish.payara.samples.proberar.ProbeManagedConnection;
import fish.payara.samples.proberar.ProbeManagedConnectionFactory;
import fish.payara.samples.proberar.ProbeResourceAdapter;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.jboss.shrinkwrap.api.spec.ResourceAdapterArchive;

import java.io.IOException;

/**
 * Builds the test resource adapter on the client side, for the {@code @Deployment} method. It stays out of the
 * support class because the container must never load the classes of the adapter into the test archive.
 */
final class ProbeRar {

    private static final String RA_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<connector xmlns=\"https://jakarta.ee/xml/ns/jakartaee\" version=\"2.0\">"
            + "<vendor-name>Payara</vendor-name><eis-type>probe</eis-type>"
            + "<resourceadapter-version>1.0</resourceadapter-version>"
            + "<resourceadapter><resourceadapter-class>" + ProbeResourceAdapter.class.getName()
            + "</resourceadapter-class><outbound-resourceadapter><connection-definition>"
            + "<managedconnectionfactory-class>" + ProbeManagedConnectionFactory.class.getName()
            + "</managedconnectionfactory-class>"
            + "<connectionfactory-interface>" + ProbeConnectionFactory.class.getName() + "</connectionfactory-interface>"
            + "<connectionfactory-impl-class>" + ProbeConnectionFactoryImpl.class.getName()
            + "</connectionfactory-impl-class>"
            + "<connection-interface>" + ProbeConnection.class.getName() + "</connection-interface>"
            + "<connection-impl-class>" + ProbeConnectionImpl.class.getName() + "</connection-impl-class>"
            + "</connection-definition><transaction-support>NoTransaction</transaction-support>"
            + "<reauthentication-support>false</reauthentication-support></outbound-resourceadapter>"
            + "</resourceadapter></connector>";

    private ProbeRar() {
    }

    /**
     * The test resource adapter: one connection definition (a connection factory that hands out pooled
     * connections whose {@code run()} submits a work), no inbound communication.
     */
    static byte[] bytes() throws IOException {
        JavaArchive classes = ShrinkWrap.create(JavaArchive.class, "proberar.jar")
                .addClasses(ProbeConnection.class, ProbeConnectionFactory.class, ProbeConnectionFactoryImpl.class,
                        ProbeConnectionImpl.class, ProbeManagedConnection.class, ProbeManagedConnectionFactory.class,
                        ProbeResourceAdapter.class);
        ResourceAdapterArchive rar = ShrinkWrap.create(ResourceAdapterArchive.class, ProbeClientApiSupport.RAR_RESOURCE)
                .addAsLibrary(classes)
                .addAsManifestResource(new StringAsset(RA_XML), "ra.xml");
        return rar.as(ZipExporter.class).exportAsInputStream().readAllBytes();
    }
}
