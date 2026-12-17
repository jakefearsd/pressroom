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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.Selenide;
import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.support.ui.WebDriverWait;
import tools.jackson.databind.JsonNode;

import static com.codeborne.selenide.Condition.checked;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Related blogs end to end (spec 2026-12-17-related-blogs, Done 11): an owner names another blog as related
 * in the blog settings, the Maintenance screen's "Refresh now" queues a match, and the post page gains "From
 * related blogs", whose link leads to the fitting post on the other blog.
 *
 * <p>The real path, with the real TF-IDF scorer: no pick is stored by hand. Each blog has three posts in
 * words of this run's own (a nonce suffix), so no other class's posts share them. Its first posts share a
 * subject and differ in each blog's own words, which puts their score between about 0.31 and 0.36 (the
 * reference formula, with 1 to 1,000 other posts on the site), inside the scorer's band (0.12 to 0.60);
 * the other posts share nothing across the blogs, so each first post is
 * the other's only candidate and the mutual top 3 holds. Three posts a blog also keep every shared word
 * in at most half of the posts, the scorer's upper cut, even with no other posts on the site. The match runs
 * in the background, so the test reloads the post page until the section appears, within a bound.
 *
 * <p>Other classes run beside it on the same server: the blogs and words carry the run's nonce, and the two
 * blogs are removed by handle in {@code @AfterAll}. Holds {@link PressroomIT#GLOBAL_CONFIG} for READ: it
 * creates weblogs, and the post links are built from {@code site.absoluteurl}, which VirtualHostIT writes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class RelatedBlogsIT extends PressroomIT {

    /** How long the background match and the discovery refresh after it may take to reach the page. */
    private static final Duration MATCH_TIMEOUT = Duration.ofSeconds(90);
    private static final Path SCREENS = Paths.get("target", "related-blogs");
    private static final String RELATED_LINKS = "section.entry-related-blogs a";

    private final String nonce = Long.toString(System.nanoTime(), 36);
    private final List<String> created = new ArrayList<>();

    @Test
    void aBlogNamedAsRelatedInSettingsOffersAFittingPostThatLeadsToIt() throws Exception {
        String source = "relsrc" + nonce;
        String related = "relrel" + nonce;
        String sourceName = "Woodland Notes " + nonce;
        String relatedName = "Smithy Journal " + nonce;
        String sourcePost;
        String relatedTitle;
        String relatedPost;
        try (AdminToken token = AdminToken.mint("RelatedBlogsIT " + nonce, "ADMIN")) {
            blog(token, source, sourceName);
            blog(token, related, relatedName);
            List<String> woods = words("alder", "birch", "cedar", "larch");
            List<String> smithy = words("anvil", "forge", "tongs", "bellows");
            List<String> shore = words("kelp", "tidepool");
            sourcePost = post(token, source, List.of(woods.get(0), woods.get(1), shore.get(0)), join(shore, woods))
                    .path("permalink").asString();
            post(token, source, words("heron", "alder", "birch"), join(words("heron"), woods));
            post(token, source, words("marten", "cedar", "larch"), join(words("marten"), woods));
            List<String> fitting = List.of(smithy.get(0), smithy.get(1), shore.get(0));
            relatedTitle = String.join(" ", fitting);
            relatedPost = post(token, related, fitting, join(shore, smithy)).path("permalink").asString();
            post(token, related, words("quench", "anvil", "forge"), join(words("quench"), smithy));
            post(token, related, words("rivet", "tongs", "bellows"), join(words("rivet"), smithy));
        }

        loginAsAdmin();
        // --- name the other blog in the settings: it is offered by name, and saved by handle
        openPath("/pressroom-ui/app/weblogs/" + source + "/settings");
        String box = "#weblog_bean_relatedBlogs input[value='" + related + "']";
        $(box).shouldBe(visible);
        $("label[for='weblog_bean_relatedBlogs-" + related + "']").shouldHave(exactText(relatedName));
        $(box).click();
        clickAndAwaitSavedMessage($(".settings-rail button[type='submit']"));
        $("#messages").shouldHave(text("Settings saved."));
        $(box).shouldBe(checked);
        Files.createDirectories(SCREENS);
        // For a person to look at, as BlockScreensIT leaves its pages: the field in place, under its neighbours.
        executeJavaScript("document.getElementById('weblog_bean_relatedBlogs').scrollIntoView({block: 'center'});");
        Files.write(SCREENS.resolve("settings-field.png"),
                ((TakesScreenshot) WebDriverRunner.getWebDriver()).getScreenshotAs(OutputType.BYTES));

        // --- Refresh now: the discovery refresh answers at once, the match is queued behind it
        openPath("/pressroom-ui/app/admin/maintenance");
        $(".maintenance-discovery button").shouldBe(visible).click();
        // The refresh's own outcome: "refreshed", or (no Umami in the IT stack) the random-picks state.
        $("#messages").should(exist);
        $("#errors").shouldNot(exist);
        logout();

        // --- the post gains the section once the match has run; its link leads to the fitting post
        new WebDriverWait(WebDriverRunner.getWebDriver(), MATCH_TIMEOUT, Duration.ofSeconds(2))
                .withMessage("the post page never showed From related blogs: was the match run, and did it pick?")
                .until(driver -> {
                    openUrl(sourcePost);
                    return $$(RELATED_LINKS).findBy(text(relatedTitle)).exists();
                });
        $("section.entry-related-blogs").shouldHave(text(relatedName));
        clickAndAwaitNewPage($$(RELATED_LINKS).findBy(text(relatedTitle)));
        assertEquals(relatedPost, WebDriverRunner.url(), "the link leads to the fitting post of the other blog");
        $("body").shouldHave(text(relatedTitle));
    }

    @AfterAll
    void removeTheBlogs() {
        inBrowserAfterAll(() -> {
            if (created.isEmpty()) {
                return;
            }
            loginAsAdmin();
            for (String handle : created) {
                openPath("/pressroom-ui/app/weblogs/" + handle + "/remove");
                $("button.btn-danger").should(visible).click();
                $("h2.mm_weblog_name").should(exist);
                $$("h2.mm_weblog_name .data").findBy(exactText(handle)).shouldNot(exist);
            }
            logout();
        });
    }

    // ------------------------------------------------------------ helpers

    /** Opens an absolute address (a post's permalink) and waits for the browser to finish, as openPath does. */
    private static void openUrl(String url) {
        Selenide.open(url);
        BrowserHealth.current().settle();
    }

    private void blog(AdminToken token, String handle, String name) throws Exception {
        BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs",
                Map.of("handle", handle, "name", name, "theme", "journal"), 201);
        created.add(handle);
    }

    /** Publishes a post titled with {@code title}'s words whose text is {@code text}'s words; answers its view. */
    private static JsonNode post(AdminToken token, String handle, List<String> title,
            List<String> text) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", String.join(" ", title));
        body.put("text", String.join(" ", text));
        body.put("status", "PUBLISHED");
        return BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs/" + handle + "/entries", body, 201);
    }

    /** This run's own words: each stem with the nonce, so no other class's posts contain them. */
    private List<String> words(String... stems) {
        List<String> words = new ArrayList<>();
        for (String stem : stems) {
            words.add(stem + nonce);
        }
        return words;
    }

    private static List<String> join(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }
}
