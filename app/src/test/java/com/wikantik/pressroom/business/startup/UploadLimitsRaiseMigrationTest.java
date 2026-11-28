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

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import com.wikantik.pressroom.testing.ScratchDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V061 gives an existing install the new upload limits (Sites phase 4, "Upload limits"). Every
 * install wrote the shipped defaults into {@code pressroom_properties} at its first start, as the
 * strings {@code 2.00} and {@code 20.00}, so a new default in {@code runtimeConfigDefs.xml} alone
 * reaches only a fresh database. The migration raises exactly those stored defaults to
 * {@code 25.00} and {@code 1024.00}; any other stored value is one the site set, and is kept. A
 * second run changes nothing.
 */
class UploadLimitsRaiseMigrationTest {

    private static final String DB = "migrationtest_upload_limits";
    private static final String FILE = "uploads.file.maxsize";
    private static final String DIR = "uploads.dir.maxsize";

    /** The two stored values after V061 ran (twice) over the given ones. */
    private String[] migrate(String file, String dir) throws Exception {
        // everything before V061 (V060 belongs to another phase and may be absent)
        try (Connection con = ScratchDatabase.migratedThrough(DB, 60)) {
            exec(con, "INSERT INTO pressroom_properties (name, value) VALUES ('" + FILE + "', '" + file + "'), ('"
                    + DIR + "', '" + dir + "'), ('uploads.types.forbid', '2.00')");
            ScratchDatabase.apply(con, ScratchDatabase.migration(61));
            String[] once = {value(con, FILE), value(con, DIR)};
            ScratchDatabase.apply(con, ScratchDatabase.migration(61));
            assertEquals(once[0], value(con, FILE), "a second run changes nothing");
            assertEquals(once[1], value(con, DIR), "a second run changes nothing");
            assertEquals("2.00", value(con, "uploads.types.forbid"), "only the two limits are touched");
            return once;
        } finally {
            ScratchDatabase.drop(DB);
        }
    }

    @Test
    void theOldStoredDefaultsAreRaised() throws Exception {
        String[] after = migrate("2.00", "20.00");

        assertEquals("25.00", after[0]);
        assertEquals("1024.00", after[1]);
    }

    @Test
    void aValueTheSiteSetIsKept() throws Exception {
        String[] after = migrate("5.00", "200.00");
        assertEquals("5.00", after[0]);
        assertEquals("200.00", after[1]);

        // each limit is judged on its own: one kept, the other raised
        after = migrate("2.00", "50.00");
        assertEquals("25.00", after[0]);
        assertEquals("50.00", after[1]);
        after = migrate("10.00", "20.00");
        assertEquals("10.00", after[0]);
        assertEquals("1024.00", after[1]);
    }

    @Test
    void anInstallWithoutTheRowsIsLeftWithout() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 60)) {
            ScratchDatabase.apply(con, ScratchDatabase.migration(61));
            try (Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery("SELECT count(*) FROM pressroom_properties")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "the first start seeds the new defaults itself");
            }
        } finally {
            ScratchDatabase.drop(DB);
        }
    }

    private static String value(Connection con, String name) throws Exception {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT value FROM pressroom_properties WHERE name = '" + name + "'")) {
            assertTrue(rs.next(), name);
            return rs.getString(1);
        }
    }

    private static void exec(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }
}
