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

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A listing page numbered past the last one is an address nothing lives at.
 * It used to answer 200 with the theme's "nothing has been published here
 * yet" line (false for a blog with entries), a self-referencing canonical and a
 * "newer" link to another page just as empty, so a crawler could follow the
 * chain for ever. Page numbers a visitor can reach stay as they were: a
 * missing, zero, negative or unreadable number is the first page.
 */
class PastTheLastPageRenderingTest {

    private static final String HANDLE = "pastlastblog";

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("pastlastuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private void useTheme(String theme, int perPage, int entries) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme(theme);
        managed.setEntryDisplayCount(perPage);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        for (int i = 0; i < entries; i++) {
            TestUtils.setupWeblogEntry("past-last-" + i, TestUtils.getManagedWebsite(weblog), user);
        }
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private MockHttpServletResponse get(String pathInfo, String page) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page", pathInfo);
        if (page != null) {
            request.setParameter("page", page);
        }
        return RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"journal", "portfolio", "travel", "site"})
    void aPagePastTheLastIsNotFound(String theme) throws Exception {
        useTheme(theme, 1, 2);

        assertEquals(200, get("/" + HANDLE, null).getStatus(), theme + " first page");
        assertEquals(200, get("/" + HANDLE, "1").getStatus(), theme + " the second page is real");
        assertEquals(404, get("/" + HANDLE, "2").getStatus(), theme + " two entries, one a page: page 2 is past the end");
        assertEquals(404, get("/" + HANDLE, "99999").getStatus(), theme);
    }

    @Test
    void pageNumbersThatMeanTheFirstPageStillShowIt() throws Exception {
        useTheme("journal", 1, 2);

        for (String page : new String[] {"0", "-1", "abc", "", "1.5"}) {
            MockHttpServletResponse response = get("/" + HANDLE, page);
            assertEquals(200, response.getStatus(), "page=" + page);
            assertFalse(response.getContentAsString().contains("Nothing has been published"), "page=" + page);
        }
    }

    @Test
    void aCategoryListingIsBoundedTheSameWay() throws Exception {
        useTheme("journal", 1, 2);
        String category = TestUtils.getManagedWebsite(weblog).getWeblogCategories().iterator().next().getName();

        assertEquals(200, get("/" + HANDLE + "/category/" + category, "1").getStatus());
        assertEquals(404, get("/" + HANDLE + "/category/" + category, "2").getStatus());
    }

    @Test
    void aBlogWithNoEntriesHasOnlyItsFirstPage() throws Exception {
        useTheme("journal", 1, 0);

        assertEquals(200, get("/" + HANDLE, null).getStatus(), "the empty blog still answers");
        assertEquals(404, get("/" + HANDLE, "1").getStatus());
    }

    /**
     * The offset is page times page size, and in an int a big enough page
     * wraps: 1431655766 pages of three is 2^32 + 2, so the "page" began at the
     * third entry and a made-up address listed a real post.
     */
    @Test
    void aHugePageNumberDoesNotWrapAroundToARealOffset() throws Exception {
        useTheme("journal", 3, 3);

        assertEquals(404, get("/" + HANDLE, "1431655766").getStatus());
        assertEquals(404, get("/" + HANDLE, "2147483647").getStatus());
    }
}
