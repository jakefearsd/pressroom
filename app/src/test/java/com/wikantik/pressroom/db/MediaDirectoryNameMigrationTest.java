package com.wikantik.pressroom.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import com.wikantik.pressroom.testing.PressroomPostgresContainer;
import com.wikantik.pressroom.testing.ScratchDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V067 makes a media folder's name unique within its weblog. Two folders of
 * one name (two creates at once stored both) are kept, not merged: the one
 * holding the most files keeps the name and the other takes "name 2", and no
 * file moves. A name another weblog uses, or the same letters in another case,
 * is not a duplicate. The index then refuses a second row, and a second apply
 * changes nothing.
 */
class MediaDirectoryNameMigrationTest {

    private static final String DB = "migrationtest_media_directory_names";

    @Test
    void renamesDuplicateFoldersAndMakesTheNameUnique() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 66)) {
            seed(con);
            ScratchDatabase.apply(con, ScratchDatabase.migration(67));
            verify(con);
            ScratchDatabase.apply(con, ScratchDatabase.migration(67));
            verify(con);

            SQLException refused = assertThrows(SQLException.class, () -> exec(con,
                    "INSERT INTO pressroom_mediafiledir (id, name, websiteid) VALUES ('d9', 'Trips', 'w1')"));
            assertEquals("23505", refused.getSQLState(), "a unique violation");
        } finally {
            drop();
        }
    }

    private static void verify(Connection con) throws Exception {
        assertEquals("d1=w1:Trips 2,d2=w1:Trips,d3=w1:Trips 3,d4=w1:trips,d5=w2:Trips", string(con,
                "SELECT string_agg(id || '=' || websiteid || ':' || name, ',' ORDER BY id) FROM pressroom_mediafiledir"),
                "the fullest folder keeps the name, the others the next free number; other weblogs and cases untouched");
        assertEquals("m1=d1,m2=d2,m3=d2", string(con,
                "SELECT string_agg(id || '=' || directoryid, ',' ORDER BY id) FROM pressroom_mediafile"),
                "no file moves");
    }

    private static void seed(Connection con) throws Exception {
        exec(con, "SET session_replication_role = replica");
        exec(con, "INSERT INTO pressroom_mediafiledir (id, name, websiteid) VALUES "
                + "('d1', 'Trips', 'w1'), ('d2', 'Trips', 'w1'), ('d3', 'Trips', 'w1'), ('d4', 'trips', 'w1'), "
                + "('d5', 'Trips', 'w2')");
        // d2 holds the most files, so it keeps the name; d1 then d3 (fewer files) take the next numbers
        exec(con, "INSERT INTO pressroom_mediafile (id, name, content_type, directoryid, weblogid, date_uploaded) "
                + "VALUES ('m1', 'a', 'image/png', 'd1', 'w1', now()), ('m2', 'b', 'image/png', 'd2', 'w1', now()), "
                + "('m3', 'c', 'image/png', 'd2', 'w1', now())");
        exec(con, "SET session_replication_role = DEFAULT");
    }

    private static String string(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static void exec(Connection con, String sql) throws SQLException {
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
