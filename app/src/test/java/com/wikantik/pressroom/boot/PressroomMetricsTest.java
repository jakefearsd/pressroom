package com.wikantik.pressroom.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.function.ToDoubleFunction;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.ui.rendering.util.cache.SiteWideCache;
import com.wikantik.pressroom.ui.rendering.util.cache.WeblogFeedCache;
import com.wikantik.pressroom.ui.rendering.util.cache.WeblogPageCache;

/** That each render cache's counts reach the meter with its own label. */
class PressroomMetricsTest {

    /** Unique, so that no other test in this JVM has cached anything under it. */
    private static final String KEY = "PressroomMetricsTest";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private double lookups(String cache, String result) {
        FunctionCounter counter = registry.find("pressroom.render.cache.lookups")
                .tag("cache", cache).tag("result", result).functionCounter();
        assertNotNull(counter, "no counter for " + cache + " " + result);
        return counter.count();
    }

    private void assertOneMore(String cache, String result, Runnable lookup) {
        ToDoubleFunction<String> total = c -> lookups(c, "hit") + lookups(c, "miss");
        double before = lookups(cache, result);
        double allBefore = total.applyAsDouble("page") + total.applyAsDouble("feed") + total.applyAsDouble("site");

        lookup.run();

        assertEquals(before + 1, lookups(cache, result), cache + " " + result);
        assertEquals(allBefore + 1,
                total.applyAsDouble("page") + total.applyAsDouble("feed") + total.applyAsDouble("site"),
                "only " + cache + " " + result + " may move");
    }

    @Test
    void eachCacheIsCountedUnderItsOwnLabel() {
        new PressroomMetrics().bindTo(registry);
        SiteWideCache site = SiteWideCache.getInstance();

        assertOneMore("page", "miss", () -> WeblogPageCache.getInstance().get(KEY, 1));
        assertOneMore("feed", "miss", () -> WeblogFeedCache.getInstance().get(KEY, 1));
        assertOneMore("site", "miss", () -> site.get(KEY));
    }

    @Test
    void aHitIsCountedAsAHit() {
        new PressroomMetrics().bindTo(registry);
        WeblogPageCache page = WeblogPageCache.getInstance();
        page.put(KEY, "page", 1);
        try {
            assertOneMore("page", "hit", () -> page.get(KEY, 1));
        } finally {
            page.remove(KEY);
        }
    }
}
