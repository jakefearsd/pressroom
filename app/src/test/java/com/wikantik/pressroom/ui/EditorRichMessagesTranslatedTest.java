package com.wikantik.pressroom.ui;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The labels the Rich editor's block cards added (rich editor, stage 2) are translated in every bundle, not left as
 * the English text beside translated neighbours. Later stage-2 tasks add their keys to {@link #KEYS}.
 */
class EditorRichMessagesTranslatedTest {

    private static final List<String> LOCALES = List.of("de", "es", "fr", "ja", "ko", "ru", "zh_CN");

    private static final List<String> KEYS = List.of(
            "editor.card.items", "editor.card.posts", "editor.card.pins", "editor.card.questions",
            "editor.writeMode", "editor.writeMode.rich", "editor.writeMode.source", "editor.toolbar.more",
            "editor.card.edit", "editor.card.editShort", "editor.card.moveUp", "editor.card.moveDown", "editor.card.duplicate",
            "editor.card.delete", "editor.card.more", "editor.card.editAsText", "editor.card.editAsTextShort", "editor.card.addAbove", "editor.card.addAboveShort", "editor.card.deleted", "editor.card.undo",
            "editor.card.saveRefused", "editor.card.sectionEnd");

    /** Where the language's own word is the English one. */
    private static final Map<String, Set<String>> SAME_WORD = Map.of();

    private static Properties load(String suffix) throws IOException {
        Properties props = new Properties();
        try (InputStream in = EditorRichMessagesTranslatedTest.class
                .getResourceAsStream("/ApplicationResources" + suffix + ".properties")) {
            assertTrue(in != null, "bundle not found: " + suffix);
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        }
        return props;
    }

    @Test
    void everyRichEditorLabelIsTranslatedInEveryLocale() throws IOException {
        Properties english = load("");
        Set<String> problems = new TreeSet<>();
        for (String key : KEYS) {
            if (english.getProperty(key) == null) {
                problems.add("en: " + key + " is missing");
            }
        }
        for (String locale : LOCALES) {
            Properties translated = load("_" + locale);
            for (String key : KEYS) {
                String value = translated.getProperty(key);
                if (value == null || value.isBlank()) {
                    problems.add(locale + ": " + key + " is missing");
                } else if (value.equals(english.getProperty(key))
                        && !SAME_WORD.getOrDefault(locale, Set.of()).contains(key)) {
                    problems.add(locale + ": " + key + " is still the English text");
                } else if (value.indexOf('�') >= 0 || value.indexOf('Ã') >= 0) {
                    problems.add(locale + ": " + key + " is mis-encoded: " + value);
                }
            }
        }
        assertEquals(Set.of(), problems);
    }
}
