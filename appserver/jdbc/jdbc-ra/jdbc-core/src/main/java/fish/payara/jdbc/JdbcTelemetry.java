/*
 *
 *  DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 *  Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 *  The contents of this file are subject to the terms of either the GNU
 *  General Public License Version 2 only ("GPL") or the Common Development
 *  and Distribution License("CDDL") (collectively, the "License").  You
 *  may not use this file except in compliance with the License.  You can
 *  obtain a copy of the License at
 *  https://github.com/payara/Payara/blob/main/LICENSE.txt
 *  See the License for the specific
 *  language governing permissions and limitations under the License.
 *
 *  When distributing the software, include this License Header Notice in each
 *  file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 *  GPL Classpath Exception:
 *  The Payara Foundation designates this particular file as subject to the "Classpath"
 *  exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 *  file that accompanied this code.
 *
 *  Modifications:
 *  If applicable, add the following below the License Header, with the fields
 *  enclosed by brackets [] replaced with your own identifying information:
 *  "Portions Copyright [year] [name of copyright owner]"
 *
 *  Contributor(s):
 *  If you wish your version of this file to be governed under only the CDDL or
 *  only the GPL Version 2, indicate your decision by adding "[Contributor]
 *  elects to include this software in this distribution under the [CDDL or GPL
 *  Version 2] license."  If you don't indicate a single choice of license, a
 *  recipient has the option to distribute your version of this file under
 *  either the CDDL, the GPL Version 2 or to extend the choice of license to
 *  its licensees are provided above.  However, if you add GPL Version 2 code
 *  and therefore, elected the GPL Version 2 license, then the option applies
 *  only if the new code is made subject to such option by the copyright
 *  holder.
 *
 */

package fish.payara.jdbc;

import com.sun.gjc.spi.ManagedConnectionFactoryImpl;
import com.sun.gjc.spi.ManagedConnectionImpl;
import com.sun.gjc.spi.base.ConnectionHolder;
import fish.payara.opentracing.OpenTelemetryService;
import fish.payara.telemetry.service.OpenTelemetryBootstrap;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.glassfish.internal.api.Globals;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.opentelemetry.semconv.DbAttributes.DB_NAMESPACE;
import static io.opentelemetry.semconv.DbAttributes.DB_OPERATION_BATCH_SIZE;
import static io.opentelemetry.semconv.DbAttributes.DB_QUERY_TEXT;
import static io.opentelemetry.semconv.DbAttributes.DB_RESPONSE_STATUS_CODE;
import static io.opentelemetry.semconv.DbAttributes.DB_SYSTEM_NAME;
import static io.opentelemetry.semconv.ErrorAttributes.ERROR_TYPE;
import static io.opentelemetry.semconv.ExceptionAttributes.EXCEPTION_TYPE;
import static io.opentelemetry.semconv.ServerAttributes.SERVER_ADDRESS;
import static io.opentelemetry.semconv.ServerAttributes.SERVER_PORT;

/**
 * One CLIENT span per JDBC statement execution. Bind parameters are never exported.
 * <p>
 * Wrappers check {@link #inTrace()} first and run the statement directly when it is false, so nothing is allocated
 * for telemetry outside a trace.
 */
public final class JdbcTelemetry {
    /**
     * Statement spans are created unless this is false. Read through MicroProfile Config: the application's
     * configuration in application mode, the server configuration in runtime mode.
     */
    public static final String ENABLED_PROPERTY = "payara.telemetry.jdbc.enabled";
    /** {@code db.query.text} is exported for prepared and callable statements unless this is false. */
    public static final String QUERY_TEXT_PROPERTY = "payara.telemetry.jdbc.query-text";

    /**
     * Incubating in semantic conventions 1.45.0 ({@code DbIncubatingAttributes.DB_CLIENT_CONNECTION_POOL_NAME}),
     * defined here so the incubating artifact is not a dependency.
     */
    static final AttributeKey<String> DB_CLIENT_CONNECTION_POOL_NAME =
            AttributeKey.stringKey("db.client.connection.pool.name");

    /**
     * {@code jdbc:<subprotocol>://host[:port]...}, the form most drivers use. Only applied to URLs without any
     * {@code @}, so credentials written into the URL are never parsed, and the host must be a plain host name or IP.
     */
    private static final Pattern URL_HOST = Pattern.compile(
            "^jdbc:[^/]*?//(\\[[0-9A-Fa-f:.%]+\\]|[A-Za-z0-9._-]+)(?::(\\d{1,5}))?(?=[/?;,]|$)");
    /**
     * Oracle thin without credentials: {@code jdbc:oracle:thin:@[//]host[:port]...}. URLs with a user or password
     * before the {@code @}, and TNS descriptors, are not parsed.
     */
    private static final Pattern ORACLE_HOST = Pattern.compile(
            "^jdbc:oracle:thin:@(?://)?(\\[[0-9A-Fa-f:.%]+\\]|[A-Za-z0-9._-]+)(?::(\\d{1,5}))?(?=[:/?]|$)");

    @FunctionalInterface
    public interface Call<T> {
        T call() throws SQLException;
    }

    /** Facts about the database a statement runs against. A value that is not known is null. */
    public record Target(String poolName, String serverAddress, Integer serverPort, String dbSystem,
            String dbNamespace) {

        Target withNamespace(String namespace) {
            return new Target(poolName, serverAddress, serverPort, dbSystem, namespace);
        }
    }

    /** The catalog of a physical connection as last seen; {@code value} is null when there is none. */
    public record Namespace(String value) {
    }

    /** A target and the failure, if any, of looking it up. */
    record Lookup(Target target, SQLException failure) {
    }

    /** The tracer of the current context and the configuration its switches are read from (may be null). */
    record Context(Tracer tracer, Config config) {

        boolean isOn(String property) {
            return config == null || config.getOptionalValue(property, Boolean.class).orElse(true);
        }
    }

    /** The server services, with the service locator they came from: a new locator means new services. */
    private record Services(Object habitat, OpenTelemetryService service, OpenTelemetryBootstrap bootstrap) {
    }

    private static volatile Services services;
    private static final ThreadLocal<Boolean> RESOLVING = new ThreadLocal<>();
    private static volatile Supplier<Context> contextSource = JdbcTelemetry::serverContext;

    private JdbcTelemetry() {
    }

    /** Test seam: replaces the server lookup. Pass null to restore it. */
    static void setContextForTests(Supplier<Context> source) {
        contextSource = source != null ? source : JdbcTelemetry::serverContext;
    }

    /** True when there is a trace a statement span would join. Wrappers call this before anything else. */
    public static boolean inTrace() {
        return Span.current().getSpanContext().isValid();
    }

    /**
     * Runs the statement execution inside a span when there is a trace to join and telemetry is on for the current
     * context, otherwise just runs it. {@code queryText} is exported as {@code db.query.text}; pass null for text
     * that is never exported (plain Statement text, or SQL handed to an execute method). {@code batchSize} is the
     * number of batched commands (0 if none).
     */
    public static <T> T execute(Connection connection, String queryText, long batchSize, Call<T> call)
            throws SQLException {
        // Reading the switches can itself run JDBC statements (a JDBC-backed ConfigSource): those must not be traced,
        // or they would read the switches again and recurse without end.
        if (!inTrace() || RESOLVING.get() != null) {
            return call.call();
        }
        Context context = null;
        boolean enabled = false;
        boolean withQueryText = false;
        RESOLVING.set(Boolean.TRUE);
        try {
            context = contextSource.get();
            enabled = context != null && context.isOn(ENABLED_PROPERTY);
            withQueryText = enabled && context.isOn(QUERY_TEXT_PROPERTY);
        } finally {
            RESOLVING.remove();
        }
        if (!enabled) {
            return call.call();
        }
        String exportedText = withQueryText ? queryText : null;
        // The span describes the statement: asking the connection about itself must never be what stops the
        // statement from running. A failed lookup is recorded on the span (as an exception event) instead.
        Lookup lookup = lookup(connection);
        return trace(context.tracer(), lookup.target(), exportedText, batchSize, () -> {
            if (lookup.failure() != null) {
                recordFailure(Span.current(), lookup.failure());
            }
            return call.call();
        });
    }

    public static <T> T trace(Tracer tracer, Target target, String queryText, long batchSize, Call<T> call)
            throws SQLException {
        String system = target.dbSystem() != null ? target.dbSystem() : "other_sql";
        String name = target.dbNamespace() != null ? target.dbNamespace() : system;
        SpanBuilder builder = tracer.spanBuilder(name)
                .setSpanKind(SpanKind.CLIENT)
                .setAttribute(DB_SYSTEM_NAME, system);
        if (target.dbNamespace() != null) {
            builder.setAttribute(DB_NAMESPACE, target.dbNamespace());
        }
        if (queryText != null) {
            builder.setAttribute(DB_QUERY_TEXT, queryText);
        }
        if (target.serverAddress() != null) {
            builder.setAttribute(SERVER_ADDRESS, target.serverAddress());
        }
        if (target.serverPort() != null) {
            builder.setAttribute(SERVER_PORT, target.serverPort().longValue());
        }
        if (target.poolName() != null) {
            builder.setAttribute(DB_CLIENT_CONNECTION_POOL_NAME, target.poolName());
        }
        if (batchSize >= 2) {
            builder.setAttribute(DB_OPERATION_BATCH_SIZE, batchSize);
        }
        Span span = builder.startSpan();
        try (Scope ignored = span.makeCurrent()) {
            return call.call();
        } catch (SQLException e) {
            String state = e.getSQLState();
            recordFailure(span, e);
            span.setAttribute(ERROR_TYPE, state != null ? state : e.getClass().getName());
            if (state != null) {
                span.setAttribute(DB_RESPONSE_STATUS_CODE, state);
            }
            span.setStatus(StatusCode.ERROR);
            throw e;
        } catch (RuntimeException | Error e) {
            recordFailure(span, e);
            span.setAttribute(ERROR_TYPE, e.getClass().getName());
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
        }
    }

    /** Maps a JDBC database product name to the semantic-convention value of db.system.name. */
    public static String dbSystem(String productName) {
        if (productName == null) {
            return "other_sql";
        }
        String p = productName.toLowerCase(Locale.ROOT);
        if (p.equals("h2")) {
            return "h2database";
        } else if (p.contains("postgresql")) {
            return "postgresql";
        } else if (p.contains("mariadb")) {
            return "mariadb";
        } else if (p.contains("mysql")) {
            return "mysql";
        } else if (p.contains("oracle")) {
            return "oracle.db";
        } else if (p.contains("microsoft sql server")) {
            return "microsoft.sql_server";
        } else if (p.startsWith("db2")) {
            return "ibm.db2";
        } else if (p.contains("hsql")) {
            return "hsqldb";
        } else if (p.contains("sqlite")) {
            return "sqlite";
        } else if (p.contains("informix")) {
            return "ibm.informix";
        } else if (p.contains("hana")) {
            return "sap.hana";
        }
        return "other_sql";
    }

    /**
     * The statement's target. What belongs to the pool (system, server, pool name) is looked up once and cached on
     * the managed connection factory; a failed lookup is not cached, so the next execution tries again. The catalog
     * belongs to the physical connection: it is cached there (also when the driver cannot report one) and forgotten
     * when the application calls {@code setCatalog}.
     */
    static Lookup lookup(Connection connection) {
        ManagedConnectionImpl managed = managedConnection(connection);
        ManagedConnectionFactoryImpl factory = managed == null ? null : managed.getManagedConnectionFactory();
        // Ask the physical connection, not the handle: a cached statement keeps the handle of the borrower that
        // prepared it, which is closed by now, and a dissociated handle has nothing to ask at all.
        Connection source = connection;
        if (connection instanceof ConnectionHolder) {
            if (managed == null) {
                return new Lookup(poolFacts(null, null, null), null);
            }
            source = managed.getTelemetryConnection();
        }
        Target pool = factory == null ? null : factory.getTelemetryTarget();
        if (pool == null) {
            if (source == null) {
                // no open physical connection (pooled/XA between transactions): not cached, asked again later
                pool = poolFacts(factory, null, null);
            } else {
                try {
                    DatabaseMetaData metaData = source.getMetaData();
                    pool = poolFacts(factory, dbSystem(metaData.getDatabaseProductName()), metaData.getURL());
                } catch (SQLException e) {
                    return new Lookup(poolFacts(factory, null, null), e);
                }
                if (factory != null) {
                    factory.setTelemetryTarget(pool);
                }
            }
        }
        Namespace namespace = managed == null ? null : managed.getTelemetryNamespace();
        SQLException failure = null;
        if (namespace == null && source != null) {
            try {
                namespace = new Namespace(blankToNull(source.getCatalog()));
            } catch (SQLFeatureNotSupportedException e) {
                // the driver has no catalogs: remember that, so it is asked only once
                namespace = new Namespace(null);
                failure = e;
            } catch (SQLException e) {
                // possibly transient: not remembered, so the next execution asks again
                failure = e;
            }
            if (namespace != null && managed != null) {
                managed.setTelemetryNamespace(namespace);
            }
        }
        return new Lookup(pool.withNamespace(namespace == null ? null : namespace.value()), failure);
    }

    /** The managed connection, or null when not pooled or not associated (lazy connection association). */
    private static ManagedConnectionImpl managedConnection(Connection connection) {
        return connection instanceof ConnectionHolder holder ? holder.getManagedConnection() : null;
    }

    /** Server address and port come from the pool's properties when set, otherwise from the JDBC URL. */
    private static Target poolFacts(ManagedConnectionFactoryImpl factory, String system, String url) {
        String pool = factory == null ? null : factory.getPoolName();
        String address = factory == null ? null : blankToNull(factory.getServerName());
        Integer port = factory == null ? null : port(factory.getPortNumber());
        if ((address == null || port == null) && url != null) {
            Matcher m = url.indexOf('@') < 0 ? URL_HOST.matcher(url) : ORACLE_HOST.matcher(url);
            // the only @ allowed is Oracle's own "thin:@"; any other means credentials may be in the URL
            if (m.lookingAt() && url.indexOf('@') == url.lastIndexOf('@')) {
                String host = stripBrackets(m.group(1));
                if (address == null) {
                    address = host;
                }
                // a port from the URL only describes the host from the URL
                if (port == null && address.equals(host)) {
                    port = port(m.group(2));
                }
            }
        }
        return new Target(pool, address, port, system, null);
    }

    /**
     * An exception event with the exception type only. Driver messages and stack traces can quote the data that
     * failed (a duplicate key, a value that did not convert), so they are never exported.
     */
    private static void recordFailure(Span span, Throwable failure) {
        span.addEvent("exception", Attributes.of(EXCEPTION_TYPE, failure.getClass().getName()));
    }

    private static Integer port(String text) {
        if (text == null || !text.matches("\\d{1,5}")) {
            return null;
        }
        int port = Integer.parseInt(text);
        return port >= 1 && port <= 65535 ? port : null;
    }

    private static String stripBrackets(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * The current context when OpenTelemetry is on for it. Switches follow the configuration the SDK was set up from:
     * the application's MicroProfile Config in application mode (it also holds the server-level sources, in ordinal
     * order), the server configuration in runtime mode, where application configuration is ignored.
     */
    static Context serverContext() {
        var habitat = Globals.getDefaultHabitat();
        if (habitat == null) {
            return null;
        }
        Services current = services;
        if (current == null || current.habitat() != habitat) {
            OpenTelemetryService service = habitat.getService(OpenTelemetryService.class);
            OpenTelemetryBootstrap bootstrap = habitat.getService(OpenTelemetryBootstrap.class);
            if (service == null || bootstrap == null) {
                return null;
            }
            services = current = new Services(habitat, service, bootstrap);
        }
        return context(current.service(), current.bootstrap());
    }

    static Context context(OpenTelemetryService service, OpenTelemetryBootstrap bootstrap) {
        if (!service.isEnabled()) {
            return null;
        }
        Config config = bootstrap.isRuntimeTelemetryDisabled() ? ConfigProvider.getConfig() : bootstrap.serverConfig();
        return new Context(service.getCurrentTracer(), config);
    }
}
