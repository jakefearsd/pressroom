package com.wikantik.pressroom.business.startup;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import com.wikantik.pressroom.testing.MigrationFiles;
import com.wikantik.pressroom.testing.PressroomPostgresContainer;
import com.wikantik.pressroom.testing.ScratchDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V063 adds the nullable favicon_id column: existing blogs have none, and applying it twice is a no-op. */
class FaviconMigrationTest {

    @Test
    void everyBlogStartsWithNoFaviconAndASecondApplyKeepsAnId() throws Exception {
        String db = "migrationtest_favicon";
        try (Connection con = ScratchDatabase.migratedThrough(db, 60)) {
            exec(con, "INSERT INTO weblog (id, name, handle, emailaddress, datecreated) "
                    + "VALUES ('w1', 'w1', 'w1', 'e@example.com', now())");
            apply(con);
            assertNull(favicon(con));
            exec(con, "UPDATE weblog SET favicon_id = 'm1' WHERE id = 'w1'");
            apply(con);
            assertEquals("m1", favicon(con), "applying it again changes nothing");
        } finally {
            drop(db);
        }
    }

    private static String favicon(Connection con) throws Exception {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT favicon_id FROM weblog WHERE id = 'w1'")) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static void apply(Connection con) throws Exception {
        for (Path migration : MigrationFiles.all()) {
            if (migration.getFileName().toString().startsWith("V063__")) {
                exec(con, Files.readString(migration, StandardCharsets.UTF_8));
                return;
            }
        }
        throw new AssertionError("no V063 migration");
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
