package com.wikantik.pressroom.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The reader's account page follows the admin conventions: labels above
 * fields, section headers in the 12px caps-label role, no obsolete table
 * attributes.
 */
class AccountJspTest {

    private static final Path ACCOUNT = Path.of("src/main/webapp/WEB-INF/jsps/core/Account.jsp");

    @Test
    void theAccountPageStacksItsLabelAndUsesTheCapsLabelHeaders() throws IOException {
        String jsp = Files.readString(ACCOUNT, StandardCharsets.UTF_8);
        assertFalse(jsp.contains("col-form-label"), "labels sit above their fields:\n" + jsp);
        assertTrue(jsp.contains("<label class=\"form-label\" for=\"screenName\">"), jsp);
        assertFalse(jsp.contains("class=\"h5\""), "section headers use the caps-label role:\n" + jsp);
        assertTrue(jsp.contains("<h2 class=\"section-head\">"), jsp);
        assertFalse(jsp.contains("width=\"100%\""), "no obsolete width attribute:\n" + jsp);
    }

    /**
     * R9: on a phone each comment stacks, so its post, date and Delete are in
     * view without scrolling sideways; and each Delete names its post (the
     * title is typed text, escaped into the message as every argument is).
     */
    @Test
    void aReadersCommentsStackOnAPhoneAndEachDeleteNamesItsPost() throws IOException {
        String jsp = Files.readString(ACCOUNT, StandardCharsets.UTF_8);
        String comments = jsp.substring(jsp.indexOf("<section id=\"comments\""));
        comments = comments.substring(0, comments.indexOf("</section>"));
        assertTrue(comments.contains("account-comments"), comments);
        assertTrue(jsp.matches("(?s).*@media \\(max-width: 575\\.98px\\) \\{[^@]*\\.account-comments td[^{]*\\{[^}]*display: block.*"),
                "the stacking rule:\n" + jsp);
        assertTrue(comments.contains("<spring:message code=\"account.comment.deleteOn\">"
                + "<spring:argument value=\"${fn:escapeXml(entryTitles[c.entry.id])}\"/>"), comments);
    }
}
