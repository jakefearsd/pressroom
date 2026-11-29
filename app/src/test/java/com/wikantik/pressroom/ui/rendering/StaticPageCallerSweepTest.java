package com.wikantik.pressroom.ui.rendering;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A template holding a page links it with {@code $url.staticPage($page)}, never with its slug
 * (spec 2026-11-28-sites-phase6-page-hierarchy, "Addresses"): only the page overload knows the
 * page's parent, so a slug link to a child page would be its old top-level address, a 301 on
 * every click. This sweeps {@code themes/} and {@code WEB-INF/velocity/} for a
 * {@code staticPage(} call whose argument is a {@code .slug} (or {@code getSlug()}).
 */
class StaticPageCallerSweepTest {

    /** {@code staticPage(} with an argument that reads a slug property, in any Velocity spelling. */
    static final Pattern SLUG_ARGUMENT =
            Pattern.compile("staticPage\\(\\s*\\$!?\\{?[\\w.]*\\.(?:slug\\b|getSlug\\(\\))");

    private static final List<Path> ROOTS = List.of(
            Path.of("src/main/webapp/themes"), Path.of("src/main/webapp/WEB-INF/velocity"));

    @Test
    void thePatternCatchesEverySpellingOfASlugArgument() {
        for (String bad : new String[] {"$url.staticPage($navPage.slug)", "$url.staticPage( $p.slug )",
                "$url.staticPage($!navPage.slug)", "$url.staticPage(${navPage.slug})",
                "$url.staticPage($model.page.getSlug())"}) {
            assertTrue(SLUG_ARGUMENT.matcher(bad).find(), bad);
        }
        for (String good : new String[] {"$url.staticPage($navPage)", "$url.staticPage($strandNav.strand)",
                "$url.staticPage($navPage.slugger)", "$url.staticPage(\"about\")"}) {
            assertFalse(SLUG_ARGUMENT.matcher(good).find(), good);
        }
    }

    @Test
    void noTemplateLinksAPageBySlug() throws IOException {
        List<String> offenders = new ArrayList<>();
        int templates = 0;
        for (Path root : ROOTS) {
            assertTrue(Files.isDirectory(root), root + " is where the templates live");
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".vm")).toList()) {
                    templates++;
                    String[] lines = Files.readString(file, StandardCharsets.UTF_8).split("\n", -1);
                    for (int i = 0; i < lines.length; i++) {
                        Matcher m = SLUG_ARGUMENT.matcher(lines[i]);
                        if (m.find()) {
                            offenders.add(file + ":" + (i + 1) + ": " + lines[i].trim());
                        }
                    }
                }
            }
        }
        assertTrue(templates > 20, "the sweep saw the templates (" + templates + ")");
        assertEquals(List.of(), offenders);
    }
}
