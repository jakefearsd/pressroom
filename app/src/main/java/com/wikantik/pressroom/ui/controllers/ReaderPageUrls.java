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
package com.wikantik.pressroom.ui.controllers;

import java.util.Objects;
import java.util.function.Supplier;

import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * The addresses readers see for a weblog and an entry, for the server-rendered
 * admin JSPs that link to them. Exposed to every JSP view as the {@code urls}
 * model attribute by {@link BaseController} (e.g.
 * {@code ${urls.weblogAbsolute(actionWeblog)}}, which works inside a
 * {@code c:forEach} where a per-page attribute would not).
 *
 * <p>The entities build no addresses themselves: that is the
 * {@link URLStrategy}'s job, and {@code ReaderPageUrlsTest} pins what each
 * method here asks it for.
 *
 * <p>The strategy is supplied lazily and resolved on first use: the helper is
 * built for every controller request, including the install wizard's before
 * the business tier exists, and the {@code @Lazy Weblogger} proxy behind the
 * supplier would try to build the whole graph if it were touched then.
 * (Velocity themes never see this class -- the template wrappers already hold
 * their own, preview-aware strategy.)
 */
public final class ReaderPageUrls {

    private final Supplier<URLStrategy> source;
    private URLStrategy strategy;

    public ReaderPageUrls(Supplier<URLStrategy> source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    /** The weblog's context-relative url. */
    public String weblog(Weblog weblog) {
        Objects.requireNonNull(weblog, "weblog");
        return strategy().getWeblogURL(weblog, null, false);
    }

    /** The weblog's absolute url. */
    public String weblogAbsolute(Weblog weblog) {
        Objects.requireNonNull(weblog, "weblog");
        return strategy().getWeblogURL(weblog, null, true);
    }

    /** The entry's absolute permalink. */
    public String entry(WeblogEntry entry) {
        Objects.requireNonNull(entry, "entry");
        return strategy().getWeblogEntryURL(entry.getWebsite(), null, entry.getAnchor(), true);
    }

    private URLStrategy strategy() {
        if (strategy == null) {
            strategy = Objects.requireNonNull(source.get(), "URLStrategy");
        }
        return strategy;
    }
}
