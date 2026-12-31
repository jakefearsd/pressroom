/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wikantik.pressroom.boot;

import com.wikantik.pressroom.ui.rendering.util.cache.CacheLookups;
import com.wikantik.pressroom.ui.rendering.util.cache.SiteWideCache;
import com.wikantik.pressroom.ui.rendering.util.cache.WeblogFeedCache;
import com.wikantik.pressroom.ui.rendering.util.cache.WeblogPageCache;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import org.springframework.stereotype.Component;

/**
 * Pressroom's own metrics, beside the JVM and request metrics Spring Boot
 * records. Every name starts with {@code pressroom_}, and a label takes its
 * values from a short fixed list: never a weblog, a page, a user or free text
 * (docs/dev/configuration.md, "Metrics").
 *
 * <p>A cache is looked up when it is scraped, not when it is bound: binding
 * happens at context refresh, too early to load the caches and their
 * configuration.
 */
@Component
final class PressroomMetrics implements MeterBinder {

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("pressroom.build.info", () -> 1)
                .description("Always 1; the label says which Pressroom version is running")
                .tag("version", McpServerConfig.pressroomVersion())
                .register(registry);

        bindLookups(registry, "page", () -> WeblogPageCache.getInstance().lookups());
        bindLookups(registry, "feed", () -> WeblogFeedCache.getInstance().lookups());
        bindLookups(registry, "site", () -> SiteWideCache.getInstance().lookups());
    }

    private void bindLookups(MeterRegistry registry, String cache, Supplier<CacheLookups> lookups) {
        bindLookups(registry, cache, "hit", lookups, CacheLookups::hits);
        bindLookups(registry, cache, "miss", lookups, CacheLookups::misses);
    }

    private void bindLookups(MeterRegistry registry, String cache, String result,
            Supplier<CacheLookups> lookups, ToLongFunction<CacheLookups> count) {
        // the registry holds its state object weakly; this bean lives as long as the application
        FunctionCounter.builder("pressroom.render.cache.lookups", this,
                        self -> count.applyAsLong(lookups.get()))
                .description("Render cache lookups; an entry found but out of date is a miss")
                .tag("cache", cache)
                .tag("result", result)
                .register(registry);
    }
}
