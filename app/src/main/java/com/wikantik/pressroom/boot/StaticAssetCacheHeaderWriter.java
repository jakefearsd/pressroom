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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The UI chain's cache headers: a static asset whose address changes when its
 * bytes do may be kept for a year by browsers and by Cloudflare, and every
 * other response keeps Spring Security's {@code no-store}.
 *
 * <p>That default is meant for pages, but it also covered the front-end
 * assets, so each page view fetched the fonts, stylesheets and scripts again,
 * all the way from this server.
 *
 * <p>Two kinds of address qualify: {@code /webjars/<name>/<version>/...}, and
 * a reader script or stylesheet asked for with {@code ?v=} the version this
 * server runs. Another {@code v} does not: around a deploy it would pin one
 * release's bytes under the other's address. {@code /pressroom-ui/app/} is
 * left out because it is served to signed-in authors only.
 *
 * <p>Spring Security calls this as the response is committed, so an error or a
 * redirect under an asset's address is never kept, nor is a page or a response
 * that sets a cookie. It calls it <em>before</em> passing on a {@code sendError} or
 * {@code sendRedirect}, though, while the status still reads 200: the chain
 * needs {@link StatusFirstFilter} too.
 */
final class StaticAssetCacheHeaderWriter implements HeaderWriter {

    private static final String KEEP = "public, max-age=31536000, immutable";

    private static final Pattern WEBJAR = Pattern.compile("/webjars/[^/]+/\\d[^/]*/.+");
    private static final Pattern READER_ASSET = Pattern.compile("/pressroom-ui/(?:scripts|styles)/.+");

    private final HeaderWriter noStore = new CacheControlHeadersWriter();
    private final String version;

    /**
     * @param version the {@code ?v=} the templates write, or empty when the
     *                bytes may change under it (development), which keeps the
     *                application's own assets on {@code no-store}
     */
    StaticAssetCacheHeaderWriter(String version) {
        this.version = version;
    }

    @Override
    public void writeHeaders(HttpServletRequest request, HttpServletResponse response) {
        if (isTheAsset(response) && isVersioned(request)) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, KEEP);
        } else {
            noStore.writeHeaders(request, response);
        }
    }

    /** Whether the response is the asset, or says it has not changed, and carries no policy or cookie of its own. */
    private static boolean isTheAsset(HttpServletResponse response) {
        int status = response.getStatus();
        return (status == HttpServletResponse.SC_OK
                        || status == HttpServletResponse.SC_PARTIAL_CONTENT
                        || status == HttpServletResponse.SC_NOT_MODIFIED)
                && !response.containsHeader(HttpHeaders.CACHE_CONTROL)
                && !response.containsHeader(HttpHeaders.SET_COOKIE)
                && !isPage(response);
    }

    /** No asset is HTML; the installer answers 200 with its page under any address but a script's or stylesheet's. */
    private static boolean isPage(HttpServletResponse response) {
        String type = response.getContentType();
        return type != null && type.startsWith("text/html");
    }

    /** The container's normalized path, not the raw URI: "/webjars/a/1/../../../blog" is a blog. */
    private static String path(HttpServletRequest request) {
        return request.getPathInfo() == null
                ? request.getServletPath() : request.getServletPath() + request.getPathInfo();
    }

    private boolean isVersioned(HttpServletRequest request) {
        String path = path(request);
        return WEBJAR.matcher(path).matches()
                || !version.isEmpty() && READER_ASSET.matcher(path).matches()
                        && version.equals(request.getParameter("v"));
    }

    /**
     * Sets the status of an asset's error or redirect before sending it, so
     * the header writer above reads the real one. Runs inside Spring
     * Security's {@code HeaderWriterFilter}, whose response this wraps.
     */
    static final class StatusFirstFilter extends OncePerRequestFilter {

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            String path = path(request);
            return !WEBJAR.matcher(path).matches() && !READER_ASSET.matcher(path).matches();
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain chain) throws ServletException, IOException {
            chain.doFilter(request, new StatusFirstResponse(response));
        }
    }

    private static final class StatusFirstResponse extends HttpServletResponseWrapper {

        StatusFirstResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void sendError(int status) throws IOException {
            setStatus(status);
            super.sendError(status);
        }

        @Override
        public void sendError(int status, String message) throws IOException {
            setStatus(status);
            super.sendError(status, message);
        }

        @Override
        public void sendRedirect(String location) throws IOException {
            setStatus(SC_FOUND);
            super.sendRedirect(location);
        }

        @Override
        public void sendRedirect(String location, int status, boolean clearBuffer) throws IOException {
            setStatus(status);
            super.sendRedirect(location, status, clearBuffer);
        }
    }
}
