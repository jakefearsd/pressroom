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

package com.wikantik.pressroom.ui.rendering.util;

import static org.mockito.Mockito.mock;
import com.wikantik.pressroom.business.Weblogger;
import org.junit.jupiter.api.Test;

import static com.wikantik.pressroom.ui.rendering.util.WeblogSearchRequest.SEARCH_SERVLET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link WeblogSearchRequest}.
 *
 * <p>Search is addressed entirely through the query string:
 * {@code /pressroom-ui/rendering/search/<handle>?q=...}. Anything after the handle
 * in the path is a sign the URL was built wrong, so the parser refuses it
 * outright rather than searching something unintended.
 */
class WeblogSearchRequestTest {

    private static WeblogSearchRequest parse(String pathInfo, String... params)
            throws InvalidRequestException {
        return new WeblogSearchRequest(mock(Weblogger.class), MockRequest.with(SEARCH_SERVLET, pathInfo, params));
    }

    @Test
    void requestAimedAtAnotherServletIsRejected() {
        assertThrows(InvalidRequestException.class,
                () -> new WeblogSearchRequest(mock(Weblogger.class), 
                        MockRequest.with("/pressroom-ui/rendering/page", "/myblog")),
                "A page URL must not parse as a search request");
    }

    @Test
    void requestWithNoServletPathIsRejected() {
        assertThrows(InvalidRequestException.class,
                () -> new WeblogSearchRequest(mock(Weblogger.class), MockRequest.with(null, "/myblog")),
                "A null servlet path cannot match the search servlet");
    }

    @Test
    void handleOnlyPathIsTheOnlyAcceptedForm() throws Exception {
        WeblogSearchRequest request = parse("/myblog", "q", "pressroom");

        assertEquals("myblog", request.getWeblogHandle());
        assertEquals("pressroom", request.getQuery());
    }

    @Test
    void localeSegmentIsAcceptedBecauseItIsConsumedBeforeThePathInfoCheck() throws Exception {
        // The locale is stripped by WeblogRequest, so it never counts as
        // leftover path info. Localised search links must keep working.
        WeblogSearchRequest request = parse("/myblog/en_US", "q", "pressroom");

        assertEquals("en_US", request.getLocale());
        assertEquals("pressroom", request.getQuery());
    }

    @Test
    void anyLeftoverPathInfoIsRejected() {
        assertThrows(InvalidRequestException.class, () -> parse("/myblog/entry/hello"),
                "Search takes no path arguments; a path here means the URL was "
                        + "built for a different servlet");
    }

    @Test
    void blankQueryIsTreatedAsNoQueryAtAll() throws Exception {
        // The search servlet renders an empty results page for a null query.
        // Letting "   " through would run a Lucene query for whitespace.
        assertNull(parse("/myblog", "q", "   ").getQuery(),
                "A whitespace-only q must not become a search term");
        assertNull(parse("/myblog", "q", "").getQuery(), "An empty q is not a search");
        assertNull(parse("/myblog").getQuery(), "An absent q is not a search");
    }

    @Test
    void queryIsNotDecodedAgainAfterTheContainerHasDecodedIt() throws Exception {
        // Unlike the category, the search term is stored verbatim. Recording it
        // so that adding a decode here becomes a visible decision -- it would
        // change what users searched for.
        assertEquals("100%", parse("/myblog", "q", "100%").getQuery(),
                "The search term is used as typed, with no second decode");
    }

    @Test
    void pageNumberIsReadAndBadValuesFallBackToTheFirstPage() throws Exception {
        assertEquals(4, parse("/myblog", "page", "4").getPageNum());
        assertEquals(0, parse("/myblog").getPageNum(), "absent means first page");
        assertEquals(0, parse("/myblog", "page", "abc").getPageNum(), "letters");
        assertEquals(0, parse("/myblog", "page", "").getPageNum(), "empty value");
        assertEquals(0, parse("/myblog", "page", "99999999999999999999").getPageNum(),
                "a value past Integer.MAX_VALUE must not overflow into a real page");
    }

    /**
     * Pages run 0..49 (500 hits considered, 10 a page). A negative page was
     * carried through to the pager, and page=214748365 overflowed the offset
     * into a negative index that escaped as a 500 (final review, C2); this
     * test pinned the carry-through until then and was changed deliberately.
     */
    @Test
    void pageNumberIsClampedToThePagesThereCanBe() throws Exception {
        assertEquals(0, parse("/myblog", "page", "-2").getPageNum(), "negative is the first page");
        assertEquals(49, parse("/myblog", "page", "49").getPageNum());
        assertEquals(49, parse("/myblog", "page", "50").getPageNum(), "past the last page is the last page");
        assertEquals(49, parse("/myblog", "page", "214748365").getPageNum(), "no overflow into a negative offset");
        assertEquals(49, parse("/myblog", "page", String.valueOf(Integer.MAX_VALUE)).getPageNum());
    }

    /**
     * The 255-character limit was only a maxlength on some forms (final
     * review, C1): the request trims the words and keeps at most 255 code
     * points, never splitting a surrogate pair.
     */
    @Test
    void queryIsTrimmedAndCutTo255CodePoints() throws Exception {
        assertEquals("hello", parse("/myblog", "q", "  hello \t").getQuery());
        assertEquals("a".repeat(255), parse("/myblog", "q", "  " + "a".repeat(300) + " ").getQuery());
        String emoji = "\uD83D\uDE00";
        String cut = parse("/myblog", "q", emoji.repeat(300)).getQuery();
        assertEquals(255, cut.codePointCount(0, cut.length()));
        assertEquals(emoji.repeat(255), cut);
        assertEquals("x".repeat(255), parse("/myblog", "q", "x".repeat(255)).getQuery(), "255 is kept whole");
    }

    @Test
    void categoryParameterKeepsALiteralPlusSign() throws Exception {
        // The container has already decoded ?cat=C%2B%2B to "C++"; decoding it again must
        // not turn the pluses into spaces and narrow the search to a category that is not there.
        assertEquals("C++", parse("/myblog", "cat", "C++").getWeblogCategoryName());
    }

    @Test
    void categoryFilterIsDecodedAndBlankValuesAreIgnored() throws Exception {
        assertEquals("Java Tips", parse("/myblog", "cat", "Java%20Tips").getWeblogCategoryName());
        assertNull(parse("/myblog", "cat", "  ").getWeblogCategoryName(),
                "A blank cat is no filter and must not restrict the search to a "
                        + "category that cannot exist");
        assertNull(parse("/myblog").getWeblogCategoryName());
    }

    @Test
    void scopeBlogIsBlogOnly() throws Exception {
        assertTrue(parse("/myblog", "scope", "blog").isBlogOnly());
        assertFalse(parse("/myblog").isBlogOnly());
    }

    @Test
    void categoryImpliesBlogOnly() throws Exception {
        assertTrue(parse("/myblog", "cat", "Java").isBlogOnly(),
                "a category belongs to one blog, so it narrows to it");
    }

    @Test
    void unknownScopeValueIsIgnored() throws Exception {
        assertFalse(parse("/myblog", "scope", "everything").isBlogOnly());
        assertFalse(parse("/myblog", "scope", "").isBlogOnly());
    }

    @Test
    void malformedPercentEscapeInTheCategoryIsRejectedAsAnInvalidRequest() {
        assertThrows(InvalidRequestException.class, () -> parse("/myblog", "cat", "100%"),
                "A bare '%' must produce InvalidRequestException rather than an "
                        + "unchecked IllegalArgumentException");
    }

    @Test
    void settersAllowTheServletToOverrideWhatWasParsed() throws Exception {
        // SearchServlet builds a request from the URL and then adjusts it, so
        // the setters are part of the contract, not dead accessors.
        WeblogSearchRequest request = parse("/myblog", "q", "pressroom");
        request.setQuery("something else");
        request.setPageNum(7);
        request.setWeblogCategoryName("Java");

        assertEquals("something else", request.getQuery());
        assertEquals(7, request.getPageNum());
        assertEquals("Java", request.getWeblogCategoryName());
    }

    /**
     * {@code ?cat=%2500x} reaches the parser as the text {@code %00x} (the container decodes once); the
     * second decode would put a NUL into a database query, which PostgreSQL refuses: a 500, not a 404.
     */
    @Test
    void aCategoryDecodingToAControlCharacterIsRejected() {
        assertThrows(InvalidRequestException.class, () -> parse("/myblog", "cat", "x%00y"));
    }
}
