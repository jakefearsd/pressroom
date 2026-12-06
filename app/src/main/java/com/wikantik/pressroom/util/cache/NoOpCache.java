package com.wikantik.pressroom.util.cache;

import java.util.Map;

/**
 * The {@link Cache} a disabled render cache holds instead of a null: it
 * stores nothing, finds nothing and never fails, so the owner needs no
 * "is caching on?" check around each store call. It is never registered with
 * {@link CacheManager}, so it does not appear on the cache statistics page.
 * Stateless, hence safe to share across threads.
 */
public final class NoOpCache implements Cache {

    /** The one instance; it has no state. */
    public static final NoOpCache INSTANCE = new NoOpCache();

    private NoOpCache() {
    }

    @Override
    public String getId() {
        return "disabled";
    }

    @Override
    public void put(String key, Object value) {
        // nothing is ever stored
    }

    @Override
    public Object get(String key) {
        return null;
    }

    @Override
    public void remove(String key) {
        // nothing is ever stored
    }

    @Override
    public void clear() {
        // nothing is ever stored
    }

    @Override
    public Map<String, Object> getStats() {
        return Map.of();
    }
}
