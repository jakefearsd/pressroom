package com.wikantik.pressroom.business.jpa;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.TagStat;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * Tags used equally often are still in one total order (count, then name), so
 * a list cut off at a limit always keeps the same ones instead of whichever
 * the database happened to return first.
 */
class TagOrderTieTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        String suffix = Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser("tagtieuser" + suffix);
        weblog = TestUtils.setupWeblog("tagtieblog" + suffix, user);
        TestUtils.endSession(true);
        // inserted in reverse, so storage order is not alphabetical
        for (String tag : List.of("echo", "delta", "charlie", "bravo", "alpha")) {
            WeblogEntry entry = TestUtils.setupWeblogEntry("t-" + tag, TestUtils.getManagedWebsite(weblog),
                    TestUtils.getManagedUser(user));
            WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
            WeblogEntry managed = mgr.getWeblogEntry(entry.getId());
            managed.setTagsAsString(tag);
            mgr.saveWeblogEntry(managed);
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static List<String> names(List<TagStat> stats) {
        return stats.stream().map(TagStat::getName).toList();
    }

    @Test
    void theMostUsedTagsCutAtALimitAreTheAlphabeticallyFirstOfTheTied() throws Exception {
        WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
        assertEquals(List.of("alpha", "bravo"),
                names(mgr.getTags(TestUtils.getManagedWebsite(weblog), "count", null, 0, 2)));
        assertEquals(List.of("alpha", "bravo"),
                names(mgr.getPopularTags(TestUtils.getManagedWebsite(weblog), null, 0, 2)));
    }
}
