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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.header.HeaderWriterFilter;

/** Which responses may be kept for good, and that every other one keeps Spring Security's no-store. */
class StaticAssetCacheHeaderWriterTest {

    private static final String KEEP = "public, max-age=31536000, immutable";
    private static final String NO_STORE = "no-cache, no-store, max-age=0, must-revalidate";

    private final StaticAssetCacheHeaderWriter writer = new StaticAssetCacheHeaderWriter("1.2.3");

    private static MockHttpServletRequest get(String path, String v) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ctx" + path);
        request.setContextPath("/ctx");
        request.setServletPath(path);
        if (v != null) {
            request.setParameter("v", v);
            request.setQueryString("v=" + v);
        }
        return request;
    }

    private String cacheControl(MockHttpServletRequest request, MockHttpServletResponse response) {
        writer.writeHeaders(request, response);
        return response.getHeader("Cache-Control");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/webjars/photoswipe/5.4.3/dist/photoswipe.css",
            "/webjars/ibm__plex-sans/1.1.0/fonts/complete/woff2/IBMPlexSans-Regular.woff2"})
    void aWebjarCarriesItsVersionInItsPathAndIsKept(String path) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertEquals(KEEP, cacheControl(get(path, null), response));
        assertNull(response.getHeader("Pragma"));
        assertNull(response.getHeader("Expires"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/pressroom-ui/scripts/pressroom-map.css",
            "/pressroom-ui/scripts/pressroom-content.js",
            "/pressroom-ui/styles/pressroom-reader.css"})
    void anApplicationAssetIsKeptOnlyUnderTheRunningVersion(String path) {
        assertEquals(KEEP, cacheControl(get(path, "1.2.3"), new MockHttpServletResponse()));
        assertEquals(NO_STORE, cacheControl(get(path, null), new MockHttpServletResponse()));
        assertEquals(NO_STORE, cacheControl(get(path, "1.2.4"), new MockHttpServletResponse()),
                "a version this server is not running must not pin this server's bytes");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/webjars/photoswipe/dist/photoswipe.css",
            "/webjars/photoswipe/5.4.3",
            "/dothemath/entry/webjars/a/1/b.css",
            "/dothemath/",
            "/pressroom-ui/login.rol",
            // served to signed-in authors only, so never public
            "/pressroom-ui/app/admin.js"})
    void everythingElseKeepsNoStore(String path) {
        assertEquals(NO_STORE, cacheControl(get(path, "1.2.3"), new MockHttpServletResponse()));
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 403, 404, 500, 503})
    void aResponseThatIsNotTheAssetIsNeverKept(int status) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(status);
        assertEquals(NO_STORE, cacheControl(get("/webjars/photoswipe/5.4.3/nope.css", null), response));
    }

    @ParameterizedTest
    @ValueSource(ints = {206, 304})
    void aPartOfTheAssetAndANotModifiedAreKeptToo(int status) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(status);
        assertEquals(KEEP, cacheControl(get("/webjars/photoswipe/5.4.3/dist/photoswipe.css", null), response));
    }

    @Test
    void aResponseThatSetsACookieIsNeverShared() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.addHeader("Set-Cookie", "JSESSIONID=abc");
        assertEquals(NO_STORE, cacheControl(get("/webjars/photoswipe/5.4.3/dist/photoswipe.css", null), response));
    }

    /** Before the application is set up, the installer's page answers 200 under a font's address (BootstrapFilter). */
    @Test
    void aPageAnsweringInTheAssetsPlaceIsNotKept() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setContentType("text/html;charset=UTF-8");
        assertEquals(NO_STORE, cacheControl(
                get("/webjars/ibm__plex-sans/1.1.0/fonts/complete/woff2/IBMPlexSans-Text.woff2", null), response));
    }

    @Test
    void aCachePolicyAlreadySetIsLeftAlone() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setHeader("Cache-Control", "private, no-store");
        assertEquals("private, no-store",
                cacheControl(get("/webjars/photoswipe/5.4.3/dist/photoswipe.css", null), response));
    }

    @Test
    void withNoVersionToTrustApplicationAssetsKeepNoStore() {
        StaticAssetCacheHeaderWriter unversioned = new StaticAssetCacheHeaderWriter("");
        MockHttpServletResponse response = new MockHttpServletResponse();
        unversioned.writeHeaders(get("/pressroom-ui/scripts/pressroom-map.css", ""), response);
        assertEquals(NO_STORE, response.getHeader("Cache-Control"));
    }

    private interface Send {
        void to(HttpServletResponse response) throws IOException;
    }

    /** Through Spring's own HeaderWriterFilter, which writes the headers before it passes an error on. */
    private MockHttpServletResponse throughTheFilters(String path, Send send) throws Exception {
        MockHttpServletRequest request = get(path, null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        new HeaderWriterFilter(List.of(writer)).doFilter(request, response, (outerRequest, outer) ->
                new StaticAssetCacheHeaderWriter.StatusFirstFilter().doFilter(outerRequest, outer,
                        (innerRequest, inner) -> send.to((HttpServletResponse) inner)));
        return response;
    }

    @Test
    void anErrorOrRedirectSentUnderAnAssetsAddressIsNotKept() throws Exception {
        String asset = "/webjars/photoswipe/5.4.3/dist";
        Map<Integer, Send> sends = Map.of(
                404, response -> response.sendError(404),
                416, response -> response.sendError(416, "no such range"),
                302, response -> response.sendRedirect("dist/"),
                301, response -> response.sendRedirect("dist/", 301),
                307, response -> response.sendRedirect("dist/", 307, false));
        for (Map.Entry<Integer, Send> sent : sends.entrySet()) {
            MockHttpServletResponse response = throughTheFilters(asset, sent.getValue());
            assertEquals(sent.getKey(), response.getStatus());
            assertEquals(NO_STORE, response.getHeader("Cache-Control"), "status " + sent.getKey());
        }
        assertEquals(KEEP, throughTheFilters(asset + "/photoswipe.css", response -> response.getWriter().flush())
                .getHeader("Cache-Control"));
    }
}
