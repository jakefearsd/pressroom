package com.wikantik.pressroom.util.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The disabled-cache stand-in stores nothing and never fails. */
public class NoOpCacheTest {

    @Test
    public void storesNothingAndToleratesEveryOperation() {
        Cache cache = NoOpCache.INSTANCE;

        cache.put("k", "v");
        assertNull(cache.get("k"), "a put is dropped");
        cache.remove("k");
        cache.clear();

        assertNull(cache.get("k"));
        assertEquals("disabled", cache.getId());
        assertTrue(cache.getStats().isEmpty());
    }
}
