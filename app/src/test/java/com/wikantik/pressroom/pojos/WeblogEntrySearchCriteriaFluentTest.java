package com.wikantik.pressroom.pojos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The fluent builder methods set exactly what the matching setters set, and return the same instance. */
class WeblogEntrySearchCriteriaFluentTest {

    @Test
    void everyFluentMethodSetsItsField() {
        Weblog weblog = new Weblog();
        User user = new User();
        Date from = new Date(1);
        Date until = new Date(2);
        WeblogEntrySearchCriteria c = WeblogEntrySearchCriteria.forWeblog(weblog);
        assertSame(c, c.byUser(user).from(from).until(until).category("cat").tagged(List.of("a"))
                .status(WeblogEntry.PubStatus.PUBLISHED).includingTrash(true).containing("t")
                .sortedBy(WeblogEntrySearchCriteria.SortBy.UPDATE_TIME).pinned(Boolean.TRUE)
                .locale("en").offset(3).max(4).oldestFirst());
        assertSame(weblog, c.getWeblog());
        assertSame(user, c.getUser());
        assertEquals(from, c.getStartDate());
        assertEquals(until, c.getEndDate());
        assertEquals("cat", c.getCatName());
        assertEquals(List.of("a"), c.getTags());
        assertEquals(WeblogEntry.PubStatus.PUBLISHED, c.getStatus());
        assertTrue(c.isIncludeTrashed());
        assertEquals("t", c.getText());
        assertEquals(WeblogEntrySearchCriteria.SortBy.UPDATE_TIME, c.getSortBy());
        assertEquals(WeblogEntrySearchCriteria.SortOrder.ASCENDING, c.getSortOrder());
        assertEquals(Boolean.TRUE, c.getPinned());
        assertEquals("en", c.getLocale());
        assertEquals(3, c.getOffset());
        assertEquals(4, c.getMaxResults());
        assertEquals(WeblogEntrySearchCriteria.SortOrder.DESCENDING, c.newestFirst().getSortOrder());
    }
}
