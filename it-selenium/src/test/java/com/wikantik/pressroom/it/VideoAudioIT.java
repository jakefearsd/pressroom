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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.SelenideElement;
import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.By;
import org.openqa.selenium.chromium.HasCdp;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.codeborne.selenide.CollectionCondition.size;
import static com.codeborne.selenide.Condition.disappear;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.executeAsyncJavaScript;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.open;
import static com.codeborne.selenide.Selenide.switchTo;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 5 in a browser (criterion 14, with 9's layout and 10's upload screen): a small WebM
 * clip uploaded through the real upload route into a weblog of its own, a published post holding
 * {@code [video id=]}, and a reader's browser that shows the player under the theme's policy, seeks
 * in it (which only works when the media route answers byte ranges), and keeps the figure inside its
 * column at a phone and a desktop width. The ranged request itself, a private file's 404 and the
 * editor's Insert form and upload screen are checked here too.
 *
 * <p>The clip ({@code clip.webm}: 3 s, 160x90, VP8, a keyframe every second) was made with
 * {@code ffmpeg -f lavfi -i testsrc=duration=3:size=160x90:rate=10 -c:v libvpx -b:v 40k -g 10 -an};
 * WebM, because every Chrome build plays VP8 where H.264 depends on the build.
 *
 * <p>The weblog is this class's own, so no shared-media lock; uploads must stay on while it runs,
 * so it reads {@code GLOBAL_CONFIG} as {@code FileBlockIT} does, switching uploads on through the
 * API at the start.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class VideoAudioIT extends PressroomIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private static final String DIALOGS = "[role='dialog']";
    private static final String PLAYER = "figure.media.media-video video.media-player";

    private static AdminToken token;
    private static String handle;
    private static String clipName;
    private static String clipId;
    private static String privateId;
    private static String permalink;
    private static byte[] clip;

    @BeforeAll
    static void fixture() throws Exception {
        clip = Files.readAllBytes(resource("/clip.webm"));
        assertTrue(clip.length > 10_000, "clip.webm is the 16 KB clip, copied unfiltered: " + clip.length);
        token = AdminToken.mint("VideoAudioIT", "ADMIN", null);
        send("PATCH", "/api/v1/admin/config", Map.of("uploads.enabled", "true"), 200);
        handle = "avit" + Long.toString(System.nanoTime(), 36);
        send("POST", "/api/v1/weblogs", Map.of("handle", handle, "name", "Video and audio", "theme", "journal"), 201);
        clipName = "clip-" + Long.toString(System.nanoTime(), 36) + ".webm";
        clipId = upload(clipName, null);

        JsonNode directory = send("POST", "/api/v1/weblogs/" + handle + "/media/directories",
                Map.of("name", "private-clips"), 201);
        String directoryId = directory.get("id").asString();
        send("PATCH", "/api/v1/weblogs/" + handle + "/media/directories/" + directoryId,
                Map.of("isPrivate", true), 200);
        privateId = upload("secret-" + clipName, directoryId);

        Map<String, Object> post = new LinkedHashMap<>();
        post.put("title", "A clip of the harbour");
        post.put("text", "Before the clip.\n\n[video id=\"" + clipId + "\"]Test card at dawn[/video]\n\nAfter the clip.");
        post.put("status", "PUBLISHED");
        permalink = send("POST", "/api/v1/weblogs/" + handle + "/entries", post, 201).get("permalink").asString();
        assertNotNull(permalink);
    }

    @AfterAll
    static void revoke() throws IOException {
        if (token != null) {
            token.close();
        }
    }

    @Test
    void pageWithAVideoShowsAPlayer() {
        open(permalink);
        SelenideElement player = $(PLAYER).should(exist);
        assertEquals("metadata", player.getAttribute("preload"));
        assertNotNull(player.getAttribute("controls"));
        assertNull(player.getAttribute("autoplay"));
        SelenideElement source = player.$("source").should(exist);
        assertEquals("video/webm", source.getAttribute("type"));
        assertTrue(source.getAttribute("src").endsWith(mediaPath(clipId)), source.getAttribute("src"));
        $("figure.media-video figcaption.media-caption").shouldHave(text("Test card at dawn"));

        // the policy admits the source (a refused one is a blocked request) and the metadata loads
        Number duration = executeAsyncJavaScript(String.join("\n",
                "var done = arguments[arguments.length - 1];",
                "var v = document.querySelector(arguments[0]);",
                "var timer = setTimeout(function () { done(-1); }, 15000);",
                "var ready = function () { clearTimeout(timer); done(v.duration); };",
                "if (v.readyState >= 1) { ready(); } else { v.addEventListener('loadedmetadata', ready); }"),
                PLAYER);
        assertTrue(duration.doubleValue() > 2.5 && duration.doubleValue() < 3.5, "duration " + duration);
        BrowserHealth.current().settle();
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();
    }

    @Test
    void rangedRequestReturns206() throws Exception {
        HttpResponse<byte[]> response = CLIENT.send(HttpRequest.newBuilder(URI.create(origin() + mediaUrl(clipId)))
                .timeout(Duration.ofSeconds(20)).header("Range", "bytes=0-99").GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertEquals(206, response.statusCode());
        assertEquals("bytes 0-99/" + clip.length, response.headers().firstValue("Content-Range").orElse(null));
        assertEquals("bytes", response.headers().firstValue("Accept-Ranges").orElse(null));
        assertEquals(100, response.body().length);
        assertArrayEquals(java.util.Arrays.copyOf(clip, 100), response.body());
    }

    @Test
    void seekingDoesNotFail() {
        open(permalink);
        $(PLAYER).should(exist);
        Map<String, Object> result = executeAsyncJavaScript(String.join("\n",
                "var done = arguments[arguments.length - 1];",
                "var v = document.querySelector(arguments[0]);",
                "var timer = setTimeout(function () {",
                "  done({ stage: 'timeout', time: v.currentTime, ready: v.readyState, error: v.error && v.error.code });",
                "}, 20000);",
                "v.muted = true;",
                "v.addEventListener('timeupdate', function played() {",
                "  if (v.currentTime < 1) { return; }",
                "  v.removeEventListener('timeupdate', played);",
                "  v.pause();",
                "  v.addEventListener('seeked', function () {",
                "    clearTimeout(timer);",
                "    done({ stage: 'seeked', time: v.currentTime, error: v.error && v.error.code });",
                "  }, { once: true });",
                "  v.currentTime = 2.5;",
                "});",
                "v.play().catch(function (e) { clearTimeout(timer); done({ stage: 'play: ' + e.message }); });"),
                PLAYER);
        assertEquals("seeked", result.get("stage"), String.valueOf(result));
        assertNull(result.get("error"), String.valueOf(result));
        double time = ((Number) result.get("time")).doubleValue();
        assertTrue(Math.abs(time - 2.5) < 0.2, "read back " + time);
    }

    @Test
    void figureStaysWithinItsColumnAt360And1280() {
        HasCdp cdp = (HasCdp) WebDriverRunner.getWebDriver();
        for (int width : new int[] {360, 1280}) {
            boolean narrow = width < 400;
            cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride",
                    Map.of("width", width, "height", narrow ? 800 : 900, "deviceScaleFactor", 1, "mobile", narrow));
            try {
                open(permalink);
                $(PLAYER).should(exist);
                BrowserHealth.current().settle();
                List<String> problems = executeJavaScript(String.join("\n",
                        "var problems = [];",
                        "var root = document.documentElement;",
                        "if (root.scrollWidth > root.clientWidth) { problems.push('page scrolls sideways: ' + root.scrollWidth + ' > ' + root.clientWidth); }",
                        "var figure = document.querySelector('figure.media-video');",
                        "if (figure.scrollWidth > figure.clientWidth) { problems.push('figure overflows: ' + figure.scrollWidth + ' > ' + figure.clientWidth); }",
                        "var column = figure.parentElement.getBoundingClientRect();",
                        "var box = figure.getBoundingClientRect();",
                        "var player = figure.querySelector('video').getBoundingClientRect();",
                        "if (box.left < column.left - 1 || box.right > column.right + 1) { problems.push('figure outside its column'); }",
                        "if (player.right > box.right + 1 || player.width < 0.9 * box.width) { problems.push('player does not span the figure: ' + player.width + ' of ' + box.width); }",
                        "return problems;"));
                assertTrue(problems.isEmpty(), width + "px: " + problems);
            } finally {
                cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
            }
        }
    }

    @Test
    void privateMediaIs404ToAnAnonymousBrowser() throws Exception {
        for (String range : new String[] {null, "bytes=0-99"}) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin() + mediaUrl(privateId)))
                    .timeout(Duration.ofSeconds(20)).GET();
            if (range != null) {
                request.header("Range", range);
            }
            HttpResponse<byte[]> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(404, response.statusCode(), "Range " + range);
            assertTrue(response.headers().firstValue("Content-Range").isEmpty());
            assertTrue(response.headers().firstValue("Accept-Ranges").isEmpty());
        }
        // and so does a reader's browser, from a page of the same blog
        BrowserHealth.current().expectRefusal(mediaPath(privateId));
        open(permalink);
        $(PLAYER).should(exist);
        for (String range : new String[] {"", "bytes=0-99"}) {
            Number status = executeAsyncJavaScript(String.join("\n",
                    "var done = arguments[arguments.length - 1];",
                    "var headers = arguments[1] ? { Range: arguments[1] } : {};",
                    "fetch(arguments[0], { headers: headers, cache: 'no-store' })",
                    "  .then(function (r) { done(r.status); }, function () { done(-1); });"),
                    mediaUrl(privateId), range);
            assertEquals(404, status.intValue(), "browser, Range " + range);
        }
    }

    @Test
    void uploadScreenShowsTheAvLimit() {
        loginAsAdmin();
        try {
            openPath(PagesMediaApp.mediaUpload(handle));
            $("#mediaUploadLimit").shouldBe(visible)
                    .shouldHave(text("Images and documents can be up to 25.0 MB."))
                    .shouldHave(text("Video and audio can be up to 90.0 MB."));
        } finally {
            logout();
        }
    }

    @Test
    void insertMenuInsertsVideoShortcode() {
        loginAsAdmin();
        try {
            openPath(AdminApp.newEntry(handle));
            AdminApp.awaitEditor();
            $(Editor.ROOT).should(exist);
            Editor.choosePreview(Editor.PREVIEW_OFF);
            Editor.setText("");

            $("#shortcodeInsertButton").shouldBe(visible).click();
            $("#shortcodeInsertMenu .shortcode-card[data-shortcode='video']").shouldBe(visible).click();
            SelenideElement form = $$(DIALOGS).shouldHave(size(1)).first();
            // the first chooser is the file's (then the poster's and the captions')
            form.$$(By.xpath(".//button[normalize-space()='Choose…']")).first().shouldBe(visible).click();
            $$(DIALOGS).shouldHave(size(2));
            $(".mediaObject[aria-label='" + clipName + "']").shouldBe(visible).click();
            $$(DIALOGS).shouldHave(size(1));
            form.$(".modal-footer .btn-primary").shouldBe(visible).click();
            $$(DIALOGS).shouldHave(size(0));

            // a player with no caption is written as the bare tag (block-forms.json pins it)
            assertEquals("[video id=\"" + clipId + "\"]", Editor.getText().strip());
        } finally {
            logout();
        }
    }

    /**
     * The large-upload route the deployment guide gives: the admin at another address of the same
     * server (on a home network, {@code http://<host>:<port>} instead of the public name). Here the
     * other address is {@code localhost} where the run's absolute URL says {@code 127.0.0.1}: signing in,
     * the admin screens and an upload through them all stay on the address the admin used.
     */
    @Test
    void theAdminWorksFromAnotherAddressOfTheSameServer() throws IOException {
        String other = baseUrl().replace("://127.0.0.1:", "://localhost:");
        assertTrue(other.contains("://localhost:"), other);
        Path file = Files.createTempFile("lan-", ".webm");
        try {
            Files.write(file, clip);
            open(other + "/pressroom-ui/login.rol?author");
            openAuthorSignIn();
            $("#j_username").setValue(ADMIN_USERNAME);
            $("#j_password").setValue(ADMIN_PASSWORD);
            $("#login").click();
            $("#j_username").should(disappear);
            BrowserHealth.current().settle();

            open(other + PagesMediaApp.mediaUpload(handle));
            $("#uploadedFiles").should(exist).uploadFile(file.toFile());
            $("#uploadButton").click();
            $("#createPostButton").should(exist);
            assertTrue(WebDriverRunner.url().startsWith(other), WebDriverRunner.url());
        } finally {
            Files.deleteIfExists(file);
            logout();
        }
    }

    /**
     * The owner's live preview of a custom-domain blog runs on the main address, not the domain: the
     * page editor's preview pane frames the theme there and fills it with the server's render. The
     * player's source, poster and caption track must all load from there (the published page on the
     * domain keeps the domain's own media route, which the main address does not serve for it).
     */
    @Test
    void theOwnersPreviewOfACustomDomainBlogPlaysItsVideo() throws Exception {
        String site = "avsite" + Long.toString(System.nanoTime(), 36);
        send("POST", "/api/v1/weblogs", Map.of("handle", site, "name", "A video site", "theme", "journal"), 201);
        send("PATCH", "/api/v1/weblogs/" + site, Map.of("customDomain", site + ".example.com"), 200);
        String video = upload(site, "harbour.webm", "video/webm", clip, null);
        String poster = upload(site, "harbour.png", "image/png", png(), null);
        String captions = upload(site, "harbour.vtt", "text/vtt",
                "WEBVTT\n\n00:00.000 --> 00:02.000\nThe harbour at dawn\n".getBytes(StandardCharsets.UTF_8), null);

        loginAsAdmin();
        try {
            openPath(PagesMediaApp.newPage(site));
            PagesMediaApp.awaitPageEditor();
            Editor.choosePreview(Editor.PREVIEW_OFF);
            // This test is about the preview's video on a custom domain that does not resolve here. Rich would draw
            // the video card's thumbnail from that same unresolvable host, which BrowserHealth rightly reports.
            Editor.useSource();
            Editor.setText("[video id=\"" + video + "\" poster=\"" + poster + "\" captions=\"" + captions
                    + "\"]The harbour at dawn[/video]");
            Editor.choosePreview(Editor.PREVIEW_FULL);
            switchTo().frame($(Editor.PREVIEW_FRAME).shouldBe(visible));
            try {
                $("#previewArticle " + PLAYER).should(exist, Duration.ofSeconds(15));
                Map<String, Object> loaded = executeAsyncJavaScript(String.join("\n",
                        "var done = arguments[arguments.length - 1];",
                        "var v = document.querySelector(arguments[0]);",
                        "var src = v.querySelector('source').src, track = v.querySelector('track').src;",
                        "var status = function (url, headers) {",
                        "  return fetch(url, { headers: headers || {}, cache: 'no-store' })",
                        "    .then(function (r) { return r.status; }, function () { return -1; });",
                        "};",
                        "var metadata = new Promise(function (resolve) {",
                        "  var timer = setTimeout(function () { resolve(-1); }, 15000);",
                        "  var ready = function () { clearTimeout(timer); resolve(v.duration); };",
                        "  if (v.readyState >= 1) { ready(); } else {",
                        "    v.addEventListener('loadedmetadata', ready);",
                        "    v.addEventListener('error', function () { clearTimeout(timer); resolve(-2); }, true);",
                        "  }",
                        "});",
                        "Promise.all([metadata, status(src, { Range: 'bytes=0-99' }), status(v.poster), status(track)])",
                        "  .then(function (r) {",
                        "    done({ duration: r[0], source: r[1], poster: r[2], track: r[3], src: src,",
                        "      posterUrl: v.poster, trackUrl: track, error: v.error && v.error.code });",
                        "  });"),
                        "#previewArticle " + PLAYER);
                assertEquals(206L, ((Number) loaded.get("source")).longValue(), String.valueOf(loaded));
                assertEquals(200L, ((Number) loaded.get("poster")).longValue(), String.valueOf(loaded));
                assertEquals(200L, ((Number) loaded.get("track")).longValue(), String.valueOf(loaded));
                double duration = ((Number) loaded.get("duration")).doubleValue();
                assertTrue(duration > 2.5 && duration < 3.5, String.valueOf(loaded));
                assertNull(loaded.get("error"), String.valueOf(loaded));
            } finally {
                switchTo().defaultContent();
            }
        } finally {
            // the mode is remembered in localStorage, and classes share a browser
            Editor.choosePreview(Editor.PREVIEW_OFF);
            logout();
        }
    }

    // ---------------------------------------------------------------- helpers

    /** The media route for a file of this class's weblog, under the context path: what the player's src is. */
    private static String mediaUrl(String id) {
        return URI.create(baseUrl()).getPath() + mediaPath(id);
    }

    private static String mediaPath(String id) {
        return "/" + handle + "/mediaresource/" + id;
    }

    /** Scheme, host and port of the run's base URL. */
    private static String origin() {
        URI base = URI.create(baseUrl());
        return base.getScheme() + "://" + base.getRawAuthority();
    }

    private static JsonNode send(String method, String path, Map<String, Object> body, int expected)
            throws Exception {
        HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", token.bearer())
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode(), method + " " + path + ": " + response.body());
        return JSON.readTree(response.body());
    }

    /** Uploads the clip under {@code name} through the API's multipart route; its media id. */
    private static String upload(String name, String directoryId) throws Exception {
        return upload(handle, name, "video/webm", clip, directoryId);
    }

    /** Uploads {@code bytes} as {@code name} of {@code type} to {@code weblog}; its media id. */
    private static String upload(String weblog, String name, String type, byte[] bytes, String directoryId)
            throws Exception {
        String boundary = "----videoaudioit" + System.nanoTime();
        StringBuilder fields = new StringBuilder();
        if (directoryId != null) {
            fields.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"directoryId\"\r\n\r\n")
                    .append(directoryId).append("\r\n");
        }
        byte[] head = (fields + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + name + "\"\r\nContent-Type: " + type + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[head.length + bytes.length + tail.length];
        System.arraycopy(head, 0, body, 0, head.length);
        System.arraycopy(bytes, 0, body, head.length, bytes.length);
        System.arraycopy(tail, 0, body, head.length + bytes.length, tail.length);
        HttpResponse<String> response = CLIENT.send(
                HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/weblogs/" + weblog + "/media"))
                        .timeout(Duration.ofSeconds(30))
                        .header("Authorization", token.bearer())
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode(), "upload: " + response.body());
        JsonNode file = JSON.readTree(response.body()).path("results").path(0).path("file");
        assertEquals(type, file.path("contentType").asString(null), response.body());
        String id = file.path("id").asString(null);
        assertNotNull(id, "the upload answers the new file's id: " + response.body());
        return id;
    }

    /** A small PNG, for a poster. */
    private static byte[] png() throws IOException {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(160, 90,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        try {
            g.setColor(new java.awt.Color(40, 90, 140));
            g.fillRect(0, 0, 160, 90);
        } finally {
            g.dispose();
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static Path resource(String name) throws URISyntaxException, IOException {
        URL url = VideoAudioIT.class.getResource(name);
        assertNotNull(url, name + " must be on the it-selenium test classpath");
        return Paths.get(url.toURI());
    }
}
