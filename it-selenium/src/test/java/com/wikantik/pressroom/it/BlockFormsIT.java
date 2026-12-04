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

import java.time.Duration;

import com.codeborne.selenide.ElementsCollection;
import com.codeborne.selenide.SelenideElement;
import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;

import static com.codeborne.selenide.CollectionCondition.size;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.switchTo;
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
