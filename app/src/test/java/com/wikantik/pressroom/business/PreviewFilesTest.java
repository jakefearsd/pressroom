package com.wikantik.pressroom.business;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewFilesTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        user = TestUtils.setupUser("previewfilesuser");
        weblog = TestUtils.setupWeblog("previewfilesblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void fileIdIsTheMediaIdWithPvSuffix() {
        assertEquals("abc123_pv", PreviewFiles.fileId("abc123"));
    }

    @Test
    void existsIsFalseForNoFile() throws Exception {
        FileContentManager cmgr = TestUtils.weblogger().getFileContentManager();
        assertFalse(PreviewFiles.exists(cmgr, TestUtils.getManagedWebsite(weblog), "no-such-file"));
    }

    @Test
    void aWrittenPreviewExistsAndHoldsTheBytes() throws Exception {
        FileContentManager cmgr = TestUtils.weblogger().getFileContentManager();
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        byte[] jpeg = {1, 2, 3, 4};
        PreviewFiles.write(cmgr, managed, "doc1", jpeg);

        assertTrue(PreviewFiles.exists(cmgr, managed, "doc1"));
        try (var in = cmgr.getFileContent(managed, "doc1_pv").getInputStream()) {
            assertEquals(4, in.readAllBytes().length);
        }
        assertFalse(PreviewFiles.exists(cmgr, managed, "doc2"));
        cmgr.deleteFile(managed, "doc1_pv");
    }
}
