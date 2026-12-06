/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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

package com.wikantik.pressroom.ui.rendering.servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.util.ModDateHeaderUtil;
import com.wikantik.pressroom.ui.rendering.util.WeblogRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.util.cache.CachedContent;

/**
 * The cached-render sequence a page and a feed share (Template Method), with
 * the order of its steps fixed in {@link #serve}: select the cache by the
 * site-wide question, read {@code lastModified} and the {@link RenderCache.Basis}
 * before anything else, answer 304 (where {@link #conditionalGetApplies}
 * says it may), run {@link #beforeKey}, generate the key, run
 * {@link #afterKey}, read the cache (where {@link #cacheReadable} allows),
 * render on a miss, then store (where {@link #cacheWritable} allows).
 * The order is behaviour: the basis is taken before the render so a rendering
 * is cached against what it was built from, and a request that cannot be
 * answered from cache never touches it. What differs is left to the hooks and
 * to {@link #renderMiss}.
 *
 * @param <R> the parsed request this servlet works from, which is also what
 *            its render caches build keys from
 */
abstract class CachedRenderServlet<R extends WeblogRequest> extends WeblogRequestServlet<R> {

    private static final long serialVersionUID = 1L;

    private static final Logger log = LoggerFactory.getLogger(CachedRenderServlet.class);

    /** The cache for one side of the site-wide question, held by the subclass. */
    abstract RenderCache<R> renderCacheFor(boolean siteWide);

    /**
     * Renders a request the cache could not answer, flushing it to the
     * response. Returns the rendering to store, or null when the response was
     * completed another way (a 404, a redirect, an error) and nothing is to be
     * cached.
     *
     * @param siteWide whether the request's handle names the site-wide weblog
     */
    abstract CachedContent renderMiss(HttpServletRequest request, HttpServletResponse response,
            R parsed, Weblog weblog, boolean siteWide) throws ServletException, IOException;

    /**
     * Whether this request may be answered 304 and carry a Last-Modified
     * header. True unless a copy kept by the reader would be the wrong one for
     * this request.
     */
    boolean conditionalGetApplies(R parsed) {
        return true;
    }

    /** Runs after the conditional-GET step and before the key is generated; may change what the key sees. */
    void beforeKey(HttpServletResponse response, R parsed) {
        // nothing by default
    }

    /** Runs between key generation and the cache read; the cache is the one this request uses. */
    void afterKey(Weblog weblog, R parsed, RenderCache<R> renderCache) {
        // nothing by default
    }

    /** Whether this request may be answered from cache. */
    boolean cacheReadable(HttpServletRequest request, R parsed) {
        return true;
    }

    /** Whether a rendering of this request is stored. */
    boolean cacheWritable(HttpServletRequest request, R parsed) {
        return true;
    }

    /** Sets what a hit must say about the cached body beyond its length; the content type, for a page. */
    void writeHitHeaders(HttpServletResponse response, CachedContent cached) {
        // nothing by default
    }

    // False positive for CloseResource: the cache-miss rendering comes back
    // from renderMiss already flushed and closed, and is only handed to the
    // cache here, which owns it from then on.
    @SuppressWarnings("PMD.CloseResource")
    @Override
    final void serve(HttpServletRequest request, HttpServletResponse response,
            R parsed, Weblog weblog) throws ServletException, IOException {

        log.debug("Entering");

        boolean siteWide = WebloggerRuntimeConfig.isSiteWideWeblog(parsed.getWeblogHandle());

        // the site-wide question is asked once, here, and answered by holding
        // the cache it selects for the rest of the request
        RenderCache<R> renderCache = renderCacheFor(siteWide);

        long lastModified = renderCache.lastModified(weblog);
        // what this render is built from, read before it reads anything: a
        // rendering is cached against this, never against when it finished
        RenderCache.Basis basis = renderCache.basis(weblog);

        if (conditionalGetApplies(parsed)) {
            if (ModDateHeaderUtil.respondIfNotModified(request, response, lastModified)) {
                return;
            }
            ModDateHeaderUtil.setLastModifiedHeader(response, lastModified);
        }

        beforeKey(response, parsed);

        String cacheKey = renderCache.generateKey(parsed);

        afterKey(weblog, parsed, renderCache);

        if (servedFromCache(request, response, parsed, renderCache, cacheKey, basis)) {
            return;
        }

        CachedContent rendered = renderMiss(request, response, parsed, weblog, siteWide);
        if (rendered == null) {
            return;
        }

        if (cacheWritable(request, parsed)) {
            log.debug("PUT {}", cacheKey);
            renderCache.put(cacheKey, rendered, basis);
        } else {
            log.debug("SKIPPED {}", cacheKey);
        }

        log.debug("Exiting");
    }

    // False positive for CloseResource: the object read here is owned by the
    // render cache and may still be serving other concurrent requests. Closing
    // it would pull the content out from under them.
    @SuppressWarnings("PMD.CloseResource")
    private boolean servedFromCache(HttpServletRequest request, HttpServletResponse response,
            R parsed, RenderCache<R> renderCache, String cacheKey, RenderCache.Basis basis)
            throws IOException {

        if (!cacheReadable(request, parsed)) {
            return false;
        }

        CachedContent cachedContent = renderCache.get(cacheKey, basis);
        if (cachedContent == null) {
            log.debug("MISS {}", cacheKey);
            return false;
        }

        log.debug("HIT {}", cacheKey);
        response.setContentLength(cachedContent.length());
        writeHitHeaders(response, cachedContent);
        cachedContent.writeTo(response.getOutputStream());
        return true;
    }
}
