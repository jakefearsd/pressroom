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
 * V064 raises the per-blog quota default to 3 GB (Sites phase 5, "Upload size"), as V061 raised it to 1 GB.
 * An install still on the stored {@code 1024.00} (the previous shipped default) is raised to
 * {@code 3072.00}; any other stored value is one the site set, and is kept. A second run changes nothing.
 */
class UploadQuotaRaiseMigrationTest {

    private static final String DB = "migrationtest_upload_quota";
    private static final String DIR = "uploads.dir.maxsize";

    /** The stored quota after V064 ran (twice) over the given one; null means no row. */
    private String migrate(String dir) throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 62)) {
            if (dir != null) {
                exec(con, "INSERT INTO pressroom_properties (name, value) VALUES ('" + DIR + "', '" + dir
                        + "'), ('uploads.file.maxsize', '1024.00')");
            }
            ScratchDatabase.apply(con, ScratchDatabase.migration(64));
            String once = dir == null ? null : value(con, DIR);
            ScratchDatabase.apply(con, ScratchDatabase.migration(64));
            if (dir != null) {
                assertEquals(once, value(con, DIR), "a second run changes nothing");
                assertEquals("1024.00", value(con, "uploads.file.maxsize"), "only the quota is touched");
            }
            return once;
        } finally {
            ScratchDatabase.drop(DB);
        }
    }

    @Test
    void raisesOnlyAnInstallStillOn1024() throws Exception {
        assertEquals("3072.00", migrate("1024.00"));
    }

    @Test
    void keepsASiteSetValue() throws Exception {
        assertEquals("2048.00", migrate("2048.00"));
        assertEquals("20.00", migrate("20.00"));
        assertEquals("1024.50", migrate("1024.50"));
    }

    @Test
    void secondRunChangesNothing() throws Exception {
        // migrate() asserts it for every value; the raised one is the interesting case
        assertEquals("3072.00", migrate("1024.00"));
    }

    @Test
    void noRowIsNoOp() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 62)) {
            ScratchDatabase.apply(con, ScratchDatabase.migration(64));
            try (Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery("SELECT count(*) FROM pressroom_properties")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "the first start seeds the new default itself");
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
