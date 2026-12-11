package com.wikantik.pressroom.ui.controllers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The JSP pages (sign-in, password reset, installer, reader account, the site
 * directory, errors) must not be indexed. One shared place emits the meta:
 * {@code head.jsp}, which every layout includes as its head tile, with
 * {@code noindex} unless the controller sets a {@code robots} model attribute
 * ({@code SiteDirectoryController} sets {@code noindex, follow}). No unit test
 * runs Jasper, so this pins the source: the meta in {@code head.jsp}, and that
 * each page's layout includes that head and no page overrides it.
 */
class NoindexJspPagesTest {

    private static final Path TILES = Path.of("src/main/webapp/WEB-INF/jsps/tiles");

    private static final List<String> PAGES = List.of(
            ".Login", ".ForgotPassword", ".ResetPassword", ".Account", ".SiteDirectory",
            ".Bootstrap", ".CreateDatabase", ".UpgradeDatabase", ".DatabaseError");

    @Test
    void theSharedHeadEmitsNoindexUnlessTheControllerNamesAnotherPolicy() throws IOException {
        String head = Files.readString(TILES.resolve("head.jsp"), StandardCharsets.UTF_8);
        Matcher meta = Pattern.compile("<meta name=\"robots\" content=\"([^\"]*)\">").matcher(head);
        assertTrue(meta.find(), "head.jsp emits a robots meta");
        assertEquals("${fn:escapeXml(robotsPolicy)}", meta.group(1));
        assertTrue(head.contains("<c:set var=\"robotsPolicy\" value=\"${empty robots ? 'noindex' : robots}\"/>"),
                "noindex is the default");
    }

    @Test
    void everyLayoutIncludesTheSharedHead() throws IOException {
        for (String layout : List.of("tiles-simplepage.jsp", "tiles-loginpage.jsp", "tiles-installpage.jsp",
                "tiles-errorpage.jsp")) {
            String jsp = Files.readString(TILES.resolve(layout), StandardCharsets.UTF_8);
            assertTrue(jsp.contains("<jsp:include page=\"${tile_head}\""), layout + " includes its head tile");
        }
    }

    @Test
    void everyPageGetsTheSharedHead() throws IOException {
        String golden = Files.readString(Path.of(
                "src/test/resources/com/wikantik/pressroom/ui/controllers/view-definitions.golden"),
                StandardCharsets.UTF_8);
        for (String page : PAGES) {
            int from = golden.indexOf("\n" + page + " -> ");
            from = from < 0 ? golden.indexOf(page + " -> ") : from + 1;
            assertTrue(from >= 0, page + " is defined");
            int to = golden.indexOf("\n.", from + 1);
            String definition = golden.substring(from, to < 0 ? golden.length() : to);
            assertTrue(definition.contains("head = /WEB-INF/jsps/tiles/head.jsp"),
                    page + " keeps the shared head, which carries the noindex meta:\n" + definition);
        }
    }
}
