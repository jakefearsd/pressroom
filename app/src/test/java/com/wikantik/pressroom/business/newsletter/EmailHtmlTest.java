package com.wikantik.pressroom.business.newsletter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An entry's rendered HTML as a mail program needs it: nothing in the message can lean on the site. */
class EmailHtmlTest {

    private static final String POST = "https://blog.test/market/entry/week-51";

    private static String email(String html) {
        return EmailHtml.of(html, POST);
    }

    @Test
    void linksAndImagesBecomeAbsolute() {
        String html = email("<p><a href=\"/market/entry/week-50\">last</a> <a href=\"#tables\">below</a>"
                + " <a href=\"https://e.org/x\">out</a></p><img src=\"/market/mediaresource/a1?w=800\" alt=\"Chart\">");

        assertTrue(html.contains("href=\"https://blog.test/market/entry/week-50\""), html);
        assertTrue(html.contains("href=\"https://blog.test/market/entry/week-51#tables\""), html);
        assertTrue(html.contains("href=\"https://e.org/x\""), html);
        assertTrue(html.contains("src=\"https://blog.test/market/mediaresource/a1?w&#61;800\""), html);
        assertTrue(html.contains("alt=\"Chart\""), html);
    }

    @Test
    void anAddressThatCannotBeReadIsDroppedAndItsTextKept() {
        String html = email("<p><a href=\"//[x\">words</a><img src=\"//[x\" alt=\"gone\"></p>");

        assertTrue(html.contains("words"), html);
        assertFalse(html.contains("href"), html);
        assertFalse(html.contains("<img"), html);
    }

    /** Characters every browser accepts in an address, though the standard does not. */
    @Test
    void anAddressABrowserWouldFollowIsKept() {
        for (String[] pair : new String[][] {
                {"/a b|c", "https://blog.test/a%20b%7Cc"},
                {"https://e.test/chart?s=a|b", "https://e.test/chart?s&#61;a%7Cb"},
                {"https://e.test/?q=100%", "https://e.test/?q&#61;100%25"},
                {"https://e.test/a%20b", "https://e.test/a%20b"},
                {"?page=2", "https://blog.test/market/entry/week-51?page&#61;2"},
                {"mailto:me@e.test", "mailto:me&#64;e.test"}}) {
            String html = email("<p><a href=\"" + pair[0] + "\">words</a></p>");
            assertTrue(html.contains("href=\"" + pair[1] + "\""), html);
        }
    }

    @Test
    void tablesAndImagesCarryTheirOwnStyle() {
        String html = email("<table class=\"t\"><thead><tr><th align=\"left\">Index</th></tr></thead>"
                + "<tbody><tr><td align=\"center\" style=\"color:red\">1</td></tr></tbody></table>"
                + "<img src=\"/i.png\" width=\"1600\" height=\"900\" srcset=\"/i.png 2x\">");

        assertTrue(html.contains("border-collapse"), html);
        assertTrue(html.matches("(?s).*<th align=\"left\" style=\"[^\"]*border[^\"]*\">.*"), html);
        assertTrue(html.matches("(?s).*<td align=\"center\" style=\"[^\"]*border[^\"]*color:red[^\"]*\">.*"), html);
        assertTrue(html.contains("max-width"), html);
        assertFalse(html.contains("1600"), "a fixed width would push the message off a phone: " + html);
        assertFalse(html.contains("srcset"), html);
        assertFalse(html.contains("class="), html);
    }

    /** What only a script or a player on the site brings to life; the player's own link stays. */
    @Test
    void siteOnlyMarkupIsDropped() {
        String html = email("<div class=\"subscribe-slot\" data-list-uuid=\"u\"></div>"
                + "<video controls=\"controls\" src=\"/v.mp4\"><source src=\"/v.mp4\">"
                + "<a href=\"/v.mp4\">Download the video</a></video><script>alert(1)</script><form><input></form>");

        assertFalse(html.contains("data-"), html);
        assertFalse(html.contains("<video"), html);
        assertFalse(html.contains("<source"), html);
        assertFalse(html.contains("script"), html);
        assertFalse(html.contains("<form"), html);
        assertTrue(html.contains("href=\"https://blog.test/v.mp4\""), html);
    }

    /** listmonk runs a campaign's body through a template engine: a post's own braces must stay text. */
    @Test
    void doubleBracesAreNeverLeftForTheTemplateEngine() {
        String html = email("<p title=\"{{ .B }}\">{{ .Subscriber.Email }} and {{{ x }}}</p>"
                + "<a href=\"https://e.org/?q={{y}}\">l</a>");

        assertFalse(html.contains("{{"), html);
        assertTrue(html.contains(".Subscriber.Email"), html);
    }

    @Test
    void nothingRendersAsNothing() {
        assertEquals("", email(null));
    }
}
