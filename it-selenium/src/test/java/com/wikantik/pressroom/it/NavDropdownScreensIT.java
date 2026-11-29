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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.chromium.HasCdp;

import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeAsyncJavaScript;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 6, looked at: a child page with its crumbs and its parent's dropdown open, in each of the
 * five themes (the site theme in its three header styles, frontpage as the site space's tabs), at 1280px
 * and at 390px (inside the site theme's drawer where it has one). The string tests pin the markup and the
 * stylesheet rules; this pins what they cannot, the layout: nothing of the nav or the crumbs off the side,
 * the caret a 24px target beside its link (at the end of its row at phone width), every child link of the
 * open dropdown on screen, uncovered and on an opaque panel, the caret beside its link, and the crumbs
 * above the page title. It leaves a full-page screenshot of each in {@code target/nav-screens/} for a
 * person to look at.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class NavDropdownScreensIT extends PressroomIT {

    private static final Path SCREENS = Paths.get("target", "nav-screens");

    /**
     * The layout problems of the open dropdown and the crumbs, as a list (empty when all hold). arguments[0]:
     * true at phone width, where the list flows inline under its item and the caret ends the item's row.
     *
     * <p>Sideways overflow is judged on the nav that holds the dropdown and on the crumbs, not on the whole
     * page: at 390px the footer's reader sign-in button and a long letter-spaced blog name overflow already,
     * which this phase did not make and does not fix (task 7 report).
     */
    private static final String LAYOUT_PROBLEMS = String.join("\n",
            "const narrow = arguments[0]; const problems = []; const root = document.documentElement;",
            "const d = document.querySelector('details.nav-sub');",
            "if (!d || !d.open) { problems.push('the dropdown is not open'); return problems; }",
            "const nav = d.closest('nav');",
            "for (const el of [nav, ...nav.querySelectorAll('*'), ...document.querySelectorAll('nav.page-trail *')]) {",
            "  const b = el.getBoundingClientRect();",
            "  if (b.width > 0 && (b.right > root.clientWidth + 1 || b.left < -1)) {",
            "    problems.push('runs off the side: ' + el.outerHTML.substring(0, 70) + ' ' + b.left + '..' + b.right + ' of ' + root.clientWidth); break;",
            "  }",
            "}",
            "const ul = d.querySelector(':scope > ul'); const cs = getComputedStyle(ul);",
            "if (cs.position === 'absolute' && (cs.backgroundColor === 'rgba(0, 0, 0, 0)' || cs.backgroundColor === 'transparent'))",
            "  problems.push('the dropdown panel is transparent');",
            "for (const a of ul.querySelectorAll('a')) {",
            "  a.scrollIntoView({block: 'center'});",
            "  const r = a.getBoundingClientRect();",
            "  if (r.width < 1 || r.height < 1) { problems.push('no box for ' + a.textContent); continue; }",
            "  if (r.left < -1 || r.right > root.clientWidth + 1) problems.push(a.textContent + ' runs off screen: ' + r.left + '..' + r.right);",
            "  if (r.height < 20) problems.push(a.textContent + ' is a small target: ' + r.height + 'px');",
            "  const hit = document.elementFromPoint(r.left + Math.min(r.width / 2, 20), r.top + r.height / 2);",
            "  if (!hit || !(hit === a || a.contains(hit))) problems.push(a.textContent + ' is covered by ' + (hit ? hit.outerHTML.substring(0, 90) : 'nothing'));",
            "}",
            "const summary = d.querySelector('summary'); summary.scrollIntoView({block: 'center'});",
            "const s = summary.getBoundingClientRect();",
            "if (s.width < 24 || s.height < 24) problems.push('the caret is under the 24px target: ' + s.width + 'x' + s.height);",
            "if (narrow && Math.abs(s.right - nav.getBoundingClientRect().right) > 2)",
            "  problems.push('the caret does not end its row: caret to ' + s.right + ', nav to ' + nav.getBoundingClientRect().right);",
            "const link = d.parentElement.querySelector(':scope > a').getBoundingClientRect();",
            "if (s.bottom < link.top || s.top > link.bottom) problems.push('the caret is not beside its link: caret ' + s.top + '..' + s.bottom + ', link ' + link.top + '..' + link.bottom);",
            "if (s.left < link.right - 1) problems.push('the caret overlaps its link: caret from ' + s.left + ', link to ' + link.right);",
            "const trail = document.querySelector('nav.page-trail');",
            "if (!trail) { problems.push('no crumbs'); return problems; }",
            "const t = trail.getBoundingClientRect();",
            "if (t.width < 1 || t.height < 1) problems.push('the crumbs have no box');",
            "const h1 = Array.from(document.querySelectorAll('h1')).find(h => trail.compareDocumentPosition(h) & Node.DOCUMENT_POSITION_FOLLOWING);",
            "if (!h1) { problems.push('no page title after the crumbs'); return problems; }",
            "const h = h1.getBoundingClientRect();",
            "if (h.width > 1 && t.bottom > h.top + 1) problems.push('the crumbs overlap the title: ' + t.bottom + ' > ' + h.top);",
            "return problems;");

    @Test
    void theDropdownAndTheCrumbsLookRightInEveryThemeAtDesktopAndPhoneWidths() throws Exception {
        Files.createDirectories(SCREENS);
        String nonce = Long.toString(System.nanoTime(), 36);
        List<String[]> cases = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try (AdminToken token = AdminToken.mint("NavDropdownScreensIT", "ADMIN", null)) {
            for (String theme : new String[] {"journal", "portfolio", "travel"}) {
                String handle = "navshot" + theme + nonce;
                NavDropdownIT.blog(token.raw(), handle, theme, true, Map.of());
                cases.add(new String[] {theme, "/" + handle + "/services/photography"});
            }
            for (String header : new String[] {"INLINE", "CENTRED", "MINIMAL"}) {
                String handle = "navshotsite" + header.toLowerCase(java.util.Locale.ROOT) + nonce;
                NavDropdownIT.blog(token.raw(), handle, "site", true, Map.of("siteHeader", header));
                cases.add(new String[] {"site-" + header.toLowerCase(java.util.Locale.ROOT),
                        "/" + handle + "/services/photography"});
            }
            // The site space is offered to a signed-in session only, never to a token: its pages are made in
            // the editor, and looked at signed out.
            String section = "svc" + nonce;
            String child = "photo" + nonce;
            String sibling = "wed" + nonce;
            loginAsAdmin();
            try {
                PageHierarchyIT.createPageInTheEditor(PageHierarchyIT.SITE_SPACE, section, "Services " + nonce,
                        "Services.", null, null);
                PageHierarchyIT.createPageInTheEditor(PageHierarchyIT.SITE_SPACE, child, "Photography",
                        "Photography.", "Services " + nonce, section);
                PageHierarchyIT.createPageInTheEditor(PageHierarchyIT.SITE_SPACE, sibling, "Weddings",
                        "Weddings.", "Services " + nonce, section);
                logout();
                cases.add(new String[] {"frontpage", "/" + section + "/" + child});

                for (boolean narrow : new boolean[] {false, true}) {
                    for (String[] shot : cases) {
                        String where = shot[0] + (narrow ? " at 390px" : " at 1280px");
                        for (String problem : look(shot[0], shot[1], narrow)) {
                            failures.add(where + ": " + problem);
                        }
                    }
                }
            } finally {
                loginAsAdmin();
                PageHierarchyIT.removeSitePages(child, sibling, section);
                logout();
            }
        }
        assertTrue(failures.isEmpty(), "the dropdowns or crumbs do not look right:\n  " + String.join("\n  ", failures));
    }

    /** Opens a child page at one width, opens the drawer and the dropdown, saves a screenshot, returns the problems. */
    private List<String> look(String name, String path, boolean narrow) throws IOException {
        HasCdp cdp = (HasCdp) WebDriverRunner.getWebDriver();
        int width = narrow ? 390 : 1280;
        cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride",
                Map.of("width", width, "height", narrow ? 844 : 900, "deviceScaleFactor", 1, "mobile", narrow));
        try {
            openPath(path);
            $("details.nav-sub > summary").should(exist);
            executeAsyncJavaScript("var done = arguments[arguments.length - 1]; document.fonts.ready.then(function () { done(true); });");
            if ($("#st-menu-toggle").exists() && $("label.st-menu-btn").isDisplayed()) {
                $("label.st-menu-btn").click();
            }
            $("details.nav-sub > summary").shouldBe(visible).click();
            BrowserHealth.current().settle();
            List<String> problems = executeJavaScript(LAYOUT_PROBLEMS, narrow);
            executeJavaScript("window.scrollTo(0, 0);");
            Number height = executeJavaScript("return document.documentElement.scrollHeight;");
            Map<String, Object> shot = cdp.executeCdpCommand("Page.captureScreenshot", Map.of("format", "png",
                    "captureBeyondViewport", true,
                    "clip", Map.of("x", 0, "y", 0, "width", width, "height", Math.min(height.intValue(), 2400), "scale", 1)));
            Files.write(SCREENS.resolve(name + (narrow ? "-390.png" : "-1280.png")),
                    Base64.getDecoder().decode((String) shot.get("data")));
            BrowserHealth.current().assertNoBrokenResources();
            BrowserHealth.current().assertNoFailedRequests();
            return problems == null ? List.of() : problems;
        } finally {
            cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
        }
    }
}
