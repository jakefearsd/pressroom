package com.wikantik.pressroom.business.startup;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import com.wikantik.pressroom.testing.PressroomPostgresContainer;
import com.wikantik.pressroom.testing.ScratchDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V065 (sites phase 6, page hierarchy) adds {@code pressroom_weblogpage.parent_id} and
 * {@code weblog_menu_item.show_children}: no existing row gains a parent or a dropdown,
 * applying it twice is a no-op, and deleting a parent row nulls its children's column
 * (the backstop behind {@code removePage}'s re-parenting).
 * {@code SchemaMigrationTest} and {@code SqlScriptRunnerMigrationTest} apply it twice
 * through the harness and the install wizard's splitter as they do every migration.
 */
class PageParentMigrationTest {

    @Test
    void existingRowsGainNoParentAndNoDropdownAndASecondApplyKeepsWhatWasSet() throws Exception {
        String db = "migrationtest_page_parent";
        try (Connection con = ScratchDatabase.migratedThrough(db, 63)) {
            seed(con);
            ScratchDatabase.apply(con, ScratchDatabase.migration(65));
            assertNull(string(con, "SELECT parent_id FROM pressroom_weblogpage WHERE id = 'p2'"));
            assertFalse(bool(con, "SELECT show_children FROM weblog_menu_item WHERE id = 'm1'"));
            assertEquals("s2|t2|PUBLISHED|3", string(con,
                    "SELECT slug || '|' || title || '|' || status || '|' || nav_order FROM pressroom_weblogpage "
                            + "WHERE id = 'p2'"), "no existing column changes");

            exec(con, "UPDATE pressroom_weblogpage SET parent_id = 'p1' WHERE id = 'p2'");
            exec(con, "UPDATE weblog_menu_item SET show_children = true WHERE id = 'm1'");
            ScratchDatabase.apply(con, ScratchDatabase.migration(65));
            assertEquals("p1", string(con, "SELECT parent_id FROM pressroom_weblogpage WHERE id = 'p2'"),
                    "applying it again changes nothing");
            assertTrue(bool(con, "SELECT show_children FROM weblog_menu_item WHERE id = 'm1'"));
            assertEquals("1", string(con, "SELECT count(*)::text FROM pg_indexes WHERE indexname = 'pwp_parent_idx'"));
            assertEquals("1", string(con, "SELECT count(*)::text FROM pg_constraint WHERE contype = 'f' "
                    + "AND conrelid = 'pressroom_weblogpage'::regclass "
                    + "AND confrelid = 'pressroom_weblogpage'::regclass"), "one self-reference, not two");

            exec(con, "DELETE FROM weblog_menu_item WHERE id = 'm1'");
            exec(con, "DELETE FROM pressroom_weblogpage WHERE id = 'p1'");
            assertNull(string(con, "SELECT parent_id FROM pressroom_weblogpage WHERE id = 'p2'"),
                    "deleting the parent row nulls the child's parent");
        } finally {
            drop(db);
        }
    }

    private static void seed(Connection con) throws Exception {
        exec(con, "INSERT INTO weblog (id, name, handle, emailaddress, datecreated) "
                + "VALUES ('w1', 'w1', 'w1', 'e@example.com', now())");
        exec(con, "INSERT INTO pressroom_weblogpage (id, weblogid, slug, title, created, updated) "
                + "VALUES ('p1', 'w1', 's1', 't1', now(), now())");
        exec(con, "INSERT INTO pressroom_weblogpage (id, weblogid, slug, title, status, nav_order, created, updated) "
                + "VALUES ('p2', 'w1', 's2', 't2', 'PUBLISHED', 3, now(), now())");
        exec(con, "INSERT INTO weblog_menu_item (id, weblog_id, position, kind, page_id) "
                + "VALUES ('m1', 'w1', 0, 'PAGE', 'p1')");
    }

    private static String string(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static boolean bool(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getBoolean(1);
        }
    }

    private static void exec(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }

    private static void drop(String db) throws Exception {
        try (Connection admin = DriverManager.getConnection(PressroomPostgresContainer.getJdbcUrl(),
                PressroomPostgresContainer.getUsername(), PressroomPostgresContainer.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + db);
        }
    }
}
