package com.wikantik.pressroom.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import com.wikantik.pressroom.testing.PressroomPostgresContainer;
import com.wikantik.pressroom.testing.ScratchDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V066 rewrites stored tag names to the rule "letters, digits, underscore and hyphen":
 * the six production offenders are cleaned, hyphenated and accented tags are left alone,
 * a tag emptied by the rewrite is dropped, two tags that collapse to one on the same
 * entry become one row, the tag cloud totals are recomputed, and a second apply changes nothing.
 */
class TagCharactersMigrationTest {

    private static final String DB = "migrationtest_tag_characters";

    @Test
    void cleansOffendingTagsMergesDuplicatesAndRecountsTheCloud() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 65)) {
            seed(con);
            ScratchDatabase.apply(con, ScratchDatabase.migration(66));
            verify(con);
            ScratchDatabase.apply(con, ScratchDatabase.migration(66));
            verify(con);
        } finally {
            drop();
        }
    }

    private static void verify(Connection con) throws Exception {
        assertEquals("e1:20,secure-20,sp|e2:família,konnopkes,schöneberg,st,visual-math|e3:st",
                string(con, "SELECT string_agg(e, '|' ORDER BY e) FROM (SELECT entryid || ':' || "
                        + "string_agg(name, ',' ORDER BY name) AS e FROM pressroom_weblogentrytag GROUP BY entryid) x"),
                "one row per name per entry, offenders cleaned, the emptied tag gone, the rest untouched");
        assertEquals("m1:ab,schöneberg", string(con, "SELECT string_agg(e, '|' ORDER BY e) FROM (SELECT mediafile_id || ':' "
                + "|| string_agg(name, ',' ORDER BY name) AS e FROM pressroom_mediafiletag GROUP BY mediafile_id) x"));
        // published entries only: e3 is a draft, so 'st' counts once (e2)
        assertEquals("*:20=1,família=1,konnopkes=1,schöneberg=1,secure-20=1,sp=1,st=1,visual-math=1"
                        + "|w1:20=1,família=1,konnopkes=1,schöneberg=1,secure-20=1,sp=1,st=1,visual-math=1",
                string(con, "SELECT string_agg(e, '|' ORDER BY e) FROM (SELECT coalesce(websiteid, '*') || ':' || "
                        + "string_agg(name || '=' || total, ',' ORDER BY name) AS e "
                        + "FROM pressroom_weblogentrytagagg GROUP BY websiteid) x"),
                "the tag cloud is recomputed from the cleaned names");
    }

    private static void seed(Connection con) throws Exception {
        exec(con, "SET session_replication_role = replica");
        for (String[] e : new String[][] {{"e1", "PUBLISHED"}, {"e2", "PUBLISHED"}, {"e3", "DRAFT"}}) {
            exec(con, "INSERT INTO weblogentry (id, anchor, creator, title, text, updatetime, websiteid, "
                    + "categoryid, status) VALUES ('" + e[0] + "', '" + e[0] + "', 'u', 't', 'x', now(), 'w1', 'c1', '"
                    + e[1] + "')");
        }
        int n = 0;
        for (String[] t : new String[][] {
                {"e1", "&"}, {"e1", "s&p"}, {"e1", "sp"}, {"e1", "2.0"}, {"e1", "secure-2.0"},
                {"e2", "st."}, {"e2", "konnopke's"}, {"e2", "visual-math"}, {"e2", "schöneberg"}, {"e2", "família"},
                {"e3", "st."}}) {
            exec(con, "INSERT INTO pressroom_weblogentrytag (id, entryid, websiteid, creator, name, time) "
                    + "VALUES ('t" + n++ + "', '" + t[0] + "', 'w1', 'u', '" + t[1].replace("'", "''") + "', now())");
        }
        exec(con, "INSERT INTO pressroom_mediafile (id, name, content_type, directoryid, weblogid, date_uploaded) "
                + "VALUES ('m1', 'f', 'image/png', 'd1', 'w1', now())");
        for (String t : new String[] {"a.b", "ab", "+", "schöneberg"}) {
            exec(con, "INSERT INTO pressroom_mediafiletag (id, mediafile_id, name) VALUES ('mt" + n++
                    + "', 'm1', '" + t + "')");
        }
        // stale cloud: old names, and a wrong total for a name that survives
        exec(con, "INSERT INTO pressroom_weblogentrytagagg (id, websiteid, name, total, lastused) VALUES "
                + "('a1', 'w1', 's&p', 1, now()), ('a2', NULL, 's&p', 1, now()), ('a3', 'w1', 'st.', 2, now()), "
                + "('a4', 'w1', 'sp', 9, now()), ('a5', 'w1', '&', 1, now())");
        exec(con, "SET session_replication_role = DEFAULT");
    }

    private static String string(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static void exec(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }

    private static void drop() throws Exception {
        try (Connection admin = DriverManager.getConnection(PressroomPostgresContainer.getJdbcUrl(),
                PressroomPostgresContainer.getUsername(), PressroomPostgresContainer.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + DB);
        }
    }
}
