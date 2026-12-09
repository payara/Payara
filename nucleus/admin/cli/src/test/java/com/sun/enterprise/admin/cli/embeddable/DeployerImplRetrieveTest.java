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

package com.sun.enterprise.admin.cli.embeddable;

import com.sun.enterprise.admin.report.PlainTextActionReporter;
import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;
import org.glassfish.admin.payload.PayloadImpl;
import org.glassfish.api.ActionReport;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * FISH-15162: covers the {@code --retrieve} support of the embeddable {@link DeployerImpl}.
 * <p>
 * {@code DeployCommand.retrieveArtifacts} attaches every artifact with a {@code file-xfer-root} that is
 * the absolute retrieve directory chosen by the caller. A confined {@code PayloadFilesManager.Perm} rejects
 * that, so {@code DeployerImpl} must keep extracting through {@code Perm.unconfined}. Because
 * {@code extractPayload} only logs failures, every assertion is made on the files left on disk.
 */
public class DeployerImplRetrieveTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void retrievedFileIsExtractedIntoAbsoluteFileXferRoot() throws Exception {
        final File retrieveDir = tmp.newFolder("retrieve");
        final PayloadImpl.Outbound payload = PayloadImpl.Outbound.newInstance();
        attachLikeDeployCommand(payload, "myappClient.jar", "client jar content", retrieveDir);

        DeployerImpl.extractPayload(payload, newReport(), retrieveDir);

        final File extracted = new File(retrieveDir, "myappClient.jar");
        assertTrue("retrieved file must be written to the retrieve directory: " + extracted, extracted.isFile());
        assertEquals("client jar content", new String(Files.readAllBytes(extracted.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void retrievedFileWithSubdirectoryInItsNameIsExtracted() throws Exception {
        final File retrieveDir = tmp.newFolder("retrieve-nested");
        final PayloadImpl.Outbound payload = PayloadImpl.Outbound.newInstance();
        attachLikeDeployCommand(payload, "sub/dir/lib.jar", "nested content", retrieveDir);

        DeployerImpl.extractPayload(payload, newReport(), retrieveDir);

        final File extracted = new File(retrieveDir, "sub/dir/lib.jar");
        assertTrue("retrieved file must keep its relative path under the retrieve directory: " + extracted,
                extracted.isFile());
        assertEquals("nested content", new String(Files.readAllBytes(extracted.toPath()), StandardCharsets.UTF_8));
    }

    /**
     * Pins the FISH-14853 opt-out. FISH-14853 made {@code PayloadFilesManager.Perm} confined by default, with
     * {@code Perm.unconfined} as the explicit opt-out for trusted, caller-chosen destinations such as the
     * {@code --retrieve} directory. DeployerImpl was missed in that migration and kept using the confined
     * constructor, which rejects retrieved files outside the target directory, and nothing in CI noticed.
     * <p>
     * A regular {@code --retrieve} cannot tell the two apart (its {@code file-xfer-root} is the retrieve
     * directory itself, which a confined manager also accepts), so the other tests here pass either way. This one
     * uses a part whose {@code file-xfer-root} points outside the retrieve directory and fails if DeployerImpl
     * goes back to a confined {@code Perm}.
     */
    @Test
    public void fileXferRootOutsideRetrieveDirIsHonouredBecauseExtractionIsUnconfined() throws Exception {
        final File retrieveDir = tmp.newFolder("retrieve-unconfined");
        final File elsewhere = tmp.newFolder("elsewhere");
        final PayloadImpl.Outbound payload = PayloadImpl.Outbound.newInstance();
        attachLikeDeployCommand(payload, "outside.jar", "outside content", elsewhere);

        DeployerImpl.extractPayload(payload, newReport(), retrieveDir);

        final File extracted = new File(elsewhere, "outside.jar");
        assertTrue("extraction must stay unconfined (Perm.unconfined): " + extracted, extracted.isFile());
        assertEquals("outside content", new String(Files.readAllBytes(extracted.toPath()), StandardCharsets.UTF_8));
    }

    /** Mirrors how DeployCommand.retrieveArtifacts attaches each artifact. */
    private void attachLikeDeployCommand(final PayloadImpl.Outbound payload, final String partName,
            final String content, final File retrieveDir) throws Exception {
        final File source = tmp.newFile();
        Files.write(source.toPath(), content.getBytes(StandardCharsets.UTF_8));
        final Properties props = new Properties();
        props.setProperty("file-xfer-root", retrieveDir.getAbsolutePath().replace('\\', '/'));
        payload.attachFile("application/octet-stream", URI.create(partName), "files", props, source);
    }

    private ActionReport newReport() {
        final ActionReport report = new PlainTextActionReporter();
        report.setMessage("deployed");
        return report;
    }
}
