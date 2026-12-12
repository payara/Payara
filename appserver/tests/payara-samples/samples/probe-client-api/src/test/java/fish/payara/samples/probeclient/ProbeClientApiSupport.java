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

import com.sun.enterprise.admin.report.PlainTextActionReporter;
import fish.payara.samples.PayaraTestShrinkWrap;
import fish.payara.samples.probeclient.Recorder.Call;
import org.glassfish.api.ActionReport;
import org.glassfish.api.admin.CommandRunner;
import org.glassfish.api.admin.ParameterMap;
import org.glassfish.flashlight.client.ProbeClientMediator;
import org.glassfish.flashlight.client.ProbeClientMethodHandle;
import org.glassfish.hk2.api.ServiceLocator;
import org.glassfish.internal.api.Globals;
import org.glassfish.internal.api.InternalSystemAdministrator;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.asset.Asset;
import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.jboss.shrinkwrap.api.spec.WebArchive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Filter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Predicate;

/**
 * Shared helpers for the probe client API tests: the mediator lookup, level and
 * monitoring-enabled changes through the admin command {@code set}, the await helper for legacy
 * (asynchronous) delivery, and HTTP traffic against the deployed WAR.
 */
public final class ProbeClientApiSupport {

    public static final String POOL_NAME = "H2Pool";

    private static final long AWAIT_TIMEOUT_MILLIS = 10_000;
    /** The legacy transformer retransforms probe classes on a 200 ms updater thread; 500 ms outlasts one pass. */
    private static final long QUIET_MILLIS = 500;
    /** Admin listener of the parent's domain1 and its admin user, which has no password in the samples. */
    private static final int ADMIN_PORT = 4848;
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASSWORD = "";
    private static final String MONITORING = "configs.config.server-config.monitoring-service.";
    private static final String[] MODULES = {
        "http-service", "web-container", "jdbc-connection-pool", "connector-connection-pool", "connector-service",
        "transaction-service", "security", "ejb-container", "jvm"
    };

    private ProbeClientApiSupport() {
    }

    /** Traffic that is sent while waiting for the first delivery. */
    public interface Traffic {
        void send() throws Exception;
    }

    public static ProbeClientMediator mediator() {
        return locator().getService(ProbeClientMediator.class);
    }

    private static ServiceLocator locator() {
        return Globals.getDefaultBaseServiceLocator();
    }

    public static void setModuleLevel(String module, String level) {
        runSet(MONITORING + "module-monitoring-levels." + module + "=" + level);
    }

    public static void setMonitoringEnabled(boolean enabled) {
        runSet(MONITORING + "monitoring-enabled=" + enabled);
    }

    /**
     * Returns the monitoring settings this suite changes to the state of a fresh domain: monitoring enabled,
     * all levels OFF. Called from every test class, so that a restart does not start from a warm state.
     */
    public static void resetLevels() {
        try {
            setMonitoringEnabled(true);
        } finally {
            for (String module : MODULES) {
                setModuleLevel(module, "OFF");
            }
        }
    }

    private static final String LISTENER_PACKAGE = "fish.payara.samples.probeclient.listeners.";
    private static final String MONITOR_LOGGER = "javax.enterprise.system.tools.monitor";
    private static final String PROBES_NOT_SERVED = "NCLS-MON-00518";

    /**
     * The warnings that the product logs about the listeners of this suite, because a test registers a listener
     * that cannot be served (an unknown probe, a probe whose provider is not loaded yet). Used in a try block: while
     * it is open, exactly that message (NCLS-MON-00518) about classes of the suite's listener package is kept out of
     * the server log and kept here for the test to check; every other record, from the same logger or from any
     * other, is logged as usual.
     */
    public static final class ExpectedWarnings implements AutoCloseable {

        private final Logger logger = Logger.getLogger(MONITOR_LOGGER);
        private final Filter previous = logger.getFilter();
        private final List<LogRecord> captured = new CopyOnWriteArrayList<>();

        private ExpectedWarnings() {
            logger.setFilter(record -> {
                if (isExpected(record)) {
                    captured.add(record);
                    return false;
                }
                return previous == null || previous.isLoggable(record);
            });
        }

        private static boolean isExpected(LogRecord record) {
            Object[] parameters = record.getParameters();
            return record.getLevel() == Level.WARNING
                    && PROBES_NOT_SERVED.equals(record.getMessage())
                    && parameters != null && parameters.length > 0
                    && String.valueOf(parameters[0]).contains(LISTENER_PACKAGE);
        }

        /** How many NCLS-MON-00518 warnings were kept for the listener class with the given simple name. */
        public long notServed(String listenerSimpleName) {
            return count(PROBES_NOT_SERVED, listenerSimpleName);
        }

        private long count(String key, String listenerSimpleName) {
            return captured.stream()
                    .filter(record -> key.equals(record.getMessage()))
                    .filter(record -> String.valueOf(record.getParameters()[0]).contains(LISTENER_PACKAGE + listenerSimpleName))
                    .count();
        }

        @Override
        public void close() {
            logger.setFilter(previous);
        }
    }

    public static ExpectedWarnings expectWarningsOfSuiteListeners() {
        return new ExpectedWarnings();
    }

    /** Sets a configuration attribute with the admin command {@code set}, for example {@code resources.jdbc-connection-pool.H2Pool.max-pool-size=64}. */
    public static void setConfig(String assignment) {
        runSet(assignment);
    }

    private static void runSet(String assignment) {
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", assignment);
        runCommand("set", parameters);
    }

    private static void runCommand(String command, ParameterMap parameters) {
        ActionReport report = new PlainTextActionReporter();
        InternalSystemAdministrator administrator = locator().getService(InternalSystemAdministrator.class);
        locator().getService(CommandRunner.class)
                .getCommandInvocation(command, report, administrator.getSubject())
                .parameters(parameters)
                .execute();
        if (report.getActionExitCode() != ActionReport.ExitCode.SUCCESS) {
            throw new IllegalStateException(command + " " + parameters + " failed: " + report.getMessage());
        }
    }

    /** Deploys the archive in the given file under the given application name and context root (null for a RAR). */
    public static void deploy(Path war, String name, String contextRoot) {
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", war.toString());
        parameters.add("name", name);
        if (contextRoot != null) {
            parameters.add("contextroot", contextRoot);
        }
        runCommand("deploy", parameters);
    }

    public static void undeploy(String name) {
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", name);
        runCommand("undeploy", parameters);
    }

    /** Creates a file realm named {@code name} that reads the key file of the default realm. */
    public static void createAuthRealm(String name) {
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", name);
        parameters.add("classname", "com.sun.enterprise.security.auth.realm.file.FileRealm");
        parameters.add("property", "file=${com.sun.aas.instanceRoot}/config/keyfile:jaas-context=fileRealm");
        runCommand("create-auth-realm", parameters);
    }

    public static void deleteAuthRealm(String name) {
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", name);
        runCommand("delete-auth-realm", parameters);
    }

    public static final String RAR_NAME = "proberar";
    public static final String RAR_RESOURCE = RAR_NAME + ".rar";
    public static final String RAR_POOL = "ProbeRaPool";
    public static final String RAR_JNDI = "probe/ProbeRaResource";
    public static final String RAR_CONNECTION_FACTORY = "fish.payara.samples.proberar.ProbeConnectionFactory";

    /**
     * Deploys the test RAR (carried by the test archive as the resource {@link #RAR_RESOURCE}), configures
     * it and creates one connector connection pool and one connector resource for it.
     */
    public static void createProbeRaPool() throws IOException {
        deployResource(RAR_RESOURCE, RAR_NAME, null);
        ParameterMap config = new ParameterMap();
        config.add("DEFAULT", RAR_NAME);
        runCommand("create-resource-adapter-config", config);
        ParameterMap pool = new ParameterMap();
        pool.add("DEFAULT", RAR_POOL);
        pool.add("raname", RAR_NAME);
        pool.add("connectiondefinition", RAR_CONNECTION_FACTORY);
        pool.add("transactionsupport", "NoTransaction");
        pool.add("steadypoolsize", "1");
        pool.add("maxpoolsize", "4");
        runCommand("create-connector-connection-pool", pool);
        ParameterMap resource = new ParameterMap();
        resource.add("DEFAULT", RAR_JNDI);
        resource.add("poolname", RAR_POOL);
        runCommand("create-connector-resource", resource);
    }

    /** Removes what {@link #createProbeRaPool()} created, in reverse order; every step is tried. */
    public static void deleteProbeRaPool() {
        removeQuietly("delete-connector-resource", RAR_JNDI);
        removeQuietly("delete-connector-connection-pool", RAR_POOL);
        removeQuietly("delete-resource-adapter-config", RAR_NAME);
        removeQuietly("undeploy", RAR_NAME);
    }

    private static final String NETWORK_LISTENERS =
            "configs.config.server-config.network-config.network-listeners.network-listener.";

    /**
     * Creates a thread pool of its own with {@code threads} threads (minimum and maximum) and a network listener
     * on {@code port} that is served by that pool and speaks the protocol of the listener on {@code servedPort}.
     * The pool starts its threads when the listener starts, so a probe listener that is registered before this
     * call sees one thread-allocated event per thread.
     */
    public static void createListenerWithOwnThreadPool(String pool, String listener, int port, int threads,
            int servedPort) throws Exception {
        String protocol = protocolOfListenerOnPort(servedPort);
        ParameterMap poolParameters = new ParameterMap();
        poolParameters.add("DEFAULT", pool);
        poolParameters.add("maxthreadpoolsize", String.valueOf(threads));
        poolParameters.add("minthreadpoolsize", String.valueOf(threads));
        runCommand("create-threadpool", poolParameters);
        ParameterMap listenerParameters = new ParameterMap();
        listenerParameters.add("DEFAULT", listener);
        listenerParameters.add("listenerport", String.valueOf(port));
        listenerParameters.add("protocol", protocol);
        listenerParameters.add("threadpool", pool);
        runCommand("create-network-listener", listenerParameters);
    }

    /** The protocol of the network listener that serves the given port: its name differs between Server and Micro. */
    private static String protocolOfListenerOnPort(int port) throws Exception {
        String ports = commandText("get", NETWORK_LISTENERS + "*.port", false);
        Matcher matcher = Pattern.compile("network-listener\\.([^.\\s]+)\\.port\\s*=\\s*" + port + "\\b").matcher(ports);
        if (!matcher.find()) {
            throw new IllegalStateException("no network listener on port " + port + " in: " + ports);
        }
        String protocol = commandText("get", NETWORK_LISTENERS + matcher.group(1) + ".protocol", false);
        Matcher found = Pattern.compile("\\.protocol\\s*=\\s*(\\S+)").matcher(protocol);
        if (!found.find()) {
            throw new IllegalStateException("no protocol of listener " + matcher.group(1) + " in: " + protocol);
        }
        return found.group(1);
    }

    /**
     * Removes what {@link #createListenerWithOwnThreadPool} created. Deleting a network listener does not close its
     * port, so the listener is disabled first, which does; every step is tried.
     */
    public static void deleteListenerWithOwnThreadPool(String pool, String listener) {
        try {
            runSet(NETWORK_LISTENERS + listener + ".enabled=false");
        } catch (IllegalStateException notThere) {
            // not created by the test, or already removed
        }
        removeQuietly("delete-network-listener", listener);
        removeQuietly("delete-threadpool", pool);
    }

    /** A port that is free now. */
    public static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /**
     * The lines of the server log of the domain that runs the test, or null when the server has no log file
     * (Payara Micro logs to its output). Only in the container: the property is the one of the server.
     */
    public static List<String> serverLogLines() throws IOException {
        String instanceRoot = System.getProperty("com.sun.aas.instanceRoot");
        if (instanceRoot == null) {
            return null;
        }
        Path log = Path.of(instanceRoot, "logs", "server.log");
        return Files.isRegularFile(log) ? Files.readAllLines(log, StandardCharsets.UTF_8) : null;
    }

    public static final String H2_DATA_SOURCE = "org.h2.jdbcx.JdbcDataSource";
    public static final String H2_DRIVER = "org.h2.Driver";

    /**
     * Creates an in-memory H2 connection pool and a JDBC resource for it, with the statement cache on (and the SQL
     * trace when {@code sqlTrace}), so that the statistics provider of the resource adapter is registered with
     * the pool. The
     * resource adapter that serves the pool follows from {@code resType}: {@code javax.sql.XADataSource} is
     * {@code __xa_jdbc_ra}, {@code java.sql.Driver} is {@code __dm_jdbc_ra}.
     */
    public static void createH2Pool(String pool, String jndiName, String resType, boolean sqlTrace) {
        boolean driver = "java.sql.Driver".equals(resType);
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", pool);
        parameters.add(driver ? "driverclassname" : "datasourceclassname", driver ? H2_DRIVER : H2_DATA_SOURCE);
        parameters.add("restype", resType);
        parameters.add("property", (driver ? "url" : "URL") + "=jdbc\\:h2\\:mem\\:" + pool);
        parameters.add("statementcachesize", "5");
        if (sqlTrace) {
            parameters.add("sqltracelisteners", "com.sun.gjc.util.SQLTraceLogger");
        }
        runCommand("create-jdbc-connection-pool", parameters);
        ParameterMap resource = new ParameterMap();
        resource.add("DEFAULT", jndiName);
        resource.add("connectionpoolid", pool);
        runCommand("create-jdbc-resource", resource);
    }

    /** Removes what {@link #createH2Pool} created; every step is tried. */
    public static void deleteH2Pool(String pool, String jndiName) {
        removeQuietly("delete-jdbc-resource", jndiName);
        removeQuietly("delete-jdbc-connection-pool", pool);
    }

    private static void removeQuietly(String command, String operand) {
        ParameterMap parameters = new ParameterMap();
        parameters.add("DEFAULT", operand);
        try {
            runCommand(command, parameters);
        } catch (IllegalStateException notThere) {
            // not created by the test, or already removed
        }
    }

    /**
     * Deploys the WAR that the test archive carries as the resource {@code resource}, with a temporary file
     * as the deployment source.
     */
    public static void deployResource(String resource, String name, String contextRoot) throws IOException {
        Path file = Files.createTempFile(name, resource.substring(resource.lastIndexOf('.')));
        try (InputStream in = ProbeClientApiSupport.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + resource);
            }
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            deploy(file, name, contextRoot);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static final String ADMIN_SETTINGS = "probe-admin.properties";

    /**
     * Client side, called from the {@code @Deployment} method: the admin port and user of the test server travel
     * into the container as a resource of the test archive, because the container cannot see the system properties
     * of the test JVM.
     */
    public static Asset adminSettingsAsset() {
        Properties properties = new Properties();
        properties.setProperty("port", String.valueOf(ADMIN_PORT));
        properties.setProperty("user", ADMIN_USER);
        properties.setProperty("password", ADMIN_PASSWORD);
        properties.setProperty("containerType", String.valueOf(System.getProperty("payara.containerType")));
        StringWriter out = new StringWriter();
        try {
            properties.store(out, null);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return new StringAsset(out.toString());
    }

    public static String adminSettingsResource() {
        return ADMIN_SETTINGS;
    }

    private static volatile URL adminServletBase;
    private static final AtomicLong ADMIN_SERVLET_REQUESTS = new AtomicLong();

    /**
     * True when the server is Payara Micro, which has no admin listener and so no REST interface: the system
     * property of the test JVM when running as client, the admin settings resource of the test archive in the
     * container.
     */
    public static boolean isMicro() {
        try {
            return "MICRO".equals(adminSettings().getProperty("containerType", System.getProperty("payara.containerType")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Client side on Payara Micro: sets and reads go through the {@code /admin} servlet of the deployed archive
     * at the given base URL, because there is no admin listener. In the container, commands run directly.
     */
    public static void useAdminServlet(URL base) {
        adminServletBase = base;
    }

    /**
     * The name, and so the context root, of the test archive on Payara Micro. The Micro remote connector deploys an
     * archive under its own name, and the Micro context root is that name. Every archive of the suite is named this
     * way on Micro, so that the client knows where the admin servlet of the running class is; Arquillian undeploys
     * the archive of a class after the class, so the name is free for the next one.
     */
    public static final String MICRO_ADMIN_CONTEXT_ROOT = "probe-admin";

    /** Client side on Payara Micro: the admin servlet is at the given context root of the Micro on {@code payara.micro.httpPort}. */
    public static void useAdminServletAtContextRoot(String contextRoot) throws Exception {
        useAdminServlet(URI.create("http://localhost:" + System.getProperty("payara.micro.httpPort") + "/" + contextRoot + "/").toURL());
    }

    /** The test archive of a class: named {@link #MICRO_ADMIN_CONTEXT_ROOT} on Payara Micro, otherwise as the samples give it. */
    public static WebArchive probeWebArchive() {
        WebArchive archive = PayaraTestShrinkWrap.getWebArchive();
        if (!isMicro()) {
            return archive;
        }
        return ShrinkWrap.create(WebArchive.class, MICRO_ADMIN_CONTEXT_ROOT + ".war").merge(archive);
    }

    /**
     * The number of requests sent to the {@code /admin} servlet so far. They go through the same web container
     * that the tests count, so exact deltas of the request counters have to subtract them.
     */
    public static long adminServletRequests() {
        return ADMIN_SERVLET_REQUESTS.get();
    }

    /** Runs set or get and returns the exit code on the first line and the output after it. */
    private static String commandText(String command, String argument, boolean monitor) throws Exception {
        if (adminServletBase == null) {
            ParameterMap parameters = new ParameterMap();
            parameters.add("DEFAULT", argument);
            if (monitor) {
                parameters.add("monitor", "true");
            }
            ActionReport report = new PlainTextActionReporter();
            InternalSystemAdministrator administrator = locator().getService(InternalSystemAdministrator.class);
            locator().getService(CommandRunner.class)
                    .getCommandInvocation(command, report, administrator.getSubject())
                    .parameters(parameters)
                    .execute();
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            report.writeReport(text);
            return report.getActionExitCode() + "\n" + text.toString(StandardCharsets.UTF_8);
        }
        String root = adminServletBase.toExternalForm().endsWith("/")
                ? adminServletBase.toExternalForm() : adminServletBase.toExternalForm() + "/";
        String query = "admin?command=" + command + "&arg=" + URLEncoder.encode(argument, StandardCharsets.UTF_8)
                + (monitor ? "&monitor=true" : "");
        ADMIN_SERVLET_REQUESTS.incrementAndGet();
        HttpResponse<String> response = get(adminServletBase, query);
        if (response.statusCode() != 200) {
            throw new IllegalStateException(root + query + " answered " + response.statusCode());
        }
        return response.body();
    }

    private static void setOnMicro(String assignment) throws Exception {
        String text = commandText("set", assignment, false);
        if (!text.startsWith("SUCCESS")) {
            throw new IllegalStateException("set " + assignment + " failed: " + text);
        }
    }

    /** The output of {@code get --monitor=true name}, or null when nothing matches. */
    private static String microGet(String name) throws Exception {
        String text = commandText("get", name, true);
        return text.startsWith("SUCCESS") && !text.contains("No monitoring data to report") ? text : null;
    }

    /**
     * Reads the count of one attribute of the REST monitoring tree of the server, for example path
     * {@code server/web/request} and attribute {@code requestcount}. Returns null when the node or the attribute
     * does not exist, which is how a disabled or removed stats provider shows.
     */
    public static Long monitoringCount(String path, String attribute) throws Exception {
        if (isMicro()) {
            String name = path.replace('/', '.') + "." + attribute + "-count";
            String text = microGet(name);
            if (text == null) {
                return null;
            }
            Matcher found = Pattern.compile(Pattern.quote(name) + "\\s*=\\s*(-?\\d+)").matcher(text);
            return found.find() ? Long.valueOf(found.group(1)) : null;
        }
        HttpResponse<String> response = monitoringResponse(path);
        if (response.statusCode() != 200) {
            return null;
        }
        // The REST client library is not on the class path of every test run, so the one value is cut out of
        // the JSON text: "<attribute>":{...,"count":<n>,...}, a flat object without nested braces.
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(attribute) + "\"\\s*:\\s*\\{[^{}]*?\"count\"\\s*:\\s*(-?\\d+)")
                .matcher(response.body());
        return matcher.find() ? Long.valueOf(matcher.group(1)) : null;
    }

    /** True when the REST monitoring tree has a node at the path (for example {@code server/applications/x/server}). */
    public static boolean monitoringNodeExists(String path) throws Exception {
        if (isMicro()) {
            return microGet(path.replace('/', '.') + ".*") != null;
        }
        return monitoringResponse(path).statusCode() == 200;
    }

    /**
     * The admin settings of the test server: from the resource of the test archive when running in the
     * container, from the system property and the environment of the test JVM when running as client.
     */
    private static Properties adminSettings() throws IOException {
        Properties settings = new Properties();
        try (InputStream in = ProbeClientApiSupport.class.getClassLoader().getResourceAsStream(ADMIN_SETTINGS)) {
            if (in != null) {
                settings.load(in);
                return settings;
            }
        }
        settings.setProperty("port", String.valueOf(ADMIN_PORT));
        settings.setProperty("user", ADMIN_USER);
        settings.setProperty("password", ADMIN_PASSWORD);
        return settings;
    }

    private static String authorization(Properties settings) {
        String credentials = settings.getProperty("user") + ":" + settings.getProperty("password");
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Sets a module level through the REST management interface, for tests that run as client and have no
     * access to the command runner of the server.
     */
    public static void setModuleLevelOverRest(String module, String level) throws Exception {
        setOverRest(MONITORING + "module-monitoring-levels." + module + "=" + level);
    }

    public static void setMonitoringEnabledOverRest(boolean enabled) throws Exception {
        setOverRest(MONITORING + "monitoring-enabled=" + enabled);
    }

    /** Client side counterpart of {@link #resetLevels()}. */
    public static void resetLevelsOverRest() throws Exception {
        try {
            setMonitoringEnabledOverRest(true);
        } finally {
            for (String module : MODULES) {
                setModuleLevelOverRest(module, "OFF");
            }
        }
    }

    private static void setOverRest(String assignment) throws Exception {
        if (isMicro()) {
            setOnMicro(assignment);
            return;
        }
        Properties settings = adminSettings();
        URI uri = URI.create("http://localhost:" + settings.getProperty("port") + "/management/domain/set");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("X-Requested-By", "probe-client-api")
                .header("Authorization", authorization(settings))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(assignment))
                .build();
        HttpResponse<String> response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                .send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || !response.body().contains("\"exit_code\":\"SUCCESS\"")) {
            throw new IllegalStateException("set " + assignment + " failed: " + response.statusCode() + " " + response.body());
        }
    }

    private static HttpResponse<String> monitoringResponse(String path) throws Exception {
        Properties settings = adminSettings();
        String authorization = authorization(settings);
        URI uri = URI.create("http://localhost:" + settings.getProperty("port") + "/monitoring/domain/" + path);
        // One new client and so one new connection per read: the connection-queue test counts connections.
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .header("Authorization", authorization)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /**
     * Sends traffic until the first event is delivered, then waits for a quiet period so that queued
     * legacy deliveries land, and clears the record. Counts taken afterwards are exact.
     */
    public static void awaitFirstDelivery(Traffic traffic, BooleanSupplier delivered) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS;
        while (!delivered.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("no probe delivery within " + AWAIT_TIMEOUT_MILLIS + " ms");
            }
            traffic.send();
            Thread.sleep(250);
        }
        quiet();
    }

    /** Waits for a quiet period in which queued legacy deliveries land, without changing the record. */
    public static void settle() throws InterruptedException {
        Thread.sleep(QUIET_MILLIS);
    }

    /** Waits for queued deliveries to land and clears the record. */
    public static void quiet() throws InterruptedException {
        settle();
        Recorder.clear();
    }

    /** Polls a condition that a delivery or a count will satisfy, without sending traffic. */
    public static void awaitCondition(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met within " + AWAIT_TIMEOUT_MILLIS + " ms");
            }
            Thread.sleep(50);
        }
    }

    public static void disableAll(Collection<ProbeClientMethodHandle> handles) {
        for (ProbeClientMethodHandle handle : handles) {
            handle.disable();
        }
    }

    public static HttpResponse<String> get(URL base, String path) throws Exception {
        String root = base.toExternalForm().endsWith("/") ? base.toExternalForm() : base.toExternalForm() + "/";
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(root + path))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** One request on a connection of its own, see {@link #getOnNewConnection}. */
    public static final class RawResponse {

        private final int localPort;
        private final int requestBytes;
        private final int responseBytes;
        private final int status;

        private RawResponse(int localPort, int requestBytes, int responseBytes, int status) {
            this.localPort = localPort;
            this.requestBytes = requestBytes;
            this.responseBytes = responseBytes;
            this.status = status;
        }

        /** The client port of the connection: the connection-queue events carry it in the address. */
        public int localPort() {
            return localPort;
        }

        /** The bytes sent; the data-received event of the request carries this size. */
        public int requestBytes() {
            return requestBytes;
        }

        /** The bytes received, headers included; the data-sent event of the response carries this size. */
        public int responseBytes() {
            return responseBytes;
        }

        public int status() {
            return status;
        }
    }

    /**
     * Sends one GET on a connection of its own ({@code Connection: close}) and reads the whole response. The
     * sizes and the client port identify the events of this request among the other traffic of the server
     * (the Arquillian protocol polls the same listener with requests of other sizes).
     */
    public static RawResponse getOnNewConnection(URL base, String path) throws IOException {
        String root = base.getPath().endsWith("/") ? base.getPath() : base.getPath() + "/";
        String host = base.getHost() + ":" + base.getPort();
        byte[] request = ("GET " + root + path + " HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            socket.setSoTimeout(20_000);
            OutputStream out = socket.getOutputStream();
            out.write(request);
            out.flush();
            byte[] response = socket.getInputStream().readAllBytes();
            String statusLine = new String(response, 0, Math.min(response.length, 32), StandardCharsets.US_ASCII);
            int status = Integer.parseInt(statusLine.split(" ")[1]);
            return new RawResponse(socket.getLocalPort(), request.length, response.length, status);
        }
    }

    /** Sends GET /ping and returns the status code. */
    public static int ping(URL base) throws Exception {
        return get(base, "ping").statusCode();
    }

    /** Calls of a listener for a probe made by requests to /ping (servlet path is argument 5). */
    public static List<Call> pingCalls(String listener, String probe) {
        List<Call> result = new ArrayList<>();
        for (Call call : Recorder.calls(listener, probe)) {
            if (call.argumentCount() > 5 && "/ping".equals(call.argument(5))) {
                result.add(call);
            }
        }
        return result;
    }

    /** Calls of a listener for the test pool only; the record also holds events of other pools. */
    public static List<Call> poolCalls(String listener, String probe) {
        return filter(Recorder.calls(listener, probe), call -> POOL_NAME.equals(call.argument(0)));
    }

    /** Calls made on the given thread, such as the thread of one servlet request. */
    public static List<Call> onThread(List<Call> calls, String thread) {
        return filter(calls, call -> thread.equals(call.thread()));
    }

    public static List<Call> filter(List<Call> calls, Predicate<Call> keep) {
        List<Call> result = new ArrayList<>();
        for (Call call : calls) {
            if (keep.test(call)) {
                result.add(call);
            }
        }
        return result;
    }
}
