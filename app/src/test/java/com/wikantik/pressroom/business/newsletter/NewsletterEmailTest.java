package com.wikantik.pressroom.business.newsletter;

import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a subscriber receives for one post. */
class NewsletterEmailTest {

    private static final String POST = "https://blog.test/market/entry/week-51";
    private static final String BLOG = "https://blog.test/market/";

    private final WeblogEntry entry = new WeblogEntry();

    @BeforeEach
    void setUp() {
        Weblog weblog = new Weblog();
        weblog.setName("Markets & Money");
        weblog.setLocale("en_US");
        entry.setWebsite(weblog);
        entry.setTitle("S&amp;P &lt;up&gt; 5%");
    }

    private NewsletterEmail email(String html, String replyTo, String address) {
        return NewsletterEmail.of(entry, html, POST, BLOG, replyTo, address);
    }

    @Test
    void theSubjectIsPlainTextAndTheHeadingIsEscapedOnce() {
        NewsletterEmail email = email("<p>Body</p>", null, null);

        assertEquals("S&P <up> 5%", email.subject());
        assertTrue(email.html().contains("S&amp;P &lt;up&gt; 5%</a></h1>"), email.html());
        assertTrue(email.html().contains("<p>Body</p>"), email.html());
        assertTrue(email.html().contains("href=\"" + POST + "\""), email.html());
    }

    @Test
    void theBlogsNameIsEscapedAndLinksToTheBlog() {
        String html = email("<p>Body</p>", null, null).html();

        assertTrue(html.contains("<a href=\"" + BLOG + "\""), html);
        assertTrue(html.contains("Markets &amp; Money"), html);
    }

    @Test
    void theFooterSaysWhyAndFromWhere() {
        String html = email("<p>Body</p>", null, "1 Main St\nSpringfield <IL>").html();

        assertTrue(html.contains("You get this email because you subscribed to new posts from"), html);
        assertTrue(html.contains("1 Main St<br>Springfield &lt;IL&gt;"), html);
    }

    @Test
    void theReplyAddressIsCarriedOnlyWhenThereIsOne() {
        assertEquals("me@example.org", email("", " me@example.org ", null).replyTo());
        assertNull(email("", " ", null).replyTo());
    }

    @Test
    void thePlainTextPartHasTheOpeningTheLinkAndAWayOut() {
        String text = email("<p>Stocks rose. Then they fell.</p>", null, "1 Main St").text();

        assertTrue(text.startsWith("S&P <up> 5%\n"), text);
        assertTrue(text.contains("Stocks rose. Then they fell."), text);
        assertTrue(text.contains(POST), text);
        assertTrue(text.contains("1 Main St"), text);
        assertTrue(text.contains("{{ UnsubscribeURL }}"), text);
    }

    /** Every part is a template to listmonk; only the unsubscribe address is meant to be one. */
    @Test
    void bracesTypedByAnAuthorStayTextInEveryPart() {
        entry.setTitle("Use {{ .Name }}");
        entry.getWebsite().setName("The {{blog}}");

        NewsletterEmail email = email("<p>Say {{ hello }} to everyone here today.</p>", null, "{{ secrets }}");

        assertEquals("Use {{ \"{{\" }} .Name }}", email.subject());
        assertFalse(email.html().contains("{{"), email.html());
        String text = email.text().replace("{{ \"{{\" }}", "").replace("{{ UnsubscribeURL }}", "");
        assertFalse(text.contains("{{"), text);
    }

    @Test
    void theWordsAreInTheBlogsLanguage() {
        entry.getWebsite().setLocale("de_DE");

        assertFalse(email("<p>Text</p>", null, null).html().contains("You get this email"));
    }
}
