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
package com.wikantik.pressroom.it;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.Keys;
import org.openqa.selenium.chromium.HasCdp;
import org.openqa.selenium.interactions.Actions;
import tools.jackson.databind.JsonNode;

import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.webdriver;
import static com.codeborne.selenide.WebDriverConditions.urlContaining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 6, criterion 13: the one-level dropdown works from the keyboard alone at 1280px and at
 * 390px, in journal (its fallback nav, no menu rows) and in the site theme's minimal header (an owner's
 * menu whose page item shows its subpages, inside the CSS-only checkbox drawer, which the minimal header
 * uses at every width).
 *
 * <p>From the top of the page, Tab reaches the parent link and then the disclosure's summary; Enter opens
 * it; the next Tab focuses the first child link; Shift+Tab and Enter close it again, as does a second click
 * on the summary; Enter on the child link loads the child page. Opening and closing from the summary is the
 * {@code details} element's own; the one script (the showNavSubScript macro, criterion 13 as amended by the
 * fix wave; {@code NavDropdownCspTest}) adds the rest: a click outside closes an open dropdown, and Escape
 * closes it and puts focus back on its summary. Watched failing with the macro's two calls removed: the
 * outside click left the dropdown open.
 *
 * <p>Written after Task 3 built the dropdown; its watch-it-fail step was a deliberate mutation (task 7
 * report): with {@code .st-menu .nav-sub > ul} set to {@code display: none} in the site stylesheet the
 * walk failed on the site blog: the opened list's first child link was not visible, so it could take no focus.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class NavDropdownIT extends PressroomIT {

    private static final String PARENT_LINK = "li.has-sub > a";
    private static final String SUMMARY = "li.has-sub details.nav-sub > summary";
    private static final String FIRST_CHILD = "li.has-sub details.nav-sub > ul a";

    @Test
    void theDropdownWorksFromTheKeyboardInJournalAndTheSiteThemesDrawerAtBothWidths() throws Exception {
        String nonce = Long.toString(System.nanoTime(), 36);
        String journal = "navjournal" + nonce;
        String site = "navsite" + nonce;
        try (AdminToken token = AdminToken.mint("NavDropdownIT", "ADMIN", null)) {
            blog(token.raw(), journal, "journal", false, Map.of());
            blog(token.raw(), site, "site", true, Map.of("siteHeader", "MINIMAL"));
        }
        for (int width : new int[] {1280, 390}) {
            for (String handle : new String[] {journal, site}) {
                walk(handle, width);
            }
        }
    }

    /** The keyboard walk on one blog at one width, from its root to its child page. */
    private void walk(String handle, int width) {
        HasCdp cdp = (HasCdp) WebDriverRunner.getWebDriver();
        cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride",
                Map.of("width", width, "height", width < 600 ? 844 : 900, "deviceScaleFactor", 1, "mobile", width < 600));
        String where = handle + " at " + width + "px";
        try {
            openPath("/" + handle + "/");
            $(SUMMARY).should(exist);
            executeJavaScript("if (document.activeElement) { document.activeElement.blur(); } window.scrollTo(0, 0);");

            // The site theme's drawer: its label opens it (the checkbox is CSS-only, no script).
            if ($("#st-menu-toggle").exists() && $("label.st-menu-btn").isDisplayed()) {
                assertFalse($(PARENT_LINK).isDisplayed(), where + ": the closed drawer hides the menu");
                $("label.st-menu-btn").click();
                $(PARENT_LINK).shouldBe(visible);
            }

            tabUntil(PARENT_LINK, where);
            $(PARENT_LINK).shouldHave(text("Services"));
            tab();
            assertFocused(SUMMARY, where + ": Tab after the parent link reaches the summary");
            assertFalse(isOpen(), where + ": the dropdown is never rendered open");

            press(Keys.ENTER);
            assertTrue(isOpen(), where + ": Enter on the summary opens the dropdown");
            $(FIRST_CHILD).shouldBe(visible).shouldHave(text("Photography"));
            tab();
            assertFocused(FIRST_CHILD, where + ": the next Tab focuses the first child link");

            new Actions(WebDriverRunner.getWebDriver()).keyDown(Keys.SHIFT).sendKeys(Keys.TAB).keyUp(Keys.SHIFT).perform();
            assertFocused(SUMMARY, where + ": Shift+Tab goes back to the summary");
            press(Keys.ENTER);
            assertFalse(isOpen(), where + ": Enter on the summary again closes it");

            $(SUMMARY).click();
            assertTrue(isOpen(), where + ": a click opens it");
            $(SUMMARY).click();
            assertFalse(isOpen(), where + ": a second click closes it");

            $(SUMMARY).click();
            assertTrue(isOpen(), where + ": a click opens it again");
            clickOutside();
            assertFalse(isOpen(), where + ": a click outside closes it");

            $(SUMMARY).click();
            assertTrue(isOpen(), where + ": and a click opens it once more");
            tab();
            assertFocused(FIRST_CHILD, where + ": Tab from the opened summary reaches the first child");
            press(Keys.ESCAPE);
            assertFalse(isOpen(), where + ": Escape closes it");
            assertFocused(SUMMARY, where + ": Escape puts focus back on the summary");

            press(Keys.ENTER);
            assertTrue(isOpen(), where + ": Enter reopens it");
            tab();
            assertFocused(FIRST_CHILD, where + ": Tab reaches the child again");
            String before = WebDriverRunner.url();
            press(Keys.ENTER);
            webdriver().shouldHave(urlContaining("/" + handle + "/services/photography"));
            assertFalse(before.equals(WebDriverRunner.url()), where + ": Enter on the child link navigates");
            BrowserHealth.current().settle();
            $("nav.page-trail [aria-current='page']").shouldHave(text("Photography"));
            BrowserHealth.current().assertNoBrokenResources();
            BrowserHealth.current().assertNoFailedRequests();
        } finally {
            cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
        }
    }

    // ---------------------------------------------------------------- keyboard

    private static void tab() {
        press(Keys.TAB);
    }

    private static void press(CharSequence key) {
        new Actions(WebDriverRunner.getWebDriver()).sendKeys(key).perform();
    }

    /** Presses Tab until the focus is on the element the selector names; fails after 60 presses. */
    private static void tabUntil(String selector, String where) {
        for (int i = 0; i < 60; i++) {
            tab();
            if (focused(selector)) {
                return;
            }
        }
        throw new AssertionError(where + ": Tab never reached " + selector);
    }

    private static boolean focused(String selector) {
        Boolean matches = executeJavaScript(
                "return document.activeElement !== null && document.activeElement.matches(arguments[0]);", selector);
        return Boolean.TRUE.equals(matches);
    }

    private static void assertFocused(String selector, String message) {
        String active = executeJavaScript("var a = document.activeElement; return a ? a.outerHTML.substring(0, 160) : 'none';");
        assertTrue(focused(selector), message + " (focus is on " + active + ")");
    }

    /**
     * A real pointer click outside the dropdown, on a plain box the test lays over the page's bottom-left
     * corner (no theme has a spot that is reliably neither a link nor inside the nav at both widths), then
     * removes.
     */
    private static void clickOutside() {
        executeJavaScript("var box = document.createElement('div'); box.id = 'it-outside';"
                + " box.style.cssText = 'position:fixed;left:0;bottom:0;width:48px;height:48px;z-index:2147483647';"
                + " document.body.appendChild(box);");
        $("#it-outside").click();
        executeJavaScript("document.getElementById('it-outside').remove();");
    }

    private static boolean isOpen() {
        return Boolean.TRUE.equals(executeJavaScript("return document.querySelector('li.has-sub details.nav-sub').open;"));
    }

    // ---------------------------------------------------------------- fixture

    /**
     * A blog with Services (two published subpages, Photography first) and About; with {@code menu}, an
     * owner's menu whose Services item shows its subpages, otherwise the fallback nav.
     */
    static void blog(String token, String handle, String theme, boolean menu, Map<String, Object> settings)
            throws Exception {
        BlockScreensIT.send(token, "POST", "/api/v1/weblogs",
                Map.of("handle", handle, "name", "Nav " + handle, "theme", theme), 201);
        String services = page(token, handle, "Services", "services", null, 0);
        page(token, handle, "Photography", "photography", services, 1);
        page(token, handle, "Weddings", "weddings", services, 2);
        String about = page(token, handle, "About", "about", null, 3);
        if (!settings.isEmpty()) {
            BlockScreensIT.send(token, "PATCH", "/api/v1/weblogs/" + handle, settings, 200);
        }
        if (menu) {
            BlockScreensIT.send(token, "PUT", "/api/v1/weblogs/" + handle + "/menu", Map.of("items", List.of(
                    Map.of("kind", "PAGE", "page", services, "children", true),
                    Map.of("kind", "PAGE", "page", about))), 200);
        }
    }

    static String page(String token, String handle, String title, String slug, String parent, int order)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("slug", slug);
        body.put("text", "The " + title + " page.");
        body.put("status", "PUBLISHED");
        body.put("navOrder", order);
        if (parent != null) {
            body.put("parent", parent);
        }
        JsonNode created = BlockScreensIT.send(token, "POST", "/api/v1/weblogs/" + handle + "/pages", body, 201);
        String id = created.path("id").asString(null);
        assertNotNull(id, "a new page answers its id: " + created);
        assertEquals(parent == null ? slug : "services/" + slug, created.path("path").asString(null));
        return id;
    }
}
