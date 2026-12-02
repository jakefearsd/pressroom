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
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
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
import tools.jackson.databind.ObjectMapper;

import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeAsyncJavaScript;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every page block, looked at: one page holding each block in each variant (the three hero
 * sides, a plain band and each tone, two to four feature columns, the three card styles, a
 * timeline and the posts list, with pictures) on each theme an author can wear, at a desktop
 * width and a phone width.
 *
 * <p>The block styles shipped once without anyone seeing them, and a theme's generic prose rules
 * quietly beat them: the hero button's label was painted in the button's own colour, titles were
 * pushed off their icons and their timeline dots, and a card's stretched title link covered the
 * links in its text. The string tests could not see any of that. This test asserts those facts on
 * the computed layout, and leaves a full-page screenshot of each theme and width in
 * {@code target/block-screens/} for a person to look at.
 *
 * <p>{@code frontpage} is not here: it is the site's own front page, not a theme an author can put
 * a weblog on ({@code ThemeMatrixIT}); its block styles are the shared ones these themes use.
 */
@ResourceLock(PressroomIT.GLOBAL_CONFIG)
class BlockScreensIT extends PressroomIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final Path SCREENS = Paths.get("target", "block-screens");

    private static final List<String> THEMES = List.of("journal", "portfolio", "site", "travel");

    /** Every block in every variant; {IMG} is the uploaded picture. */
    static final String EVERY_BLOCK = String.join("\n\n",
            "[hero image=\"{IMG}\" side=\"right\" action=\"Book a session\" href=\"/about\"]\n"
                    + "## Portraits that feel like you\nNatural-light portraits and weddings. **Calm**, unhurried, honest.\n[/hero]",
            "[hero image=\"{IMG}\" side=\"left\" action=\"See the work\" href=\"#work\"]\n"
                    + "## The picture on the left\nThe text sits to the right, with a [link](https://example.com) in it.\n[/hero]",
            "[hero image=\"{IMG}\" side=\"behind\" action=\"Get in touch\" href=\"mailto:hi@example.com\"]\n"
                    + "## Text over the picture\nA tint under the text keeps it readable.\n[/hero]",
            "[features columns=\"2\"]\n[feature icon=\"camera\" title=\"Sessions\"]One hour, and a [link](https://example.com).[/feature]\n"
                    + "[feature icon=\"heart\" title=\"Weddings\"]Ceremony to first dance.[/feature]\n[/features]",
            "[features columns=\"3\"]\n[feature icon=\"star\" title=\"Fast\"]Proofs within a week.[/feature]\n"
                    + "[feature image=\"{IMG}\" title=\"With an image\"]An image instead of an icon.[/feature]\n"
                    + "[feature icon=\"leaf\" title=\"Natural\"]No studio lights.[/feature]\n[/features]",
            "[features columns=\"4\"]\n[feature icon=\"mail\" title=\"Write\"]Tell me about it.[/feature]\n"
                    + "[feature icon=\"calendar\" title=\"Book\"]Pick a date.[/feature]\n"
                    + "[feature icon=\"camera\" title=\"Shoot\"]We make the pictures.[/feature]\n"
                    + "[feature icon=\"download\" title=\"Receive\"]A gallery to keep.[/feature]\n[/features]",
            "[section]\n## A plain section\nOnly the spacing changes.\n[/section]",
            "[section tone=\"soft\"]\n## A soft section\nSome text with a [link](https://example.com).\n\n"
                    + "[cards style=\"grid\"]\n[card image=\"{IMG}\" title=\"Grid card one\" href=\"/about\"]Body with a "
                    + "[link inside the card](https://example.com).[/card]\n[card image=\"{IMG}\" title=\"Grid card two\"]No link.[/card]\n"
                    + "[card title=\"Grid card three\" href=\"/about\"]No image.[/card]\n[/cards]\n[/section]",
            "[section tone=\"strong\"]\n## A strong section\n[features columns=\"3\"]\n"
                    + "[feature icon=\"shield-check\" title=\"Insured\"]Fully covered.[/feature]\n"
                    + "[feature icon=\"clock\" title=\"On time\"]Always early.[/feature]\n"
                    + "[feature icon=\"users\" title=\"Two shooters\"]Nothing missed.[/feature]\n[/features]\n[/section]",
            "[section tone=\"accent\"]\n## An accent section\nShort text on the accent, with a [link](https://example.com).\n[/section]",
            "[cards style=\"list\"]\n[card image=\"{IMG}\" title=\"A list card\" href=\"/about\"]With a [link](https://example.com) "
                    + "in the body.[/card]\n[card title=\"A list card without an image\"]Text only.[/card]\n[/cards]",
            "[cards style=\"large\"]\n[card image=\"{IMG}\" title=\"A large card\" href=\"/about\"]Stacked image cards.[/card]\n"
                    + "[card image=\"{IMG}\" title=\"A second large card\"]Another.[/card]\n[/cards]",
            "[timeline]\n[event when=\"2020 to 2024\" title=\"Lead photographer\" place=\"Studio North\"]Ran the studio.[/event]\n"
                    + "[event when=\"2016 to 2020\" title=\"Second shooter\" place=\"Big Weddings Co.\"]Learned the trade.[/event]\n"
                    + "[event when=\"2015\" title=\"First camera\"]It began.[/event]\n[/timeline]",
            "[posts count=\"3\" title=\"Latest posts\"]");

    /**
     * The layout facts that broke before anyone looked, as a list of problems (empty when all hold).
     * arguments[0]: true at the phone width, where an event's date stands above its title.
     */
    private static final String LAYOUT_PROBLEMS = String.join("\n",
            "const narrow = arguments[0]; const problems = [];",
            "const root = document.documentElement;",
            "if (root.scrollWidth > root.clientWidth + 1) problems.push('sideways scroll: ' + root.scrollWidth + ' > ' + root.clientWidth);",
            "for (const b of document.querySelectorAll('.pb-button')) {",
            "  const s = getComputedStyle(b);",
            "  if (s.color === s.backgroundColor) problems.push('button label in its own colour: ' + b.textContent);",
            "}",
            "for (const e of document.querySelectorAll('.pb-event')) {",
            "  const below = e.querySelector('.pb-event-title').getBoundingClientRect().top - e.getBoundingClientRect().top;",
            "  if (below > (narrow ? 40 : 8)) problems.push('event title ' + Math.round(below) + 'px below its dot');",
            "}",
            "for (const f of document.querySelectorAll('.pb-feature')) {",
            "  const title = f.querySelector('.pb-feature-title'); const first = f.firstElementChild;",
            "  if (first !== title) {",
            "    const gap = title.getBoundingClientRect().top - first.getBoundingClientRect().bottom;",
            "    if (gap > 24) problems.push('feature title ' + Math.round(gap) + 'px below its icon: ' + title.textContent);",
            "  }",
            "}",
            "for (const a of document.querySelectorAll('.pb-card-body p a')) {",
            // a link that wraps has an empty middle: aim at its first line box, not its bounding box
            "  a.scrollIntoView({block: 'center'}); const r = a.getClientRects()[0];",
            "  const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);",
            "  if (hit !== a && !a.contains(hit)) problems.push('card text link covered by ' + (hit && hit.outerHTML.slice(0, 60)));",
            "}",
            "for (const band of document.querySelectorAll('.pb-tone-strong, .pb-tone-accent')) {",
            "  for (const a of band.querySelectorAll('.pb-section-inner p a')) {",
            "    if (getComputedStyle(a).color !== getComputedStyle(band).color) problems.push('band link not in the band ink: ' + a.textContent);",
            "  }",
            "}",
            "const hero = document.querySelector('.pb-hero-right .pb-hero-body > h2');",
            "if (!hero || parseFloat(getComputedStyle(hero).fontSize) < (narrow ? 1.5 : 1.8) * parseFloat(getComputedStyle(document.querySelector('.pb-hero-body p')).fontSize)) {",
            "  problems.push('the hero intro heading is not large');",
            "}",
            "return problems;");

    @Test
    void everyBlockOnEveryThemeLooksRightAtDesktopAndPhoneWidths() throws Exception {
        loginAsAdmin();
        boolean uploadsWere = setGlobalFlag("uploads.enabled", true);
        Files.createDirectories(SCREENS);
        List<String> failures = new ArrayList<>();
        try (AdminToken token = AdminToken.mint("BlockScreensIT", "ADMIN", null)) {
            for (String theme : THEMES) {
                String handle = "blocks" + theme + Long.toString(System.nanoTime(), 36);
                fixture(token.raw(), handle, theme);
                for (boolean narrow : new boolean[] {false, true}) {
                    String where = theme + (narrow ? " at 390px" : " at 1280px");
                    List<String> problems = look(handle, theme, narrow);
                    for (String problem : problems) {
                        failures.add(where + ": " + problem);
                    }
                }
            }
        } finally {
            setGlobalFlag("uploads.enabled", uploadsWere);
            logout();
        }
        assertTrue(failures.isEmpty(), "the blocks do not look right:\n  " + String.join("\n  ", failures));
    }

    /** Spec criterion 13: the timeline fills the site column (capped at 46rem of text), and the phone does not scroll sideways. */
    @Test
    void theTimelineUsesTheSiteColumn() throws Exception {
        loginAsAdmin();
        boolean uploadsWere = setGlobalFlag("uploads.enabled", true);
        HasCdp cdp = (HasCdp) WebDriverRunner.getWebDriver();
        try (AdminToken token = AdminToken.mint("BlockScreensIT", "ADMIN", null)) {
            String handle = "timeline" + Long.toString(System.nanoTime(), 36);
            fixture(token.raw(), handle, "site");
            for (int width : new int[] {1280, 390}) {
                cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride",
                        Map.of("width", width, "height", 900, "deviceScaleFactor", 1, "mobile", width < 600));
                try {
                    openPath("/" + handle + "/blocks");
                    $(".pb-timeline .pb-event-body").should(exist);
                    BrowserHealth.current().settle();
                    List<Number> facts = executeJavaScript(
                            "const wrap = document.querySelector('.st-wrap'); const cs = getComputedStyle(wrap);"
                            + "const inner = wrap.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);"
                            + "let widest = 0; for (const b of document.querySelectorAll('.pb-event-body')) widest = Math.max(widest, b.getBoundingClientRect().width);"
                            + "const root = document.documentElement;"
                            + "return [widest, inner, 46 * parseFloat(getComputedStyle(root).fontSize), root.scrollWidth - root.clientWidth];");
                    double widest = facts.get(0).doubleValue();
                    double inner = facts.get(1).doubleValue();
                    double cap = facts.get(2).doubleValue();
                    assertTrue(facts.get(3).doubleValue() <= 1, "sideways scroll at " + width + "px");
                    if (width == 1280) {
                        assertTrue(widest > inner / 2, "the widest event body is " + widest + "px of a " + inner + "px column");
                        assertTrue(widest <= cap + 1, "the widest event body is " + widest + "px, over 46rem (" + cap + "px)");
                    }
                } finally {
                    cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
                }
            }
        } finally {
            setGlobalFlag("uploads.enabled", uploadsWere);
            logout();
        }
    }

    /** Opens the blocks page at one width, saves a full-page screenshot and returns the layout problems. */
    private List<String> look(String handle, String theme, boolean narrow) throws IOException {
        HasCdp cdp = (HasCdp) WebDriverRunner.getWebDriver();
        int width = narrow ? 390 : 1280;
        cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride",
                Map.of("width", width, "height", narrow ? 844 : 900, "deviceScaleFactor", 1, "mobile", narrow));
        try {
            openPath("/" + handle + "/blocks");
            $(".pb-posts .pb-post").should(exist);
            BrowserHealth.current().settle();
            // Lazy pictures below the fold would show as empty boxes in a full-page shot: load them all first.
            executeAsyncJavaScript("var done = arguments[arguments.length - 1];"
                    + "Promise.all(Array.from(document.images).map(function (i) { i.loading = 'eager';"
                    + " return i.complete ? null : new Promise(function (r) { i.onload = i.onerror = r; }); }))"
                    + ".then(function () { done(true); });");
            List<String> problems = executeJavaScript(LAYOUT_PROBLEMS, narrow);
            executeJavaScript("window.scrollTo(0, 0);");
            Number height = executeJavaScript("return document.documentElement.scrollHeight;");
            Map<String, Object> shot = cdp.executeCdpCommand("Page.captureScreenshot", Map.of("format", "png",
                    "captureBeyondViewport", true,
                    "clip", Map.of("x", 0, "y", 0, "width", width, "height", height.intValue(), "scale", 1)));
            Files.write(SCREENS.resolve(theme + (narrow ? "-390.png" : "-1280.png")),
                    Base64.getDecoder().decode((String) shot.get("data")));
            return problems == null ? List.of() : problems;
        } finally {
            cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
        }
    }

    // ---------------------------------------------------------------- fixture

    /** A weblog on the theme, a picture, an About page, the blocks page and three posts with that picture. */
    private static void fixture(String token, String handle, String theme) throws Exception {
        send(token, "POST", "/api/v1/weblogs", Map.of("handle", handle, "name", "Blocks on " + theme, "theme", theme), 201);
        String image = upload(token, handle);
        send(token, "POST", "/api/v1/weblogs/" + handle + "/pages",
                Map.of("title", "About", "slug", "about", "text", "Plain page.", "status", "PUBLISHED"), 201);
        send(token, "POST", "/api/v1/weblogs/" + handle + "/pages",
                Map.of("title", "Every block", "slug", "blocks", "text", EVERY_BLOCK.replace("{IMG}", image),
                        "status", "PUBLISHED"), 201);
        for (int i = 1; i <= 3; i++) {
            Map<String, Object> post = new LinkedHashMap<>();
            post.put("title", i == 2 ? "A longer post title that wraps onto a second line" : "Post number " + i);
            post.put("text", "Post text " + i);
            post.put("status", "PUBLISHED");
            post.put("featuredImageId", image);
            send(token, "POST", "/api/v1/weblogs/" + handle + "/entries", post, 201);
        }
    }

    /** One API call with the token; asserts the status and answers the JSON body (SiteHomeScreensIT shares it). */
    static JsonNode send(String token, String method, String path, Map<String, Object> body, int expected)
            throws Exception {
        HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode(), method + " " + path + ": " + response.body());
        return JSON.readTree(response.body());
    }

    /** Uploads the bundled hawk.jpg and returns its media id (SiteHomeScreensIT shares it). */
    static String upload(String token, String handle) throws Exception {
        String boundary = "----blockscreens" + System.nanoTime();
        byte[] image = Files.readAllBytes(testImage());
        byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"hawk.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[head.length + image.length + tail.length];
        System.arraycopy(head, 0, body, 0, head.length);
        System.arraycopy(image, 0, body, head.length, image.length);
        System.arraycopy(tail, 0, body, head.length + image.length, tail.length);
        HttpResponse<String> response = CLIENT.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/weblogs/" + handle + "/media"))
                        .timeout(Duration.ofSeconds(30))
                        .header("Authorization", "Bearer " + token)
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode(), "upload: " + response.body());
        String id = JSON.readTree(response.body()).path("results").path(0).path("file").path("id").asString(null);
        assertNotNull(id, "the upload answers the new file's id: " + response.body());
        return id;
    }

    private static Path testImage() throws URISyntaxException {
        URL resource = BlockScreensIT.class.getResource("/hawk.jpg");
        assertNotNull(resource, "hawk.jpg must be on the it-selenium test classpath");
        return Paths.get(resource.toURI());
    }
}
