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
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;

import com.codeborne.selenide.ElementsCollection;
import com.codeborne.selenide.SelenideElement;
import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;

import static com.codeborne.selenide.CollectionCondition.size;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.actions;
import static com.codeborne.selenide.Selenide.open;
import static com.codeborne.selenide.Selenide.switchTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The block forms in a real browser: a section and a cards block inserted through their forms, the
 * entry saved, and the preview (the weblog's own theme, framed) showing both as blocks, not as
 * shortcode text. The vitest suite drives the forms in jsdom; this proves the Insert menu, the
 * dialogs and the server agree in a browser.
 */
class BlockFormsIT extends PressroomIT {

    /** The push is debounced and then round-trips to the server. */
    private static final Duration RENDER = Duration.ofSeconds(10);
    private static final String DIALOGS = "[role='dialog']";

    @Test
    void aSectionAndCardsInsertedThroughTheirFormsRenderInThePreview() {
        loginAsAdmin();
        try {
            openPath(AdminApp.newEntry(WEBLOG_HANDLE));
            AdminApp.awaitEditor();
            $(Editor.ROOT).should(exist);
            Editor.choosePreview(Editor.PREVIEW_OFF);
            AdminApp.titleField().setValue("Blocks through forms " + Long.toString(System.nanoTime(), 36));
            Editor.setText("");

            insert("section");
            SelenideElement section = $$(DIALOGS).shouldHave(size(1)).first();
            section.$(By.xpath(".//label[normalize-space()='Background']/following-sibling::select"))
                    .selectOptionByValue("soft");
            save(section);
            $$(DIALOGS).shouldHave(size(0));

            insert("cards");
            SelenideElement cards = $$(DIALOGS).shouldHave(size(1)).first();
            cards.$(By.xpath(".//button[normalize-space()='Add Card']")).click();
            SelenideElement card = $$(DIALOGS).shouldHave(size(2)).last();
            field(card, "Title").setValue("Gallery");
            field(card, "Text").setValue("Our *recent* work.");
            save(card);
            $$(DIALOGS).shouldHave(size(1));
            cards.$(".block-item-title").shouldHave(text("Gallery"));
            save(cards);
            $$(DIALOGS).shouldHave(size(0));

            String written = Editor.getText();
            assertTrue(written.contains("[section tone=\"soft\"]\nBlocks and text go here.\n[/section]"), written);
            assertTrue(written.contains("[cards style=\"list\"]\n[card title=\"Gallery\"]Our *recent* work.[/card]\n[/cards]"),
                    written);

            AdminApp.saveDraftButton().click();
            AdminApp.awaitSavedBanner();

            Editor.choosePreview(Editor.PREVIEW_FULL);
            switchTo().frame($(Editor.PREVIEW_FRAME).shouldBe(visible));
            try {
                $("#previewArticle .pb-section.pb-tone-soft .pb-section-inner").shouldHave(text("Blocks and text go here."), RENDER);
                $("#previewArticle .pb-cards-list .pb-card .pb-card-title").shouldHave(text("Gallery"), RENDER);
                $("#previewArticle .pb-card-body em").shouldHave(text("recent"));
                String article = $("#previewArticle").getText();
                assertFalse(article.contains("[section") || article.contains("[cards") || article.contains("[card "),
                        "the preview shows shortcode text:\n" + article);
            } finally {
                switchTo().defaultContent();
            }
        } finally {
            // the mode is remembered in localStorage, and classes share a browser
            Editor.choosePreview(Editor.PREVIEW_OFF);
            logout();
        }
    }

    /** What the page test types; checked in the test so it can say it never typed a bracket. */
    private static final String SLASH_QUERY = "/feat";

    /**
     * Acceptance criterion 9: a page of hero, features and timeline built from an empty Rich editor through Insert,
     * the slash menu and the forms, without one bracket typed, is saved as text the server renders as those blocks.
     */
    @Test
    void aPageOfHeroFeaturesAndTimelineBuiltInRichNeverTypingABracket() throws Exception {
        String handle = "richbuild" + Long.toString(System.nanoTime(), 36);
        String pageId;
        try (AdminToken token = AdminToken.mint("BlockFormsIT", "ADMIN", null)) {
            BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs",
                    Map.of("handle", handle, "name", "Site " + handle, "theme", "site"), 201);
            pageId = BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs/" + handle + "/pages",
                    Map.of("title", "Built in Rich", "slug", "built-in-rich", "text", ""), 201)
                    .path("id").asString(null);
        }
        loginAsAdmin();
        try {
            openPath(PagesMediaApp.pages(handle) + "/" + pageId);
            PagesMediaApp.awaitPageEditor();
            Editor.choosePreview(Editor.PREVIEW_OFF);
            Editor.useRich();
            $(Editor.ROOT).shouldBe(visible);
            assertFalse(SLASH_QUERY.contains("[") || SLASH_QUERY.contains("]"), "the test types no bracket");

            insert("hero");
            SelenideElement hero = $$(DIALOGS).shouldHave(size(1)).first();
            field(hero, "Text").setValue("Hello.");
            save(hero);
            $$(DIALOGS).shouldHave(size(0));
            Editor.card("hero").shouldBe(visible);

            // The hero card holds focus; a character typed on it starts a paragraph after it, and "/" opens the menu there.
            actions().sendKeys(SLASH_QUERY).perform();
            $(".cm-tooltip-autocomplete").shouldBe(visible);
            $$(".cm-tooltip-autocomplete li[role='option']").shouldHave(size(1)).first().shouldHave(text("Feature columns"));
            actions().sendKeys(Keys.ENTER).perform();
            SelenideElement features = $$(DIALOGS).shouldHave(size(1)).first();
            features.$(By.xpath(".//button[normalize-space()='Add Feature']")).click();
            SelenideElement feature = $$(DIALOGS).shouldHave(size(2)).last();
            field(feature, "Title").setValue("Design");
            save(feature);
            $$(DIALOGS).shouldHave(size(1));
            save(features);
            $$(DIALOGS).shouldHave(size(0));
            Editor.card("features").shouldBe(visible);

            insert("timeline");
            SelenideElement timeline = $$(DIALOGS).shouldHave(size(1)).first();
            timeline.$(By.xpath(".//button[normalize-space()='Add Event']")).click();
            SelenideElement event = $$(DIALOGS).shouldHave(size(2)).last();
            field(event, "Title").setValue("Role");
            save(event);
            $$(DIALOGS).shouldHave(size(1));
            save(timeline);
            $$(DIALOGS).shouldHave(size(0));
            Editor.card("timeline").shouldBe(visible);

            String written = Editor.getText();
            int h = written.indexOf("[hero");
            int f = written.indexOf("[features");
            int t = written.indexOf("[timeline");
            assertTrue(h >= 0 && h < f && f < t, written);
            assertFalse(Pattern.compile("(^|\\s)/feat").matcher(written).find(), "the slash text was removed:\n" + written);
            for (String block : new String[] {"[hero", "[features", "[timeline"}) {
                int at = written.indexOf(block);
                assertTrue(at == 0 || written.startsWith("\n\n", at - 2), block + " starts its own lines:\n" + written);
            }

            PagesMediaApp.savePage();
            String preview = $("#pageFullPreview").shouldBe(visible).getAttribute("href");
            assertTrue(preview.contains("previewPage=" + pageId), preview);
            open(preview);
            $(".pb-hero").shouldBe(visible, RENDER);
            $(".pb-features").shouldBe(visible);
            $(".pb-timeline").shouldBe(visible);
            String page = $("body").getText();
            assertFalse(page.contains("[hero") || page.contains("[features") || page.contains("[timeline"),
                    "the preview shows shortcode text:\n" + page);
            assertEquals(1, $$(".pb-hero").size());
        } finally {
            Editor.forgetWriteMode();
            logout();
        }
    }

    /**
     * The slash menu open in Rich at 1400px, for the design review: the filtered list, then the whole list, saved
     * under target/rich-editor.
     */
    @Test
    void theSlashMenuIsDrawnAsTheMockDoes() throws Exception {
        loginAsAdmin();
        try {
            openPath(AdminApp.newEntry(WEBLOG_HANDLE));
            AdminApp.awaitEditor();
            Editor.choosePreview(Editor.PREVIEW_OFF);
            Editor.useRich();
            Editor.setText("");
            Editor.withViewport(1400, 900, () -> {
                Editor.type("/");
                $(".cm-tooltip-autocomplete").shouldBe(visible);
                $$(".cm-tooltip-autocomplete completion-section").shouldHave(size(2));
                $(".cm-tooltip-autocomplete completion-section").shouldHave(text("Page blocks"));
                shot("slash-menu-all-1400.png");
                actions().sendKeys("tim").perform();
                $$(".cm-tooltip-autocomplete li[role='option']").shouldHave(size(1)).first().shouldHave(text("Timeline"));
                shot("slash-menu-1400.png");
            });
        } finally {
            Editor.forgetWriteMode();
            logout();
        }
    }

    private static void shot(String name) {
        try {
            Path dir = Path.of("target", "rich-editor");
            Files.createDirectories(dir);
            Files.write(dir.resolve(name), ((TakesScreenshot) WebDriverRunner.getWebDriver()).getScreenshotAs(OutputType.BYTES));
        } catch (IOException e) {
            throw new IllegalStateException("cannot save " + name, e);
        }
    }

    private static void insert(String block) {
        $("#shortcodeInsertButton").shouldBe(visible).click();
        $("#shortcodeInsertMenu .shortcode-card[data-shortcode='" + block + "']").shouldBe(visible).click();
    }

    private static void save(SelenideElement dialog) {
        dialog.$(".modal-footer .btn-primary").shouldBe(visible).click();
    }

    /** A text field of a block form, by its visible label. */
    private static SelenideElement field(SelenideElement dialog, String label) {
        ElementsCollection labels = dialog.$$(By.xpath(".//label[normalize-space()='" + label + "']"));
        String id = labels.first().shouldBe(visible).getAttribute("for");
        return dialog.$(By.id(id)).shouldBe(visible);
    }
}
