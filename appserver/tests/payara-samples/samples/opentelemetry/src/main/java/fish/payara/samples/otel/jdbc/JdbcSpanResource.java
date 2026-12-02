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

package fish.payara.samples.otel.jdbc;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

import jakarta.annotation.Resource;
import jakarta.enterprise.context.RequestScoped;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;

/** Runs a few statements on the server's default data source so the JDBC spans can be observed. */
@Path("/jdbc-spans")
@RequestScoped
public class JdbcSpanResource {
    public static final String SECRET = "SECRET-VALUE-123";

    @Resource(lookup = "jdbc/__default")
    private DataSource dataSource;

    @GET
    @Path("/prepared")
    public String prepared() throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            try (Statement ddl = c.createStatement()) {
                ddl.execute("create table if not exists otel_jdbc_sample (id int primary key, name varchar(100))");
            }
            try (PreparedStatement ps = c.prepareStatement("merge into otel_jdbc_sample key(id) values (?, ?)")) {
                ps.setInt(1, 1);
                ps.setString(2, SECRET);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("select name from otel_jdbc_sample where name = ?")) {
                ps.setString(1, SECRET);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? "found" : "missing";
                }
            }
        }
    }

    @GET
    @Path("/batch")
    public String batch() throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            try (Statement ddl = c.createStatement()) {
                ddl.execute("create table if not exists otel_jdbc_sample (id int primary key, name varchar(100))");
            }
            try (PreparedStatement ps = c.prepareStatement("merge into otel_jdbc_sample key(id) values (?, ?)")) {
                for (int i = 10; i < 13; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, "batch" + i);
                    ps.addBatch();
                }
                return Integer.toString(ps.executeBatch().length);
            }
        }
    }

    /** Fails at EXECUTION time (a duplicate key), not at prepare time, so a statement span exists to carry the error. */
    @GET
    @Path("/failing")
    public String failing() throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            try (Statement ddl = c.createStatement()) {
                ddl.execute("create table if not exists otel_jdbc_unique_text (id varchar(100) primary key)");
                ddl.execute("delete from otel_jdbc_unique_text");
            }
            // the duplicate key is the secret: the driver's message quotes it, and it must not reach telemetry
            try (PreparedStatement ps = c.prepareStatement("insert into otel_jdbc_unique_text values (?)")) {
                ps.setString(1, SECRET);
                ps.executeUpdate();
                ps.executeUpdate();
                return "unexpected";
            } catch (SQLException e) {
                return "failed:" + e.getSQLState();
            }
        }
    }
}
