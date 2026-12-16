package com.wikantik.pressroom.ui.controllers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Ratchet (DR-7): every runtime setting a template model or wrapper reads must
 * be a {@link SiteSettingsEffects#RENDERED_PAGE_INPUTS} entry, or a change to it
 * leaves stale cached pages. A new name goes into {@code RENDERED_PAGE_INPUTS},
 * never into the expected set here, which stays empty. {@code ConfigModel}'s own
 * unqualified {@code getProperty} calls are runtime settings; a qualified
 * {@code WebloggerConfig.getProperty} reads the startup file, which no save can
 * change, so it is not matched.
 */
class RenderedPageInputsRatchetTest {

    private static final Path MAIN = Path.of("src/main/java/com/wikantik/pressroom");
    private static final Pattern RUNTIME = Pattern.compile("WebloggerRuntimeConfig\\.get\\w*Property\\(\"([^\"]+)\"\\)");
    private static final Pattern CONFIG_MODEL = Pattern.compile("(?<![\\w.])get(?:Int|Boolean)?Property\\(\"([^\"]+)\"\\)");

    @Test
    void everyRuntimeSettingAModelOrWrapperReadsIsARenderedPageInput() throws IOException {
        Set<String> offenders = new TreeSet<>();
        for (String dir : new String[] {"ui/rendering/model", "pojos/wrapper"}) {
            try (Stream<Path> files = Files.walk(MAIN.resolve(dir))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    collect(RUNTIME, source, file, offenders);
                    if (file.getFileName().toString().equals("ConfigModel.java")) {
                        collect(CONFIG_MODEL, source, file, offenders);
                    }
                }
            }
        }
        assertEquals(Set.of(), offenders,
                "settings read by a model or wrapper but missing from RENDERED_PAGE_INPUTS (name @ file)");
    }

    private static void collect(Pattern pattern, String source, Path file, Set<String> offenders) {
        Matcher m = pattern.matcher(source);
        while (m.find()) {
            if (!SiteSettingsEffects.RENDERED_PAGE_INPUTS.contains(m.group(1))) {
                offenders.add(m.group(1) + " @ " + file.getFileName());
            }
        }
    }
}
