/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */
package com.wikantik.pressroom.business.startup;

import com.wikantik.pressroom.testing.MigrationFiles;
import com.wikantik.pressroom.testing.PressroomPostgresContainer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The migration chain reaches a database two ways that parse the files
 * differently: psql / the test harness hand each file to PostgreSQL whole
 * ({@code migrate.sh}, {@code SchemaMigrationTest}), the install wizard splits
 * it with {@link SQLScriptRunner}. Each is proven to apply on its own; this
 * proves they build the SAME database: catalogue (columns, indexes,
 * constraints, functions) and the rows the migrations seed.
 */
class SchemaApplierParityTest {

    private static final String WHOLE = "parity_whole";
    private static final String SPLIT = "parity_split";

    @Test
    void wholeFileAndSplitterBuildTheSameDatabase() throws Exception {
        try {
            create(WHOLE);
            create(SPLIT);
            try (Connection whole = connect(WHOLE); Connection split = connect(SPLIT)) {
                for (Path migration : MigrationFiles.all()) {
                    String sql = Files.readString(migration, StandardCharsets.UTF_8)
                            .replace(":app_user", PressroomPostgresContainer.getUsername());
                    try (Statement st = whole.createStatement()) {
                        st.execute(sql);
                    }
                    new SQLScriptRunner(new ByteArrayInputStream(sql.getBytes(StandardCharsets.UTF_8)))
                            .runScript(split, true);
                }
                assertEquals(fingerprint(whole), fingerprint(split));
            }
        } finally {
            drop(WHOLE);
            drop(SPLIT);
        }
    }

    private static List<String> fingerprint(Connection con) throws SQLException {
        List<String> out = new ArrayList<>();
        collect(con, out, "column",
                "SELECT table_name||'.'||column_name||' '||data_type||' null='||is_nullable||' def='"
                        + "||coalesce(column_default,'')||' len='||coalesce(character_maximum_length::text,'')"
                        + " FROM information_schema.columns WHERE table_schema='public'");
        collect(con, out, "index", "SELECT indexdef FROM pg_indexes WHERE schemaname='public'");
        collect(con, out, "constraint",
                "SELECT conrelid::regclass||' '||conname||' '||pg_get_constraintdef(oid) FROM pg_constraint "
                        + "WHERE connamespace='public'::regnamespace");
        collect(con, out, "function",
                "SELECT pg_get_functiondef(p.oid) FROM pg_proc p WHERE pronamespace='public'::regnamespace");
        collect(con, out, "trigger",
                "SELECT pg_get_triggerdef(oid) FROM pg_trigger WHERE NOT tgisinternal");
        collect(con, out, "grant",
                "SELECT table_name||' '||grantee||' '||privilege_type FROM information_schema.role_table_grants "
                        + "WHERE table_schema='public'");
        collect(con, out, "sequence",
                "SELECT sequencename||' '||start_value||' '||increment_by FROM pg_sequences "
                        + "WHERE schemaname='public'");
        List<String> tables = new ArrayList<>();
        collect(con, tables, "", "SELECT tablename FROM pg_tables WHERE schemaname='public'");
        for (String t : tables) {
            String table = t.substring(1);
            collect(con, out, "row " + table,
                    "SELECT row_to_json(x)::text FROM \"" + table + "\" x");
        }
        return out;
    }

    private static void collect(Connection con, List<String> out, String label, String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(label + " " + rs.getString(1));
            }
        }
        rows.sort(null);
        out.addAll(rows);
    }

    private static Connection connect(String db) throws SQLException {
        String url = PressroomPostgresContainer.getJdbcUrl();
        int dbStart = url.lastIndexOf('/') + 1;
        int queryStart = url.indexOf('?', dbStart);
        String tail = queryStart < 0 ? "" : url.substring(queryStart);
        return DriverManager.getConnection(url.substring(0, dbStart) + db + tail,
                PressroomPostgresContainer.getUsername(), PressroomPostgresContainer.getPassword());
    }

    private static void create(String db) throws SQLException {
        drop(db);
        try (Connection admin = DriverManager.getConnection(PressroomPostgresContainer.getJdbcUrl(),
                PressroomPostgresContainer.getUsername(), PressroomPostgresContainer.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE " + db);
        }
    }

    private static void drop(String db) throws SQLException {
        try (Connection admin = DriverManager.getConnection(PressroomPostgresContainer.getJdbcUrl(),
                PressroomPostgresContainer.getUsername(), PressroomPostgresContainer.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + db);
        }
    }
}
