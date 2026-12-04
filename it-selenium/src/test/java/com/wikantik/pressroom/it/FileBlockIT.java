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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import com.codeborne.selenide.SelenideElement;
import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.ResourceLocks;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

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
 * Sites phase 4 in a browser: a PDF uploaded to the shared weblog, a {@code [file]} block inserted
 * through its Insert form (the form's media field opens the chooser, which offers documents, not
 * only images), the entry saved, and the preview showing the download card, not shortcode text.
 *
 * <p>Uploads into the shared weblog's default directory, so it carries the two locks
 * {@code EditorUploadIT} does: {@code SHARED_MEDIA} for writing, {@code GLOBAL_CONFIG} for reading
 * (it needs {@code uploads.enabled} to stay true while it runs).
 */
@ResourceLocks({
        @ResourceLock(PressroomIT.SHARED_MEDIA),
        @ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
})
class FileBlockIT extends PressroomIT {

    /** The push is debounced and then round-trips to the server. */
    private static final Duration RENDER = Duration.ofSeconds(10);
    private static final String DIALOGS = "[role='dialog']";

    @TempDir
    Path tempDir;

    @Test
    void aFileInsertedThroughItsFormRendersAsACardInThePreview() throws IOException {
        String name = "file-block-" + Long.toString(System.nanoTime(), 36) + ".pdf";
        loginAsAdmin();
        try {
            enableUploads();
            upload(pdf(name));

            openPath(AdminApp.newEntry(WEBLOG_HANDLE));
            AdminApp.awaitEditor();
            $(Editor.ROOT).should(exist);
            Editor.choosePreview(Editor.PREVIEW_OFF);
            AdminApp.titleField().setValue("A document through its form " + Long.toString(System.nanoTime(), 36));
            Editor.setText("");

            $("#shortcodeInsertButton").shouldBe(visible).click();
            $("#shortcodeInsertMenu .shortcode-card[data-shortcode='file']").shouldBe(visible).click();
            SelenideElement form = $$(DIALOGS).shouldHave(size(1)).first();
            form.$(By.xpath(".//button[normalize-space()='Choose…']")).shouldBe(visible).click();
            $$(DIALOGS).shouldHave(size(2));
            $(".mediaObject[aria-label='" + name + "']").shouldBe(visible).click();
            $$(DIALOGS).shouldHave(size(1));
            titleField(form).setValue("Our guide");
            form.$(".modal-footer .btn-primary").shouldBe(visible).click();
            $$(DIALOGS).shouldHave(size(0));

            String written = Editor.getText();
            assertTrue(written.matches("\\[file id=\"[^\"]+\" title=\"Our guide\"\\]"), written);

            AdminApp.saveDraftButton().click();
            AdminApp.awaitSavedBanner();

            Editor.choosePreview(Editor.PREVIEW_FULL);
            switchTo().frame($(Editor.PREVIEW_FRAME).shouldBe(visible));
            try {
                $("#previewArticle .pb-file.pb-file-pdf .pb-file-title a").shouldHave(text("Our guide"), RENDER);
                $("#previewArticle .pb-file .pb-file-type").shouldHave(text("PDF"));
                $("#previewArticle .pb-file .pb-file-thumb .pb-icon").should(exist);
                String article = $("#previewArticle").getText();
                assertFalse(article.contains("[file"), "the preview shows shortcode text:\n" + article);
            } finally {
                switchTo().defaultContent();
            }
        } finally {
            // the mode is remembered in localStorage, and classes share a browser
            Editor.choosePreview(Editor.PREVIEW_OFF);
            logout();
        }
    }

    /** A small file a reader takes for a PDF; the name is unique, so the chooser tile is this run's. */
    private File pdf(String name) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, "%PDF-1.4\n% a page of nothing\n%%EOF\n", StandardCharsets.US_ASCII);
        return file.toFile();
    }

    private void upload(File file) {
        openPath(PagesMediaApp.mediaUpload(WEBLOG_HANDLE));
        $("#uploadedFiles").should(exist).uploadFile(file);
        $("#uploadButton").click();
        // only the success page offers the next step; a refusal shows the form again
        $("#createPostButton").should(exist);
    }

    /** File uploads are off by default; switched on through the admin screen, as EditorUploadIT does. */
    private void enableUploads() {
        openGlobalConfig();
        WebElement checkbox = $("input[name='uploads.enabled']").should(exist).toWebElement();
        if (!checkbox.isSelected()) {
            checkbox.click();
        }
        clickAndAwaitSavedMessage($("#saveButton"));
    }

    /** The block form's title field, by its visible label. */
    private static SelenideElement titleField(SelenideElement dialog) {
        String id = dialog.$(By.xpath(".//label[normalize-space()='Title']")).shouldBe(visible).getAttribute("for");
        return dialog.$(By.id(id)).shouldBe(visible);
    }
}
