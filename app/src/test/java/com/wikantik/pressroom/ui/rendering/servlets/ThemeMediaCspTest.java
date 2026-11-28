package com.wikantik.pressroom.ui.rendering.servlets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The [video] and [audio] players load their file from the blog's own origin, and every shipped
 * policy starts from {@code default-src 'none'}, so each one must say {@code media-src 'self'}:
 * missing, the browser blocks the player with nothing in the markup to show it; widened, a post
 * could pull media from anywhere. A source scan of every template that carries a policy, the
 * shipped themes and the default weblog templates alike.
 */
class ThemeMediaCspTest {

    private static final Path THEMES = Paths.get("src/main/webapp/themes");
    private static final Path DEFAULTS = Paths.get("src/main/webapp/WEB-INF/velocity/templates/weblog");

    private static final Pattern POLICY = Pattern.compile(
            "<meta http-equiv=\"Content-Security-Policy\" content=\"([^\"]*)\"");

    /** template path to its policy, for every template that carries one */
    private static List<String[]> policies() throws IOException {
        List<String[]> found = new ArrayList<>();
        for (Path root : List.of(THEMES, DEFAULTS)) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(f -> f.toString().endsWith(".vm")).toList()) {
                    Matcher m = POLICY.matcher(Files.readString(file, StandardCharsets.UTF_8));
                    while (m.find()) {
                        found.add(new String[] {file.toString(), m.group(1)});
                    }
                }
            }
        }
        return found;
    }

    @Test
    void theScanSeesEveryShippedPolicy() throws IOException {
        assertEquals(25, policies().size(), "21 theme templates and 4 default weblog templates carry a policy");
    }

    @Test
    void everyShippedThemePolicyAllowsOwnOriginMedia() throws IOException {
        for (String[] policy : policies()) {
            assertTrue(policy[1].contains("img-src * data:; media-src 'self'; "),
                    policy[0] + " lacks media-src 'self' directly after img-src");
        }
    }

    @Test
    void noThemeAllowsMediaFromAnyOtherSource() throws IOException {
        for (String[] policy : policies()) {
            List<String> mediaDirectives = new ArrayList<>();
            for (String directive : policy[1].split(";")) {
                if (directive.trim().startsWith("media-src")) {
                    mediaDirectives.add(directive.trim());
                }
            }
            assertEquals(List.of("media-src 'self'"), mediaDirectives, policy[0]);
        }
    }

    @Test
    void changedLinesEqualMatches() throws IOException {
        int withPolicy = 0;
        int withMedia = 0;
        for (Path root : List.of(THEMES, DEFAULTS)) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(f -> f.toString().endsWith(".vm")).toList()) {
                    String source = Files.readString(file, StandardCharsets.UTF_8);
                    withPolicy += source.contains("http-equiv=\"Content-Security-Policy\"") ? 1 : 0;
                    withMedia += source.contains("media-src 'self';") ? 1 : 0;
                }
            }
        }
        assertEquals(withPolicy, withMedia, "every template with a policy names media-src, and none without");
    }
}
