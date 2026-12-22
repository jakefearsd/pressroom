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
 * V070 (two-realm sign-in, spec 2026-12-22, "Identities") gives an account a
 * row for each provider identity it holds, copied from the two columns of V030.
 */
class SsoIdentityMigrationTest {

    private static final String DB = "migrationtest_sso_identities";

    @Test
    void theMigrationCopiesEveryBoundAccountOnce() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 69)) {
            insertUser(con, "u1", "'https://accounts.google.com'", "'g-1'");
            insertUser(con, "u2", "NULL", "NULL");

            ScratchDatabase.apply(con, ScratchDatabase.migration(70));
            ScratchDatabase.apply(con, ScratchDatabase.migration(70));

            assertEquals(1, count(con, "pressroom_sso_identity"), "one row a bound account, none for a local one");
            assertEquals(1, count(con, "pressroom_sso_identity WHERE user_id = 'u1' AND created IS NOT NULL "
                    + "AND issuer = 'https://accounts.google.com' AND subject = 'g-1'"));
            SQLException taken = assertThrows(SQLException.class, () -> exec(con,
                    "INSERT INTO pressroom_sso_identity (issuer, subject, user_id) "
                    + "VALUES ('https://accounts.google.com', 'g-1', 'u2')"));
            assertEquals("23505", taken.getSQLState(), "an identity belongs to one account");
            assertEquals(1, count(con, "pg_indexes WHERE indexname = 'psi_user_idx'"));

            exec(con, "DELETE FROM pressroom_user WHERE id = 'u1'");
            assertEquals(0, count(con, "pressroom_sso_identity"), "the rows go with the account");
        } finally {
            ScratchDatabase.drop(DB);
        }
    }

    private static void insertUser(Connection con, String id, String issuer, String subject) throws SQLException {
        exec(con, "INSERT INTO pressroom_user (id, username, passphrase, screenname, fullname, emailaddress, "
                + "datecreated, isenabled, sso_issuer, sso_subject) VALUES ('" + id + "', '" + id + "', 'x', '"
                + id + "', '" + id + "', 'e@example.com', now(), true, " + issuer + ", " + subject + ")");
    }

    private static int count(Connection con, String from) throws SQLException {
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
