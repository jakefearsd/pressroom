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
 * The labels the editor's live preview and the page editor's rail added (rich editor, stage 1) are translated in
 * every bundle, not left as the English text beside translated neighbours.
 */
class EditorPreviewMessagesTranslatedTest {

    private static final List<String> LOCALES = List.of("de", "es", "fr", "ja", "ko", "ru", "zh_CN");

    private static final List<String> KEYS = List.of(
            "editor.preview", "editor.preview.off", "editor.preview.side", "editor.preview.full",
            "editor.preview.width", "editor.preview.width.fit", "editor.preview.width.phone", "editor.preview.width.desktop",
            "editor.insert.group.blocks", "editor.insert.group.content",
            "pageEdit.viewPage", "pageEdit.nav.menuDecides", "pageEdit.nav.menuLink");

    /** Where the language's own word is the English one. */
    private static final Map<String, Set<String>> SAME_WORD = Map.of("de", Set.of("editor.preview.width.desktop"));

    private static Properties load(String suffix) throws IOException {
        Properties props = new Properties();
        try (InputStream in = EditorPreviewMessagesTranslatedTest.class
                .getResourceAsStream("/ApplicationResources" + suffix + ".properties")) {
            assertTrue(in != null, "bundle not found: " + suffix);
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        }
        return props;
    }

    @Test
    void everyPreviewAndPageRailLabelIsTranslatedInEveryLocale() throws IOException {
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
