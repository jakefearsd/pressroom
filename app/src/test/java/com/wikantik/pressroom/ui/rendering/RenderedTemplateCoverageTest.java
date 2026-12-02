package com.wikantik.pressroom.ui.rendering;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Keeps rendering coverage from silently missing a shipped template. Velocity
 * is lenient (an unresolved reference prints as literal text), so after a
 * rename every theme and every {@code WEB-INF/velocity} template must be
 * rendered by some test that would notice. A new theme directory or a new
 * {@code .vm} fails here until it is named.
 *
 * <p>This is a characterisation test: it passes on arrival against today's
 * tree and pins the current set of themes and templates.
 *
 * <p>What this does not catch: an unresolved reference inside
 * {@code #if}/{@code #elseif} or in a macro argument renders nothing, so no
 * output-based test sees it. For Phase 1 (the Java package move) spec item 6
 * is met by this test and {@link ThemeReferenceLeakTest}.
 *
 * <p>Phase 2 adds a strict invalid-reference render pass; it now exists. The
 * engine records every reference it cannot resolve
 * ({@code InvalidReferenceRecorder}) and each rendering test named in
 * {@code RENDERED_BY} asserts the recorded set equals an expected set
 * ({@code StrictReferences}). Proven to bite: with
 * {@code $pressroomNoSuch #if($pressroomNoSuchTested)x#end} appended to
 * {@code themes/journal/weblog.vm}, {@code ThemeReferenceLeakTest} failed with
 * "unexpected (recorded, not allowed): journal:Weblog|standard: $pressroomNoSuch,
 * journal:Weblog|standard: $pressroomNoSuchTested"; the line was then reverted.
 *
 * <p>Proven to bite: with an empty {@code themes/scratch/} directory holding
 * one file, {@code everyBundledThemeIsRendered} failed (expected [frontpage,
 * journal, portfolio, travel] but was [frontpage, journal, portfolio,
 * scratch, travel]); with an empty stray {@code WEB-INF/velocity/templates/stray.vm},
 * {@code everyVelocityTemplateHasANamedRenderingTest} failed ("every .vm
 * under ... must be in RENDERED_BY"). Both files were deleted afterwards.
 */
class RenderedTemplateCoverageTest {

    private static final Path THEMES = Path.of("src/main/webapp/themes");
    private static final Path VELOCITY = Path.of("src/main/webapp/WEB-INF/velocity");

    /** Each shared template and the test class that renders it through a real servlet or VelocityRenderer. */
    private static final Map<String, Class<?>> RENDERED_BY = new TreeMap<>();

    /**
     * Shipped templates no test renders. Empty is the goal; an entry is a
     * known gap, not coverage.
     */
    private static final Set<String> KNOWN_UNRENDERED = Set.of();

    static {
        // Macro libraries (velocimacro.library.path); loaded and called by every themed page render.
        Class<?> leak = ThemeReferenceLeakTest.class;
        RENDERED_BY.put("weblog.vm", leak);
        // Library with no macro of its own to call (a comment); loaded on every engine init, so any theme render reaches it.
        RENDERED_BY.put("pressroom-custom.vm", leak);
        RENDERED_BY.put("feeds.vm", named("servlets.FeedServletRenderingTest"));
        // error-page.vm and error-parse.vm: the 500 bodies are asserted by marker comment.
        Class<?> errors = named("servlets.RenderErrorStatusTest");
        RENDERED_BY.put("templates/error-page.vm", errors);
        RENDERED_BY.put("templates/error-parse.vm", errors);
        // weblog-entries-atom.vm: GET .../entries/atom on an ordinary weblog.
        RENDERED_BY.put("templates/feeds/weblog-entries-atom.vm", named("servlets.FeedServletRenderingTest"));
        // site-entries-atom.vm: the "site atom feed" scan on the aggregated front-page weblog.
        RENDERED_BY.put("templates/feeds/site-entries-atom.vm", leak);
        // page.vm: static-page fallback of a CUSTOM theme with no templates.
        RENDERED_BY.put("templates/weblog/page.vm", FallbackPageTitleTest.class);
        // discovery.vm: the discovery front page of a site space on a theme with no discovery template (journal).
        RENDERED_BY.put("templates/weblog/discovery.vm", DiscoveryFrontPageRenderingTest.class);
        // site-styles.vm: the base stylesheet discovery.vm and site-search.vm parse; the front page renders it.
        RENDERED_BY.put("templates/weblog/site-styles.vm", DiscoveryFrontPageRenderingTest.class);
        // site-search.vm: the site's search at /search, on a site space whose theme has no site-search template.
        RENDERED_BY.put("templates/weblog/site-search.vm", named("servlets.SearchServletRenderingTest"));
        // preview.vm: the PreviewServlet shell.
        RENDERED_BY.put("templates/weblog/preview.vm", named("servlets.PreviewShellRenderingTest"));
        // previewPage.vm: the PreviewServlet page shell (?kind=page) of a theme with no _previewPage.
        RENDERED_BY.put("templates/weblog/previewPage.vm", named("servlets.PagePreviewShellRenderingTest"));
    }

    /** A package-private test class in a subpackage, named relative to this package so it survives the package move. */
    private static Class<?> named(String relativeName) {
        String className = RenderedTemplateCoverageTest.class.getPackageName() + "." + relativeName;
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("rendering test " + className + " does not exist", e);
        }
    }

    @Test
    void everyBundledThemeIsRendered() throws IOException {
        Set<String> expected = new TreeSet<>(ThemeReferenceLeakTest.CONTENT_THEMES);
        expected.add("frontpage");
        Set<String> actual = new TreeSet<>();
        try (Stream<Path> dirs = Files.list(THEMES)) {
            dirs.filter(Files::isDirectory).forEach(d -> actual.add(d.getFileName().toString()));
        }
        assertEquals(expected, actual,
                "every directory under " + THEMES + " must be rendered by ThemeReferenceLeakTest");
    }

    @Test
    void everyVelocityTemplateHasANamedRenderingTest() throws IOException {
        Set<String> actual = new TreeSet<>();
        try (Stream<Path> files = Files.walk(VELOCITY)) {
            files.filter(f -> f.toString().endsWith(".vm"))
                    .forEach(f -> actual.add(VELOCITY.relativize(f).toString().replace('\\', '/')));
        }
        Set<String> accountedFor = new TreeSet<>(RENDERED_BY.keySet());
        accountedFor.addAll(KNOWN_UNRENDERED);
        assertEquals(accountedFor, actual,
                "every .vm under " + VELOCITY + " must be in RENDERED_BY (or KNOWN_UNRENDERED)");
        List<String> both = new ArrayList<>(RENDERED_BY.keySet());
        both.retainAll(KNOWN_UNRENDERED);
        assertEquals(List.of(), both, "a template is either rendered or a known gap");
    }
}
