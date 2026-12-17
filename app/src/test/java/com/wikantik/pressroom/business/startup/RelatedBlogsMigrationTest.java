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

import com.wikantik.pressroom.testing.ScratchDatabase;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V069 (related blogs, spec 2026-12-17) adds the blogs a blog lists as related,
 * the stored picks and the last run. Applying it twice is a no-op; a blog cannot
 * list itself; deleting a blog or a post takes every row that names it, on either
 * side, with it. {@code SchemaMigrationTest} and {@code SqlScriptRunnerMigrationTest}
 * apply it twice through the harness and the install wizard's splitter as they do
 * every migration.
 */
class RelatedBlogsMigrationTest {

    private static final String DB = "migrationtest_related_blogs";

    @Test
    void appliesTwiceRefusesSelfAndCascadesOnBothSides() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 68)) {
            ScratchDatabase.apply(con, ScratchDatabase.migration(69));
            seed(con);
            exec(con, "INSERT INTO pressroom_weblog_related (weblogid, relatedid) VALUES ('w1', 'w2'), "
                    + "('w2', 'w1'), ('w1', 'w3'), ('w3', 'w1')");
            exec(con, "INSERT INTO pressroom_entry_match (entryid, matchid, position, score, scorer) VALUES "
                    + "('e1', 'e2', 0, 0.3, 'tfidf-1'), ('e2', 'e1', 0, 0.3, 'tfidf-1'), "
                    + "('e1', 'e3', 1, 0.2, 'tfidf-1'), ('e3', 'e1', 0, 0.2, 'tfidf-1'), "
                    + "('e2', 'e3', 1, 0.15, 'tfidf-1')");
            exec(con, "INSERT INTO pressroom_entry_match_run (id, state, finished, scorer, posts, links, error) "
                    + "VALUES (1, 'OK', now(), 'tfidf-1', 3, 5, NULL)");

            ScratchDatabase.apply(con, ScratchDatabase.migration(69));
            assertEquals(4, count(con, "pressroom_weblog_related"), "applying it again changes nothing");
            assertEquals(5, count(con, "pressroom_entry_match"));
            assertEquals(1, count(con, "pressroom_entry_match_run"));

            SQLException self = assertThrows(SQLException.class, () -> exec(con,
                    "INSERT INTO pressroom_weblog_related (weblogid, relatedid) VALUES ('w2', 'w2')"));
            assertEquals("23514", self.getSQLState(), "a blog related to itself is a check violation");
            assertThrows(SQLException.class, () -> exec(con,
                    "INSERT INTO pressroom_entry_match_run (id, state) VALUES (2, 'OK')"), "one run row only");

            exec(con, "DELETE FROM weblog WHERE id = 'w3'");
            assertEquals(2, count(con, "pressroom_weblog_related"), "a deleted blog's rows go, on both sides");
            assertEquals(0, count(con, "pressroom_weblog_related WHERE 'w3' IN (weblogid, relatedid)"));

            exec(con, "DELETE FROM weblogentry WHERE id = 'e3'");
            assertEquals(2, count(con, "pressroom_entry_match"), "a deleted post's picks go, from it and to it");
            assertEquals(0, count(con, "pressroom_entry_match WHERE 'e3' IN (entryid, matchid)"));

            for (String index : new String[] {"pwr_related_idx", "pem_match_idx"}) {
                assertEquals(1, count(con, "pg_indexes WHERE indexname = '" + index + "'"),
                        "the cascade from the second column reads an index: " + index);
            }
        } finally {
            ScratchDatabase.drop(DB);
        }
    }

    private static void seed(Connection con) throws Exception {
        for (String w : new String[] {"w1", "w2", "w3"}) {
            exec(con, "INSERT INTO weblog (id, name, handle, emailaddress, datecreated) "
                    + "VALUES ('" + w + "', '" + w + "', '" + w + "', 'e@example.com', now())");
        }
        exec(con, "INSERT INTO weblogcategory (id, name, websiteid) VALUES ('c1', 'c1', 'w1'), ('c2', 'c2', 'w2')");
        String[][] entries = {{"e1", "w1", "c1"}, {"e2", "w2", "c2"}, {"e3", "w2", "c2"}};
        for (String[] e : entries) {
            exec(con, "INSERT INTO weblogentry (id, anchor, creator, title, text, updatetime, websiteid, categoryid, "
                    + "status) VALUES ('" + e[0] + "', '" + e[0] + "', 'u', 't', 'x', now(), '" + e[1] + "', '"
                    + e[2] + "', 'PUBLISHED')");
        }
    }

    private static int count(Connection con, String from) throws Exception {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT count(*) FROM " + from)) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    private static void exec(Connection con, String sql) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }
}
