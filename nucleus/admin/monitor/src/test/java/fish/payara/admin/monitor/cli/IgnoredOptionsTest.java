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
package fish.payara.admin.monitor.cli;

import com.sun.enterprise.admin.report.PropsFileActionReporter;
import com.sun.enterprise.config.serverbeans.Config;
import com.sun.enterprise.config.serverbeans.Domain;
import com.sun.enterprise.config.serverbeans.MonitoringService;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;
import org.glassfish.admin.monitor.MLogger;
import org.glassfish.api.ActionReport;
import org.glassfish.api.Param;
import org.glassfish.api.admin.AdminCommand;
import org.glassfish.api.admin.AdminCommandContext;
import org.glassfish.api.admin.CommandModel;
import org.glassfish.api.admin.CommandRunner;
import org.glassfish.api.admin.ParameterMap;
import org.glassfish.common.util.admin.CommandModelImpl;
import org.glassfish.flashlight.FlashlightLoggerInfo;
import org.glassfish.flashlight.cli.EnableMonitoring;
import org.glassfish.hk2.api.PerLookup;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.hk2.utilities.ServiceLocatorUtilities;
import org.glassfish.internal.api.Target;
import org.glassfish.tests.utils.ConfigApiTest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.jvnet.hk2.annotations.Service;
import org.jvnet.hk2.config.ConfigSupport;
import org.jvnet.hk2.config.TransactionFailure;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The monitoring commands still accept the options of the removed Flashlight agent and DTrace support,
 * ignore their values and warn once. The commands run through the {@link CommandRunner} with a
 * {@link ParameterMap}, so the options are injected the way asadmin injects them.
 */
public class IgnoredOptionsTest extends ConfigApiTest {

    private final List<LogRecord> flashlightRecords = new ArrayList<>();
    private final List<LogRecord> monitorRecords = new ArrayList<>();
    private final Handler flashlightHandler = new RecordingHandler(flashlightRecords);
    private final Handler monitorHandler = new RecordingHandler(monitorRecords);

    private ServiceLocator habitat;
    private Domain domain;
    private CommandRunner commandRunner;

    @Before
    public void setUp() throws TransactionFailure {
        habitat = getHabitat();
        domain = habitat.getService(Domain.class);
        assertNotNull(domain);
        commandRunner = habitat.getService(CommandRunner.class);
        assertNotNull(commandRunner);
        registerTarget();
        registerStub("set-jmx-monitoring-configuration", new JmxMonitoringConfigurationStub());
        registerStub("set-rest-monitoring-configuration", new RestMonitoringConfigurationStub());
        resetMonitoring();
        FlashlightLoggerInfo.getLogger().addHandler(flashlightHandler);
        MLogger.getLogger().addHandler(monitorHandler);
    }

    @After
    public void tearDown() {
        FlashlightLoggerInfo.getLogger().removeHandler(flashlightHandler);
        MLogger.getLogger().removeHandler(monitorHandler);
    }

    @Test
    public void enableMonitoringAcceptsPidOptionsAndDtraceAndWarnsOnce() {
        assertObsoleteOptions(EnableMonitoring.class, "pid", "options", "dtrace");
        ParameterMap parameters = new ParameterMap();
        parameters.add("pid", "1234");
        parameters.add("options", "debug=true");
        parameters.add("dtrace", "true");
        parameters.add("modules", "web-container=LOW");
        ActionReport report = run("enable-monitoring", parameters);

        assertEquals(ActionReport.ExitCode.WARNING, report.getActionExitCode());
        assertEquals(1, occurrences(report.getMessage(), "have no effect"));
        assertTrue(report.getMessage(), report.getMessage().contains("--pid, --options, --dtrace"));
        assertEquals(1, warnings(flashlightRecords).size());
        assertTrue(formatted(warnings(flashlightRecords).get(0)).contains("--pid, --options, --dtrace"));
        assertEquals("true", monitoringService().getMonitoringEnabled());
    }

    @Test
    public void enableMonitoringWithoutIgnoredOptionsDoesNotWarn() {
        ActionReport report = run("enable-monitoring", new ParameterMap());

        assertEquals(ActionReport.ExitCode.SUCCESS, report.getActionExitCode());
        assertEquals(0, occurrences(report.getMessage(), "have no effect"));
        assertTrue(warnings(flashlightRecords).isEmpty());
        assertEquals("true", monitoringService().getMonitoringEnabled());
    }

    @Test
    public void setMonitoringServiceConfigurationAcceptsDtraceenabledAndWarnsOnce() {
        assertObsoleteOptions(SetMonitoringServiceConfiguration.class, "dtraceenabled");
        ParameterMap parameters = new ParameterMap();
        parameters.add("dtraceenabled", "true");
        parameters.add("mbeansenabled", "true");
        ActionReport report = run("set-monitoring-service-configuration", parameters);

        assertEquals(ActionReport.ExitCode.WARNING, report.getActionExitCode());
        assertEquals(1, occurrences(report.getMessage(), "have no effect"));
        assertTrue(report.getMessage(), report.getMessage().contains("--dtraceenabled"));
        assertEquals(1, warnings(monitorRecords).size());
        assertTrue(formatted(warnings(monitorRecords).get(0)).contains("--dtraceenabled"));
        assertEquals("true", monitoringService().getMbeanEnabled());
    }

    @Test
    public void setMonitoringServiceConfigurationWithoutDtraceenabledDoesNotWarn() {
        ParameterMap parameters = new ParameterMap();
        parameters.add("mbeansenabled", "true");
        ActionReport report = run("set-monitoring-service-configuration", parameters);

        assertEquals(ActionReport.ExitCode.SUCCESS, report.getActionExitCode());
        assertTrue(warnings(monitorRecords).isEmpty());
        assertEquals("true", monitoringService().getMbeanEnabled());
    }

    @Test
    public void setMonitoringConfigurationAcceptsDtraceEnabledAndWarnsOnce() {
        assertObsoleteOptions(SetMonitoringConfiguration.class, "dTraceEnabled");
        ParameterMap parameters = new ParameterMap();
        parameters.add("dTraceEnabled", "true");
        parameters.add("enabled", "true");
        ActionReport report = run("set-monitoring-configuration", parameters);

        assertEquals(ActionReport.ExitCode.WARNING, report.getActionExitCode());
        assertEquals(1, occurrences(report.getMessage(), "have no effect"));
        assertTrue(report.getMessage(), report.getMessage().contains("--dtraceenabled"));
        assertEquals(1, warnings(monitorRecords).size());
        assertTrue(formatted(warnings(monitorRecords).get(0)).contains("--dtraceenabled"));
        assertEquals("true", monitoringService().getMonitoringEnabled());
    }

    @Test
    public void setMonitoringConfigurationWithoutDtraceEnabledDoesNotWarn() {
        ParameterMap parameters = new ParameterMap();
        parameters.add("enabled", "true");
        ActionReport report = run("set-monitoring-configuration", parameters);

        assertEquals(ActionReport.ExitCode.SUCCESS, report.getActionExitCode());
        assertTrue(warnings(monitorRecords).isEmpty());
        assertEquals("true", monitoringService().getMonitoringEnabled());
    }

    private ActionReport run(String command, ParameterMap parameters) {
        ActionReport report = new PropsFileActionReporter();
        commandRunner.getCommandInvocation(command, report, adminSubject()).parameters(parameters).execute();
        return report;
    }

    private void registerTarget() {
        if (habitat.getServiceHandle(Target.class) == null) {
            ServiceLocatorUtilities.addOneConstant(habitat, new Target() {
                @Override
                public Config getConfig(String targetName) {
                    return domain.getConfigNamed("server-config");
                }
            }, null, Target.class);
        }
    }

    private void registerStub(String name, AdminCommand stub) {
        if (habitat.getServiceHandle(AdminCommand.class, name) == null) {
            ServiceLocatorUtilities.addOneConstant(habitat, stub, name, AdminCommand.class);
        }
    }

    /**
     * Resets the monitoring service so that each test sees its own change.
     */
    private void resetMonitoring() throws TransactionFailure {
        ConfigSupport.apply(monitoringServiceProxy -> {
            monitoringServiceProxy.setMonitoringEnabled("false");
            monitoringServiceProxy.setMbeanEnabled("false");
            return monitoringServiceProxy;
        }, monitoringService());
    }

    /**
     * Stands in for the JMX monitoring command, which is defined in another module that is not on the classpath
     * of this test. The command under test is still run through the {@link CommandRunner}.
     */
    @Service(name = "set-jmx-monitoring-configuration")
    @PerLookup
    public static class JmxMonitoringConfigurationStub implements AdminCommand {

        @Param(name = "target", optional = true)
        String target;

        @Override
        public void execute(AdminCommandContext context) {
            context.getActionReport().setActionExitCode(ActionReport.ExitCode.SUCCESS);
        }
    }

    /**
     * Stands in for the REST monitoring command, which is defined in another module that is not on the classpath
     * of this test. The command under test is still run through the {@link CommandRunner}.
     */
    @Service(name = "set-rest-monitoring-configuration")
    @PerLookup
    public static class RestMonitoringConfigurationStub implements AdminCommand {

        @Param(name = "target", optional = true)
        String target;

        @Override
        public void execute(AdminCommandContext context) {
            context.getActionReport().setActionExitCode(ActionReport.ExitCode.SUCCESS);
        }
    }

    private void assertObsoleteOptions(Class<? extends AdminCommand> command, String... options) {
        CommandModel model = new CommandModelImpl(command);
        for (String option : options) {
            CommandModel.ParamModel param = model.getModelFor(option);
            assertNotNull(command.getSimpleName() + " has no option " + option, param);
            assertTrue(option + " must be optional", param.getParam().optional());
            assertTrue(option + " must be listed as obsolete", param.getParam().obsolete());
        }
    }

    private MonitoringService monitoringService() {
        return domain.getConfigNamed("server-config").getMonitoringService();
    }

    private static List<LogRecord> warnings(List<LogRecord> records) {
        List<LogRecord> result = new ArrayList<>();
        for (LogRecord record : records) {
            if (record.getLevel() == Level.WARNING) {
                result.add(record);
            }
        }
        return result;
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        if (text == null) {
            return count;
        }
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) {
            count++;
        }
        return count;
    }

    private static String formatted(LogRecord record) {
        return new SimpleFormatter().formatMessage(record);
    }

    private static class RecordingHandler extends Handler {
        private final List<LogRecord> records;

        RecordingHandler(List<LogRecord> records) {
            this.records = records;
        }

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
