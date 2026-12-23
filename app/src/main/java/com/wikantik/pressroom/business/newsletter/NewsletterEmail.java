package com.wikantik.pressroom.business.newsletter;

import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.util.Excerpts;
import com.wikantik.pressroom.util.I18nMessages;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * One post as subscribers receive it. listmonk puts the HTML into its own page, which adds the unsubscribe link,
 * and reads every part as a template, so whatever an author typed is written so that it stays text.
 *
 * @param subject the post's title, plain
 * @param html    the body
 * @param text    the plain-text alternative: the opening, the link and the way out
 * @param replyTo where an answer goes; null leaves it to listmonk's own settings
 */
public record NewsletterEmail(String subject, String html, String text, String replyTo) {

    private static final String SMALL = "font-size:12px;line-height:1.5;color:#666";

    /** A template action that prints two braces. */
    private static final String BRACES = "{{ \"{{\" }}";

    /**
     * @param rendered  the entry as {@code EntryRenderer} renders it
     * @param permalink the post's absolute address
     * @param blogUrl   the blog's absolute address
     * @param replyTo   may be blank
     * @param address   the sender's postal address, over several lines; may be blank
     */
    static NewsletterEmail of(WeblogEntry entry, String rendered, String permalink, String blogUrl, String replyTo,
                              String address) {
        Weblog weblog = entry.getWebsite();
        I18nMessages messages = I18nMessages.getMessages(weblog.getLocaleInstance());
        String read = messages.getString("newsletter.email.readOnSite");
        String why = messages.getString("newsletter.email.why", List.of(weblog.getName()));
        String title = StringEscapeUtils.unescapeHtml4(entry.getTitle());
        String post = StringEscapeUtils.escapeHtml4(permalink);

        String html = "<p style=\"" + SMALL + "\"><a href=\"" + StringEscapeUtils.escapeHtml4(blogUrl)
                + "\" style=\"color:#666\">" + StringEscapeUtils.escapeHtml4(weblog.getName()) + "</a></p>\n"
                // the stored title is already escaped
                + "<h1 style=\"font-size:24px;line-height:1.3\"><a href=\"" + post
                + "\" style=\"color:#222;text-decoration:none\">" + entry.getTitle() + "</a></h1>\n"
                + EmailHtml.of(rendered, permalink)
                + "\n<p><a href=\"" + post + "\">" + StringEscapeUtils.escapeHtml4(read) + "</a></p>\n"
                + "<p style=\"" + SMALL + "\">" + StringEscapeUtils.escapeHtml4(why)
                + StringUtils.trimToEmpty(address).lines().map(line -> "<br>" + StringEscapeUtils.escapeHtml4(line))
                        .collect(Collectors.joining()) + "</p>";

        String opening = StringUtils.defaultString(Excerpts.opening(rendered, weblog.getLocaleInstance()));
        String text = plain(title + "\n\n" + opening + "\n\n" + read + ": " + permalink + "\n\n" + why + "\n"
                + StringUtils.trimToEmpty(address) + "\n\n")
                + plain(messages.getString("newsletter.email.unsubscribe")) + ": {{ UnsubscribeURL }}\n";

        return new NewsletterEmail(plain(title), EmailHtml.withoutTemplates(html), text,
                StringUtils.trimToNull(replyTo));
    }

    private static String plain(String text) {
        return text.replace("{{", BRACES);
    }
}
