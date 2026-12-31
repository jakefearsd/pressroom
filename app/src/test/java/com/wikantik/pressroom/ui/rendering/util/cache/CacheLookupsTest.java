package com.wikantik.pressroom.ui.rendering.util.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * What the render caches count as a hit: something was served. The store
 * underneath counts an entry it holds, so one found and then refused because
 * the weblog has changed since is a hit there and a miss here; the page is
 * rendered again either way.
 */
class CacheLookupsTest {

    private static final long RENDERED = 1_000L;

    private static void assertLookups(long hits, long misses, CacheLookups lookups) {
        assertEquals(hits, lookups.hits(), "hits");
        assertEquals(misses, lookups.misses(), "misses");
    }

    @Test
    void aServedEntryIsAHitAndAnAbsentOneAMiss() {
        WeblogPageCache cache = WeblogPageCache.newForTest(true);
        cache.put("key", "page", RENDERED);

        cache.get("key", RENDERED);
        cache.get("key", RENDERED);
        cache.get("absent", RENDERED);

        assertLookups(2, 1, cache.lookups());
    }

    @Test
    void anEntryOlderThanTheWeblogIsAMiss() {
        WeblogFeedCache cache = WeblogFeedCache.newForTest(true);
        cache.put("key", "feed", RENDERED);

        cache.get("key", RENDERED + 1);

        assertLookups(0, 1, cache.lookups());
    }

    @Test
    void theSiteWideCacheCountsAnEntryFromBeforeAnInvalidationAsAMiss() {
        SiteWideCache cache = SiteWideCache.newForTest(true);
        long before = cache.version();
        cache.put("key", "page", before);
        cache.get("key");
        cache.clear();
        cache.put("key", "page", before);

        cache.get("key");

        assertLookups(1, 1, cache.lookups());
    }

    /** A counter that went back to zero on every flush would lose what it had counted. */
    @Test
    void clearingTheCacheKeepsTheCounts() {
        WeblogPageCache cache = WeblogPageCache.newForTest(true);
        cache.put("key", "page", RENDERED);
        cache.get("key", RENDERED);

        cache.clear();

        assertLookups(1, 0, cache.lookups());
    }

    @Test
    void aDisabledCacheMissesEveryTime() {
        WeblogPageCache cache = WeblogPageCache.newForTest(false);
        cache.put("key", "page", RENDERED);

        cache.get("key", RENDERED);

        assertLookups(0, 1, cache.lookups());
    }
}
