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
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import com.codeborne.selenide.CollectionCondition;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Spec stage 2, criterion 10: opening a page in Rich (the default) and saving it changes nothing.
 *
 * <p>The fixture under {@code site-fixture/} is written for this repository in the shapes of two real sites (a
 * resume home with a hero, features and a long timeline; a portfolio of large cards; child pages of prose). Every
 * page is created through the API, opened in the page editor, shown to hold the cards it should, saved with
 * Ctrl+S, and read again: its {@code contentHash} and its text are exactly as they were.
 *
 * <p>The page editor sends its update on every save, dirty or not (it does not skip an unchanged form), so the
 * save here is a real request. The test still proves that and does not assume it: it waits for the "Page saved."
 * banner, which only a landed save raises, and compares the text the editor held before the save, the text the
 * API returns after it, and the text the page was created from, byte for byte.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class SiteFixtureIT extends PressroomIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private static final String FIXTURE = "/site-fixture/";

    /**
     * The cards Rich draws for each fixture file, by what the file holds: a card for each top-level block, a band
     * for each section (a band is not a card). Pinned here because the browser can only count what it has drawn.
     */
    private static final Map<String, Integer> CARDS = Map.of(
            "home.md", 3,
            "portfolio.md", 1,
            "about.md", 0,
            "notes.md", 0);

    @BeforeEach
    void logIn() {
        loginAsAdmin();
    }

    @Test
    void openingAndSavingEachPageLeavesItsContentHash() throws Exception {
        enableUploads();
        String handle = "site" + Long.toString(System.nanoTime(), 36);
        Map<String, String> ids = new HashMap<>();
        Map<String, String> created = new LinkedHashMap<>();
        JsonNode pages = JSON.readTree(fixture("pages.json"));
        try (AdminToken admin = AdminToken.mint("SiteFixtureIT", "ADMIN", null)) {
            String token = admin.raw();
            BlockScreensIT.send(token, "POST", "/api/v1/weblogs",
                    Map.of("handle", handle, "name", "Site " + handle, "theme", "site"), 201);
            String image = BlockScreensIT.upload(token, handle);
            for (JsonNode page : pages) {
                String file = page.path("file").asString();
                String text = fixture(file).replace("{IMG}", image);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("title", page.path("title").asString());
                body.put("slug", page.path("slug").asString());
                body.put("text", text);
                body.put("status", "PUBLISHED");
                if (!page.path("parent").isNull() && !page.path("parent").isMissingNode()) {
                    body.put("parent", ids.get(page.path("parent").asString()));
                }
                String id = BlockScreensIT.send(token, "POST", "/api/v1/weblogs/" + handle + "/pages", body, 201)
                        .path("id").asString(null);
                assertNotNull(id, "created " + file);
                ids.put(page.path("slug").asString(), id);
                created.put(file, text);
            }

            for (JsonNode page : pages) {
                String file = page.path("file").asString();
                String id = ids.get(page.path("slug").asString());
                String original = created.get(file);
                String url = "/api/v1/weblogs/" + handle + "/pages/" + id;

                JsonNode before = get(token, url);
                assertEquals(original, before.path("text").asString(), file + ": the API holds the text it was created from");

                openPath(PagesMediaApp.pages(handle) + "/" + id);
                PagesMediaApp.awaitPageEditor();
                $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "rich"));
                $$(Editor.CARD).shouldHave(CollectionCondition.size(CARDS.get(file)));
                assertEquals(original, Editor.getText(), file + ": the editor shows the stored text");

                // The title field is outside the editor and Ctrl+S is bound there too. The banner is not up yet.
                assertFalse($("#messages").exists() && $("#messages").has(text("Page saved")), file + ": no save yet");
                $("#page_bean_title").click();
                $("#page_bean_title").sendKeys(Keys.chord(Keys.CONTROL, "s"));
                $("#messages").shouldHave(text("Page saved"));
                BrowserHealth.current().settle();

                JsonNode after = get(token, url);
                assertEquals(before.path("contentHash").asString(), after.path("contentHash").asString(),
                        file + ": the content hash is unchanged");
                assertEquals(original, after.path("text").asString(), file + ": the API text is unchanged after the save");
                assertEquals(original, Editor.getText(), file + ": the editor text is unchanged after the save");
            }
        }
    }

    private static String fixture(String name) throws IOException {
        try (InputStream in = SiteFixtureIT.class.getResourceAsStream(FIXTURE + name)) {
            assertNotNull(in, name + " must be on the it-selenium test classpath");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonNode get(String token, String path) throws Exception {
        HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), "GET " + path + ": " + response.body());
        return JSON.readTree(response.body());
    }

    /** Uploads must be on for the pictures; the media classes switch them on the same way. */
    private void enableUploads() {
        openGlobalConfig();
        WebElement checkbox = $("input[name='uploads.enabled']").should(exist).toWebElement();
        if (!checkbox.isSelected()) {
            checkbox.click();
            clickAndAwaitSavedMessage($("#saveButton"));
        }
    }
}
