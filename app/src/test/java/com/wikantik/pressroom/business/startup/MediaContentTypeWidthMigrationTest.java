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
 * V062 widens {@code pressroom_mediafile.content_type} from 50 to 255 characters, so the Office
 * types (a .docx's is 71 characters, a .pptx's 73) are stored rather than refused. The column
 * stays required, and a second run changes nothing.
 */
class MediaContentTypeWidthMigrationTest {

    private static final String DB = "migrationtest_media_content_type";

    @Test
    void theColumnTakes255CharactersAndStaysRequired() throws Exception {
        try (Connection con = ScratchDatabase.migratedThrough(DB, 61)) {
            assertEquals(50, width(con));
            ScratchDatabase.apply(con, ScratchDatabase.migration(62));
            assertEquals(255, width(con));
            ScratchDatabase.apply(con, ScratchDatabase.migration(62));
            assertEquals(255, width(con), "a second run changes nothing");
            try (Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery("SELECT is_nullable FROM information_schema.columns "
                         + "WHERE table_name = 'pressroom_mediafile' AND column_name = 'content_type'")) {
                assertTrue(rs.next());
                assertEquals("NO", rs.getString(1), "still required");
            }
        } finally {
            ScratchDatabase.drop(DB);
        }
    }

    private static int width(Connection con) throws Exception {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT character_maximum_length FROM information_schema.columns "
                     + "WHERE table_name = 'pressroom_mediafile' AND column_name = 'content_type'")) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }
}
