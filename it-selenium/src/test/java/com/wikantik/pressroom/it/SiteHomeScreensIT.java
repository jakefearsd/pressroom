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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.chromium.HasCdp;
import tools.jackson.databind.JsonNode;

import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeAsyncJavaScript;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The site theme's two approved home pages, built and looked at: one shaped like
 * {@code docs/design/site/site-jakefear-home.html} (Harbor, Editorial, the inline header; a hero
 * with its picture beside the text, four features on a soft band, a timeline, the latest posts, an
 * accent band) and one like {@code site-maiia-home.html} (Ember, Gallery, the minimal header,
 * square images; a hero behind its text, features as services, large cards, a strong and an accent
 * band), at a desktop width and a phone width.
 *
 * <p>Both cards go header, then hero. The string tests can pin the classes and the stylesheet
 * rules, not that the result looks like the cards; this test asserts the layout facts that make
 * it (the hero meets the header, the page title is off screen but in the page, a hero behind its
 * text runs edge to edge without scrolling the page sideways) and leaves a full-page screenshot of
 * each home and width in {@code target/site-screens/} for a person to compare with the cards.
 */
@ResourceLock(PressroomIT.GLOBAL_CONFIG)
class SiteHomeScreensIT extends PressroomIT {

    private static final Path SCREENS = Paths.get("target", "site-screens");

    static final String JAKE_HOME = String.join("\n\n",
            "[hero image=\"{IMG}\" side=\"right\" action=\"Download résumé\" href=\"about\"]\n"
                    + "## I build software teams that ship calmly.\n"
                    + "Twenty years across platform engineering, product delivery and small-business tooling. "
                    + "I help growing companies turn a tangle of systems into a few reliable ones.\n[/hero]",
            "[section tone=\"soft\"]\n## What I do\nFour things I am hired to do, most often in this order.\n\n"
                    + "[features columns=\"4\"]\n"
                    + "[feature icon=\"compass\" title=\"Technical strategy\"]A roadmap a small team can actually "
                    + "finish, with the trade-offs written down.[/feature]\n"
                    + "[feature icon=\"settings\" title=\"Platform architecture\"]Fewer moving parts: consolidate "
                    + "services, retire the fragile ones.[/feature]\n"
                    + "[feature icon=\"users\" title=\"Engineering leadership\"]Hiring, coaching and a delivery "
                    + "rhythm that survives the first bad quarter.[/feature]\n"
                    + "[feature icon=\"chart-bar\" title=\"Delivery and reliability\"]Release pipelines, "
                    + "observability and on-call that lets people sleep.[/feature]\n[/features]\n[/section]",
            "[section]\n## Career\n[timeline]\n"
                    + "[event when=\"2021 to now\" title=\"Principal consultant, Simple Agility\" "
                    + "place=\"Portland, Oregon\"]Software and operations for small businesses.[/event]\n"
                    + "[event when=\"2016 to 2021\" title=\"VP Engineering, Tidewater Logistics\" "
                    + "place=\"Seattle, Washington\"]Grew engineering from 9 to 46.[/event]\n"
                    + "[event when=\"2012 to 2016\" title=\"Director of Platform, Fieldnote\" "
                    + "place=\"Denver, Colorado\"]Built the platform group and its release process.[/event]\n"
                    + "[/timeline]\n[/section]",
            "[section tone=\"soft\"]\n[posts count=\"3\" title=\"Latest articles\"]\n[/section]",
            "[section tone=\"accent\"]\n## Have a system that needs calming?\n"
                    + "I take on two or three engagements a year. Tell me what is on fire.\n[/section]");

    static final String MAIIA_HOME = String.join("\n\n",
            "[hero image=\"{IMG}\" side=\"behind\" action=\"See the portfolio\" href=\"about\"]\n"
                    + "## Hi, I'm Maiia.\nI photograph weddings, families and quiet places, in natural light and "
                    + "without a script. Based in Savannah, travelling wherever the light is good.\n[/hero]",
            "[section]\n## Sessions\nFour ways to work together. Every session includes a private online gallery.\n\n"
                    + "[features columns=\"4\"]\n"
                    + "[feature icon=\"heart\" title=\"Weddings\"]Full-day or elopement coverage.[/feature]\n"
                    + "[feature icon=\"users\" title=\"Families\"]An hour outdoors at golden hour.[/feature]\n"
                    + "[feature icon=\"sun\" title=\"Travel and landscape\"]Commissioned journeys and editorial "
                    + "work.[/feature]\n"
                    + "[feature icon=\"image\" title=\"Fine-art prints\"]Archival prints on cotton paper.[/feature]\n"
                    + "[/features]\n[/section]",
            "[section tone=\"soft\"]\n## Recent work\n[cards style=\"large\"]\n"
                    + "[card image=\"{IMG}\" title=\"Hannah and Daniel, Tybee Island\" href=\"about\"]"
                    + "A September elopement on the north beach.[/card]\n"
                    + "[card image=\"{IMG}\" title=\"Morning in the Lowcountry\"]Live oaks and an hour of fog "
                    + "before sunrise.[/card]\n[/cards]\n[/section]",
            "[section tone=\"strong\"]\n## She made the whole day feel unhurried.\nHannah Okonkwo, September 2026\n"
                    + "[/section]",
            "[section tone=\"accent\"]\n## Booking for spring and autumn 2027\n"
                    + "Dates fill early. Send a note with your date and place.\n[/section]");

    /**
     * The layout facts, as a list of problems (empty when all hold). arguments[0]: true when the
     * page's first hero sits behind its text and so must run edge to edge.
     */
    private static final String LAYOUT_PROBLEMS = String.join("\n",
            "const behind = arguments[0]; const problems = [];",
            "const root = document.documentElement;",
            "if (root.scrollWidth > root.clientWidth + 1) problems.push('sideways scroll: ' + root.scrollWidth + ' > ' + root.clientWidth);",
            "const header = document.querySelector('.st-header').getBoundingClientRect();",
            "const hero = document.querySelector('.st-page-prose > .pb-hero');",
            "if (!hero || hero !== document.querySelector('.st-page-prose').firstElementChild) problems.push('the hero does not open the page');",
            "const title = document.querySelector('.st-page > h1.st-h1');",
            "if (!title) { problems.push('the page title left the page'); }",
            "else { const t = title.getBoundingClientRect(); if (t.width > 1 || t.height > 1) problems.push('the page title still shows: ' + t.width + 'x' + t.height); }",
            "if (hero) {",
            "  const h = hero.getBoundingClientRect();",
            "  if (h.top < header.bottom - 1) problems.push('the hero runs under the header');",
            "  if (behind) {",
            "    if (Math.abs(h.top - header.bottom) > 1) problems.push('the hero does not meet the header: ' + (h.top - header.bottom) + 'px');",
            "    if (h.left > 1 || h.right < root.clientWidth - 1) problems.push('the hero is not edge to edge: ' + h.left + '..' + h.right + ' of ' + root.clientWidth);",
            "    if (h.height < 360) problems.push('the hero is short: ' + h.height);",
            "    const ink = getComputedStyle(hero.querySelector('.pb-hero-body > h2')).color;",
            "    if (ink !== 'rgb(255, 255, 255)') problems.push('the hero text is not in the hero ink: ' + ink);",
            "  } else if (h.width > document.querySelector('.st-page-prose').getBoundingClientRect().width + 1) {",
            "    problems.push('a hero beside its picture left the column: ' + h.width);",
            "  }",
            "  if (!hero.querySelector('.pb-hero-actions a.pb-button')) {",
            "    problems.push('the hero has no button');",
            "  }",
            "}",
            "return problems;");

    @Test
    void bothApprovedHomesLookLikeTheirCardsAtDesktopAndPhoneWidths() throws Exception {
        loginAsAdmin();
        boolean uploadsWere = setGlobalFlag("uploads.enabled", true);
        Files.createDirectories(SCREENS);
        List<String> failures = new ArrayList<>();
        try (AdminToken token = AdminToken.mint("SiteHomeScreensIT", "ADMIN", null)) {
            String nonce = Long.toString(System.nanoTime(), 36);
            String jake = "sitejake" + nonce;
            home(token.raw(), jake, "Jake Fear", JAKE_HOME,
                    Map.of("sitePalette", "HARBOR", "siteTypePair", "EDITORIAL", "siteHeader", "INLINE",
                            "siteDensity", "COMFORTABLE", "siteImages", "ROUNDED"));
            String maiia = "sitemaiia" + nonce;
            home(token.raw(), maiia, "Maiia Vorobiova", MAIIA_HOME,
                    Map.of("sitePalette", "EMBER", "siteTypePair", "GALLERY", "siteHeader", "MINIMAL",
                            "siteDensity", "COMFORTABLE", "siteImages", "SQUARE"));
            for (boolean narrow : new boolean[] {false, true}) {
                for (String[] site : new String[][] {{jake, "jake"}, {maiia, "maiia"}}) {
                    String where = site[1] + (narrow ? " at 390px" : " at 1280px");
                    for (String problem : look(site[0], site[1], "maiia".equals(site[1]), narrow)) {
                        failures.add(where + ": " + problem);
                    }
                }
            }
        } finally {
            setGlobalFlag("uploads.enabled", uploadsWere);
            logout();
        }
        assertTrue(failures.isEmpty(), "the site homes do not look right:\n  " + String.join("\n  ", failures));
    }

    /** Opens a blog's root at one width, saves a full-page screenshot and returns the layout problems. */
    private List<String> look(String handle, String name, boolean behind, boolean narrow) throws IOException {
        HasCdp cdp = (HasCdp) WebDriverRunner.getWebDriver();
        int width = narrow ? 390 : 1280;
        cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride",
                Map.of("width", width, "height", narrow ? 844 : 900, "deviceScaleFactor", 1, "mobile", narrow));
        try {
            openPath("/" + handle + "/");
            $(".st-page-prose .pb-hero").should(exist);
            BrowserHealth.current().settle();
            executeAsyncJavaScript("var done = arguments[arguments.length - 1];"
                    + "Promise.all(Array.from(document.images).map(function (i) { i.loading = 'eager';"
                    + " return i.complete ? null : new Promise(function (r) { i.onload = i.onerror = r; }); }))"
                    + ".then(function () { return document.fonts.ready; }).then(function () { done(true); });");
            List<String> problems = executeJavaScript(LAYOUT_PROBLEMS, behind);
            executeJavaScript("window.scrollTo(0, 0);");
            Number height = executeJavaScript("return document.documentElement.scrollHeight;");
            Map<String, Object> shot = cdp.executeCdpCommand("Page.captureScreenshot", Map.of("format", "png",
                    "captureBeyondViewport", true,
                    "clip", Map.of("x", 0, "y", 0, "width", width, "height", height.intValue(), "scale", 1)));
            Files.write(SCREENS.resolve(name + (narrow ? "-390.png" : "-1280.png")),
                    Base64.getDecoder().decode((String) shot.get("data")));
            return problems == null ? List.of() : problems;
        } finally {
            cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
        }
    }

    // ---------------------------------------------------------------- fixture

    /**
     * A blog on the site theme with the given look: a picture, the home page as its front page,
     * two more pages, three posts with the picture, and a menu of Home, the two pages and the posts.
     */
    private static void home(String token, String handle, String name, String text, Map<String, Object> look)
            throws Exception {
        BlockScreensIT.send(token, "POST", "/api/v1/weblogs", Map.of("handle", handle, "name", name, "theme", "site"), 201);
        String image = BlockScreensIT.upload(token, handle);
        String homeId = page(token, handle, "Home", "home", text.replace("{IMG}", image));
        String aboutId = page(token, handle, "About", "about", "A plain page about the work.");
        String contactId = page(token, handle, "Contact", "contact", "Write any time.");
        for (int i = 1; i <= 3; i++) {
            Map<String, Object> post = new LinkedHashMap<>();
            post.put("title", i == 2 ? "Writing the runbook before the incident" : "Post number " + i);
            post.put("text", "Post text " + i);
            post.put("status", "PUBLISHED");
            post.put("featuredImageId", image);
            BlockScreensIT.send(token, "POST", "/api/v1/weblogs/" + handle + "/entries", post, 201);
        }
        Map<String, Object> settings = new LinkedHashMap<>(look);
        settings.put("frontPage", homeId);
        // the cards are drawn at the standard width (1040px); WIDE, the default, is 1280px
        settings.put("pageWidth", "STANDARD");
        BlockScreensIT.send(token, "PATCH", "/api/v1/weblogs/" + handle, settings, 200);
        BlockScreensIT.send(token, "PUT", "/api/v1/weblogs/" + handle + "/menu", Map.of("items", List.of(
                Map.of("kind", "PAGE", "page", homeId, "label", "Home"),
                Map.of("kind", "PAGE", "page", aboutId),
                Map.of("kind", "POSTS", "label", "Articles"),
                Map.of("kind", "PAGE", "page", contactId))), 200);
    }

    private static String page(String token, String handle, String title, String slug, String text) throws Exception {
        JsonNode created = BlockScreensIT.send(token, "POST", "/api/v1/weblogs/" + handle + "/pages",
                Map.of("title", title, "slug", slug, "text", text, "status", "PUBLISHED"), 201);
        String id = created.path("id").asString(null);
        assertNotNull(id, "a new page answers its id: " + created);
        return id;
    }
}
