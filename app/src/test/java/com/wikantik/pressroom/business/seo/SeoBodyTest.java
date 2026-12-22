package com.wikantik.pressroom.business.seo;

import java.util.List;
import java.util.Map;
import java.util.Set;
import com.wikantik.pressroom.business.MarkdownRenderer;
import com.wikantik.pressroom.business.seo.EntrySeoChecks.Finding;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The body checks of spec 2026-10-24 section 6 (acceptance criterion 7),
 * over Markdown rendered and sanitized the way an entry's body is, so the
 * heading ids are the ones {@code HeadingAnchorExtension} really writes.
 */
class SeoBodyTest {

    private static final String RELATIVE = "/coast/entry/";
    private static final String ABSOLUTE = "https://blog.example.com/coast/entry/";
    private static final Set<String> OWN_HOSTS = Set.of("blog.example.com", "coast.example.org");

    private static final SeoBody.Site SITE = new SeoBody.Site(List.of(RELATIVE, ABSOLUTE), Set.of("ferry"),
            Map.of("https://blog.example.com/coast/mediaresource/m1",
                    new SeoBody.Media("m1", "IMG_2034-sunset.jpg", false)), OWN_HOSTS);

    private static final String CLEAN = """
            Opening paragraph.

            ## Route

            See [the route](#route), [the ferry](/coast/entry/ferry) and
            [the ferry again](https://blog.example.com/coast/entry/ferry?utm_source=x#times).
            Elsewhere: [another blog](https://elsewhere.example/entry/nope), [top](#top), [here](#).

            ![A ferry leaving at dawn](https://blog.example.com/static/ferry.jpg)

            <img src="/static/rule.png" alt="">

            ### Times

            ## Fares
            """;

    private static String render(String markdown) {
        return HTMLSanitizer.sanitize(MarkdownRenderer.render(markdown));
    }

    private static List<Finding> findings(String markdown) {
        return SeoBody.of(render(markdown)).findings(SITE);
    }

    private static List<String> codes(List<Finding> findings) {
        return findings.stream().map(Finding::code).toList();
    }

    private static Finding only(List<Finding> findings, String code) {
        List<Finding> matching = findings.stream().filter(f -> f.code().equals(code)).toList();
        assertEquals(1, matching.size(), code + " in " + findings);
        return matching.get(0);
    }

    @Test
    void aCleanBodyHasNoFindings() {
        assertEquals(List.of(), findings(CLEAN));
    }

    @Test
    void anEmptyOrMissingBodyHasNoFindings() {
        assertEquals(List.of(), SeoBody.of("").findings(SITE));
        assertEquals(List.of(), SeoBody.of(null).findings(SITE));
    }

    @Test
    void anH1InTheBodyIsAWarningNamingIt() {
        Finding found = only(findings("# Welcome aboard\n\nText.\n"), "body_h1");

        assertEquals(EntrySeoChecks.Severity.WARNING, found.severity());
        assertTrue(found.message().contains("Welcome aboard"), found.message());
        assertNull(found.value());
        assertNull(found.limit());
    }

    @Test
    void aHeadingTwoLevelsBelowThePreviousIsASkipAtInfo() {
        Finding found = only(findings("## Route\n\n#### Detail\n"), "heading_skip");

        assertEquals(EntrySeoChecks.Severity.INFO, found.severity());
        assertTrue(found.message().contains("Route") && found.message().contains("Detail"), found.message());
    }

    /** The theme prints the entry title as the h1, so a body opening at h3 skips h2. */
    @Test
    void aBodyWhoseFirstHeadingIsAnH3SkipsALevelBelowTheTitle() {
        assertEquals(List.of("heading_skip"), codes(findings("### Detail\n")));
    }

    @Test
    void goingBackUpAnyNumberOfLevelsIsNoSkip() {
        assertEquals(List.of(), codes(findings("## A\n\n### B\n\n#### C\n\n## D\n")));
    }

    @Test
    void anImageWithNoAltAttributeIsMissingAlt() {
        Finding found = only(findings("<img src=\"https://images.example/a.png\">\n"), "image_alt_missing");

        assertEquals(EntrySeoChecks.Severity.WARNING, found.severity());
        assertTrue(found.message().contains("https://images.example/a.png"), found.message());
    }

    @Test
    void anImageWhoseAltIsItsFileNameIsMissingAlt() {
        assertEquals(List.of("image_alt_missing"),
                codes(findings("![IMG_2034.jpg](/photos/IMG_2034.jpg)\n")));
    }

    /**
     * The [image] shortcode, with no alt text and no caption, falls back to
     * the media file's name read as words; its src carries only the id, so
     * the name comes from the site.
     */
    @Test
    void aMediaFileWhoseAltIsItsFileNameAsWordsIsMissingAlt() {
        String html = "<figure><img src=\"https://blog.example.com/coast/mediaresource/m1?w=640\""
                + " alt=\"IMG 2034 sunset\"></figure>";
        SeoBody.Site site = new SeoBody.Site(List.of(), Set.of(),
                Map.of("https://blog.example.com/coast/mediaresource/m1?w=640",
                        new SeoBody.Media("m1", "IMG_2034-sunset.jpg", false)), OWN_HOSTS);

        assertEquals(List.of("image_alt_missing"), codes(SeoBody.of(html).findings(site)));
    }

    @Test
    void severalImagesMissingAltAreOneFindingNamingEach() {
        Finding found = only(findings("<img src=\"/a.png\"> <img src=\"/b.png\">\n"), "image_alt_missing");

        assertTrue(found.message().startsWith("2 images"), found.message());
        assertTrue(found.message().contains("/a.png") && found.message().contains("/b.png"), found.message());
    }

    @Test
    void aFragmentLinkToNoIdInTheBodyIsBroken() {
        Finding found = only(findings("## Route\n\nSee [fares](#fares).\n"), "fragment_link_broken");

        assertEquals(EntrySeoChecks.Severity.WARNING, found.severity());
        assertTrue(found.message().contains("#fares"), found.message());
    }

    @Test
    void aFragmentLinkMatchesAnIdOnAnyElementEvenPercentEncoded() {
        assertEquals(List.of(), codes(findings("<span id=\"café\">x</span> [here](#caf%C3%A9)\n")));
    }

    @Test
    void aLinkToAnUnpublishedEntryOfThisWeblogIsBrokenRelativeOrAbsolute() {
        Finding relative = only(findings("[draft](/coast/entry/draft-post)\n"), "entry_link_broken");
        assertEquals(EntrySeoChecks.Severity.WARNING, relative.severity());
        assertTrue(relative.message().contains("/coast/entry/draft-post"), relative.message());

        assertEquals(List.of("entry_link_broken"),
                codes(findings("[gone](https://blog.example.com/coast/entry/gone/)\n")));
    }

    @Test
    void entryAnchorsAreThoseOfLinksToThisWeblogsEntries() {
        SeoBody body = SeoBody.of(render(CLEAN + "\n[d](/coast/entry/draft%20post)\n"));

        assertEquals(Set.of("ferry", "draft post"), body.entryAnchors(List.of(RELATIVE, ABSOLUTE)));
    }

    @Test
    void imageSourcesAreEveryImgSrcInOrder() {
        SeoBody body = SeoBody.of("<img src=\"/a.png\" alt=\"a\"><p><img src=\"/b.png\"></p>");

        assertEquals(List.of("/a.png", "/b.png"), body.imageSources());
    }

    // ---- the featured image again, and media placed as a plain <img> ------

    private static final String PHOTO = "https://blog.example.com/coast/mediaresource/p1";

    /** p1, 1376 pixels wide, with resized copies. */
    private static SeoBody.Site photoSite() {
        return new SeoBody.Site(List.of(), Set.of(), Map.of(PHOTO, new SeoBody.Media("p1", "harbour.jpg", true)),
                OWN_HOSTS);
    }

    /**
     * Spec 2026-11-07 (pictures by default), criterion 13: the featured image
     * in the body is no finding. It used to be featured_image_repeated, since
     * travel and portfolio printed it above the entry as well; they now leave
     * out the hero when the text shows it, and the first picture is the
     * featured image by default, so the body showing it is the usual case.
     */
    @Test
    void theFeaturedImageInTheBodyIsNoFinding() {
        String html = "<figure><img src=\"" + PHOTO + "\" srcset=\"" + PHOTO + "?w=480 480w\" "
                + "alt=\"The harbour\"></figure>";

        assertEquals(List.of(), SeoBody.of(html).findings(photoSite()));
    }

    /**
     * A plain img of a file with resized copies loads the full-size file;
     * [image] and [gallery] always write a srcset for such a file, so its
     * absence means the markup was written by hand.
     */
    @Test
    void aMediaImageWithResizedCopiesButNoSrcsetIsAWarningNamingTheShortcode() {
        String html = "<p><img src=\"" + PHOTO + "\" alt=\"The harbour\"></p>";

        Finding found = only(SeoBody.of(html).findings(photoSite()), "image_not_responsive");

        assertEquals(EntrySeoChecks.Severity.WARNING, found.severity());
        assertTrue(found.message().contains("[image id=p1]"), found.message());
    }

    @Test
    void aMediaImageWithASrcsetIsResponsive() {
        String html = "<picture><img src=\"" + PHOTO + "\" srcset=\"" + PHOTO + "?w=480 480w, " + PHOTO
                + " 1376w\" alt=\"The harbour\"></picture>";

        assertEquals(List.of(), SeoBody.of(html).findings(photoSite()));
    }

    /** No resized copies (a gif, a small or a pre-ladder upload): a plain img is all there is. */
    @Test
    void aMediaImageWithoutResizedCopiesNeedsNoSrcset() {
        SeoBody.Site site = new SeoBody.Site(List.of(), Set.of(),
                Map.of(PHOTO, new SeoBody.Media("p1", "harbour.gif", false)), OWN_HOSTS);

        assertEquals(List.of(), SeoBody.of("<img src=\"" + PHOTO + "\" alt=\"The harbour\">").findings(site));
    }

    /** An image from another site is not this weblog's to resize; it is hot-linked, and only that. */
    @Test
    void anImageFromElsewhereIsNotJudgedResponsive() {
        assertEquals(List.of("image_hotlinked"), codes(findings("![A ferry](https://images.example/ferry.jpg)\n")));
    }

    /** An img already pointing at a resized copy (?w=) downloads that copy, not the full-size file. */
    @Test
    void aMediaImageAlreadyAtAResizedCopyIsNotJudgedFullSize() {
        String copy = PHOTO + "?w=960";
        SeoBody.Site site = new SeoBody.Site(List.of(), Set.of(),
                Map.of(copy, new SeoBody.Media("p1", "harbour.jpg", true)), OWN_HOSTS);

        assertEquals(List.of(), SeoBody.of("<img src=\"" + copy + "\" alt=\"The harbour\">").findings(site));
    }

    // ---- images hot-linked from another site (spec 2026-11-12, section D) ------

    /**
     * Criterion 14: one warning for the entry, naming each other host once
     * and counting the images, however they were written: Markdown, a raw
     * img, protocol-relative. It names the fix.
     */
    @Test
    void imagesOnOtherHostsAreOneWarningNamingTheHostsAndTheCount() {
        Finding found = only(findings("""
                ![A map](https://raw.githubusercontent.com/someone/repo/main/map.png)

                <img src="https://RAW.githubusercontent.com/someone/repo/main/chart.png" alt="A chart">

                <img src="//i.imgur.example/abc.jpg" alt="A view">

                ![Ours](/coast/mediaresource/m1)
                """), "image_hotlinked");

        assertEquals(EntrySeoChecks.Severity.WARNING, found.severity());
        assertTrue(found.message().startsWith("3 images are loaded from other sites"), found.message());
        assertTrue(found.message().contains("raw.githubusercontent.com, i.imgur.example"), found.message());
        assertFalse(found.message().contains("RAW."), found.message());
        assertTrue(found.message().contains("importExternalImages") && found.message().contains("media/imports"),
                found.message());
        assertNull(found.value());
        assertNull(found.limit());
    }

    @Test
    void oneHotLinkedImageIsCountedInTheSingular() {
        Finding found = only(findings("![A map](http://elsewhere.example/map.png)\n"), "image_hotlinked");

        assertTrue(found.message().startsWith("1 image is loaded from another site (elsewhere.example)"),
                found.message());
    }

    /**
     * Criterion 15: a relative url, a data: URI and this site's own urls
     * (the site's host or the weblog's own, in any case, with a port) are
     * not hot-links.
     */
    @Test
    void relativeDataAndOwnHostImagesAreNotHotLinked() {
        String html = "<img src=\"/coast/mediaresource/m9\" alt=\"Picture a\">"
                + "<img src=\"photos/b.png\" alt=\"Picture b\">"
                + "<img src=\"data:image/png;base64,iVBORw0KGgo=\" alt=\"Picture c\">"
                + "<img src=\"https://blog.example.com/coast/mediaresource/m9\" alt=\"Picture d\">"
                + "<img src=\"HTTPS://Blog.Example.COM:8443/x.png\" alt=\"Picture e\">"
                + "<img src=\"//coast.example.org/x.png\" alt=\"Picture f\">"
                + "<img src=\"https://coast.example.org./x.png\" alt=\"Picture g\">"
                + "<img alt=\"no src\">";

        assertEquals(List.of(), SeoBody.of(html).findings(SITE));
    }

    /** A host that merely contains, starts or ends with one of ours is another site. */
    @Test
    void aHostThatOnlyLooksLikeOursIsHotLinked() {
        String html = "<img src=\"https://blog.example.com.evil.example/a.png\" alt=\"Picture a\">"
                + "<img src=\"https://evil-blog.example.com/b.png\" alt=\"Picture b\">"
                + "<img src=\"https://blog.example.com@evil.example/c.png\" alt=\"Picture c\">"
                + "<img src=\"https://evil.example\\@blog.example.com/d.png\" alt=\"Picture d\">";

        Finding found = only(SeoBody.of(html).findings(SITE), "image_hotlinked");

        assertTrue(found.message().startsWith("4 images are loaded from other sites"), found.message());
        assertTrue(found.message().contains("blog.example.com.evil.example, evil-blog.example.com, evil.example"),
                found.message());
    }

    /**
     * A url whose host cannot be read is skipped, never thrown out of the
     * checks, and the images around it are still judged; a space in the
     * path does not hide the host.
     */
    @Test
    void anUnreadableUrlIsSkippedAndTheOthersStillCount() {
        String html = "<img src=\"https://[not a host/a.png\" alt=\"Picture a\">"
                + "<img src=\"http:///b.png\" alt=\"Picture b\">"
                + "<img src=\"https://\" alt=\"Picture c\">"
                + "<img src=\"https://elsewhere.example/my photo.png\" alt=\"Picture d\">";

        Finding found = only(SeoBody.of(html).findings(SITE), "image_hotlinked");

        assertTrue(found.message().startsWith("1 image is loaded from another site (elsewhere.example)"),
                found.message());
    }

    /** The count is of images, as the reader's browser fetches them; the hosts are distinct. */
    @Test
    void theSameImageTwiceIsCountedTwiceAndItsHostNamedOnce() {
        String html = "<img src=\"https://elsewhere.example/a.png\" alt=\"Picture a\">"
                + "<img src=\"https://elsewhere.example/a.png\" alt=\"Picture a\">";

        Finding found = only(SeoBody.of(html).findings(SITE), "image_hotlinked");

        assertTrue(found.message().startsWith("2 images are loaded from another site (elsewhere.example)"),
                found.message());
    }

    // ---- several of a kind: one finding, counted in the plural, naming each

    @Test
    void twoH1sAreOneWarningCountingAndNamingBoth() {
        Finding found = only(findings("# Welcome\n\nText.\n\n# Again\n"), "body_h1");

        assertTrue(found.message().startsWith("The body has 2 h1 headings"), found.message());
        assertTrue(found.message().contains("Welcome") && found.message().contains("Again"), found.message());
    }

    @Test
    void twoSkipsAreOneInfoCountingAndNamingBoth() {
        Finding found = only(findings("#### Deep\n\n## Up\n\n#### Deep again\n"), "heading_skip");

        assertTrue(found.message().startsWith("2 headings skip a level"), found.message());
        assertTrue(found.message().contains("Deep again"), found.message());
    }

    @Test
    void twoBrokenFragmentLinksAreOneWarningInThePlural() {
        Finding found = only(findings("## Route\n\nSee [fares](#fares) and [times](#times).\n"),
                "fragment_link_broken");

        assertTrue(found.message().startsWith("2 links point"), found.message());
        assertTrue(found.message().contains("#fares") && found.message().contains("#times"), found.message());
    }

    /** The same hand-written img twice is one placement; two distinct ones are counted as two. */
    @Test
    void imagesNotResponsiveAreCountedByDistinctPlacement() {
        String twice = "<p><img src=\"" + PHOTO + "\" alt=\"The harbour\"></p>"
                + "<p><img src=\"" + PHOTO + "\" alt=\"The harbour\"></p>";
        Finding one = only(SeoBody.of(twice).findings(photoSite()), "image_not_responsive");
        assertTrue(one.message().startsWith("1 image of this weblog is"), one.message());

        String other = "https://blog.example.com/coast/mediaresource/p2";
        SeoBody.Site site = new SeoBody.Site(List.of(), Set.of(), Map.of(
                PHOTO, new SeoBody.Media("p1", "harbour.jpg", true),
                other, new SeoBody.Media("p2", "pier.jpg", true)), OWN_HOSTS);
        String both = "<p><img src=\"" + PHOTO + "\" alt=\"The harbour\"></p>"
                + "<p><img src=\"" + other + "\" alt=\"The pier\"></p>";
        Finding two = only(SeoBody.of(both).findings(site), "image_not_responsive");
        assertTrue(two.message().startsWith("2 images of this weblog are"), two.message());
        assertTrue(two.message().contains("[image id=p1]") && two.message().contains("[image id=p2]"),
                two.message());
    }
}
