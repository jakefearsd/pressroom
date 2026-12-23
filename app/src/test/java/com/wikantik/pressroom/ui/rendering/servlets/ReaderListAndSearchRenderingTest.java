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

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a list or a search page says about itself, in every bundled theme: its
 * page number in the tab, no failed match for an empty search, no nav item
 * marked current on results, and a name for each of two search forms.
 */
class ReaderListAndSearchRenderingTest {

    private static final String HANDLE = "readerlistblog";

    private User user;
    private Weblog weblog;
    private String category;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        user = TestUtils.setupUser("readerlistuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        for (int i = 0; i < 2; i++) {
            TestUtils.setupWeblogEntry("reader-list-" + i, TestUtils.getManagedWebsite(weblog), user);
        }
        category = TestUtils.getManagedWebsite(weblog).getWeblogCategories().iterator().next().getName();
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private void useTheme(String theme) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme(theme);
        managed.setEntryDisplayCount(1);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private String list(String path, String page) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/rendering/page", "/" + HANDLE + path);
        if (page != null) {
            request.setParameter("page", page);
        }
        return body(RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request));
    }

    private String search(String query, String cat) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/rendering/search", "/" + HANDLE);
        if (query != null) {
            request.setParameter("q", query);
        }
        if (cat != null) {
            request.setParameter("cat", cat);
        }
        return body(RenderingTestSupport.execute(RenderingTestSupport.searchServlet(), request));
    }

    private static String body(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    private static String title(String body) {
        return body.substring(body.indexOf("<title>") + 7, body.indexOf("</title>"));
    }

    /** R20 */
    @ParameterizedTest
    @ValueSource(strings = {"journal", "portfolio", "travel", "site"})
    void laterPagesOfAListCarryTheirNumberInTheTitle(String theme) throws Exception {
        useTheme(theme);
        String name = weblog.getName();
        assertEquals(name, title(list("", null)));
        assertEquals("Page 2 — " + name, title(list("", "1")));
        assertEquals(category + " — " + name, title(list("/category/" + category, "0")));
        assertEquals(category + " — Page 2 — " + name, title(list("/category/" + category, "1")));
    }

    /** R16, R17, R23 */
    @ParameterizedTest
    @ValueSource(strings = {"journal", "portfolio", "travel", "site", "frontpage"})
    void aSearchPageSaysOnlyWhatIsTrue(String theme) throws Exception {
        useTheme(theme);
        Pattern failed = Pattern.compile("<p class=\"[a-z]+-search-empty\">");
        for (String query : new String[] {null, "", "  "}) {
            assertFalse(failed.matcher(search(query, null)).find(), theme + ": nothing was searched for");
        }
        String results = search("zzznope", null);
        assertTrue(failed.matcher(results).find(), theme + ": a real miss still says so");

        for (String page : List.of(results, search("zzznope", category))) {
            String nav = page.substring(page.indexOf("<body"), page.indexOf("<main"));
            if ("frontpage".equals(theme)) {
                nav = page.substring(page.indexOf("<nav class=\"fd-tabs\""), page.indexOf("id=\"searchAgain\""));
            }
            assertFalse(nav.contains("aria-current="), theme + ": results are no page of the nav:\n" + nav);
            assertFalse(nav.contains("class=\"selected\""), theme + ":\n" + nav);
        }
        String again = results.substring(results.indexOf("id=\"searchAgain\""));
        assertTrue(again.substring(0, again.indexOf("</form>"))
                .contains("<form role=\"search\" aria-label=\"Search again\""), again);
    }

    /** R14: the words sit at the slot, and only a page without JavaScript shows them. */
    @Test
    void aFormThatNeedsJavaScriptSaysSoWithoutIt() throws Exception {
        useTheme("journal");
        String page = list("", null);
        int start = page.indexOf("<noscript>");
        assertTrue(start > 0 && start < page.indexOf("</head>"), "in the head, so a style element only:\n" + page);
        String block = page.substring(start, page.indexOf("</noscript>", start));
        assertTrue(block.contains(".contact-form-slot::before"), block);
        assertTrue(block.contains("content: \"This form needs JavaScript."), block);

        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setLocale("ja");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
        assertTrue(list("", null).contains("content: \"このフォームには JavaScript が必要です。"),
                "readable in the blog's language, not as character numbers");
    }
}
