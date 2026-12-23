package com.wikantik.pressroom.business.newsletter;

import org.owasp.html.AttributePolicy;
import org.owasp.html.ElementPolicy;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

/**
 * An entry's rendered HTML, made fit for an email: addresses absolute, tables and images carrying their own
 * style (a mail program has no theme), and what only the site's scripts bring to life left out. It narrows what
 * {@code HTMLSanitizer} already let through; it is not the content boundary.
 */
final class EmailHtml {

    private static final String TABLE_STYLE = "border-collapse:collapse;width:100%;font-size:13px;line-height:1.4";
    private static final String CELL_STYLE = "border:1px solid #ddd;padding:4px 6px";
    private static final String IMAGE_STYLE = "max-width:100%;height:auto";
    private static final String STYLE = "style";

    private static final Pattern SCHEME = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]*:");
    /** ASCII that may not stand in an address, a percent sign that starts no escape included. */
    private static final Pattern ILLEGAL = Pattern.compile("[\\x00-\\x20\"<>\\\\^`{|}]|%(?![0-9a-fA-F]{2})");

    private static final PolicyFactory STRUCTURE = new HtmlPolicyBuilder()
            .allowElements("p", "div", "span", "br", "hr", "h1", "h2", "h3", "h4", "h5", "h6",
                    "ul", "ol", "li", "dl", "dt", "dd", "blockquote", "pre", "code", "kbd", "samp", "var",
                    "b", "i", "em", "strong", "s", "strike", "del", "ins", "sub", "sup", "small", "big", "mark",
                    "abbr", "cite", "q", "thead", "tbody", "tfoot", "caption", "tr", "figure", "figcaption")
            .allowElements(styled(TABLE_STYLE), "table")
            .allowElements(styled(CELL_STYLE), "th", "td")
            .allowAttributes("colspan", "rowspan", "align", "valign").onElements("td", "th")
            .allowAttributes("lang", "dir", "title").globally()
            .allowStyling()
            .toFactory();

    private EmailHtml() {
    }

    /**
     * @param html      the entry as {@code EntryRenderer} renders it; null gives an empty string
     * @param permalink the post's absolute address, which relative ones are read against
     */
    static String of(String html, String permalink) {
        if (html == null) {
            return "";
        }
        URI base = URI.create(permalink);
        AttributePolicy absolute = (element, attribute, value) -> absolute(base, value);
        PolicyFactory addresses = new HtmlPolicyBuilder()
                .allowUrlProtocols("http", "https", "mailto")
                .allowElements("a")
                .allowAttributes("href").matching(absolute).onElements("a")
                .allowElements((element, attributes) ->
                        attributes.contains("src") ? withStyle(element, attributes, IMAGE_STYLE) : null, "img")
                .allowAttributes("src").matching(absolute).onElements("img")
                .allowAttributes("alt").onElements("img")
                .toFactory();
        return withoutTemplates(STRUCTURE.and(addresses).sanitize(html));
    }

    /**
     * listmonk runs the body through a template engine, where a pair of braces starts an action. An author's
     * braces are text: written as character references, which every mail program shows as braces.
     */
    static String withoutTemplates(String html) {
        return html.replace("{{", "&#123;&#123;");
    }

    /**
     * {@code value} against {@code base}, as a browser reads it: characters {@link URI} refuses are encoded, and a
     * bare query keeps the page it is on. Null, which drops the attribute, when it is still not an address.
     */
    private static String absolute(URI base, String value) {
        String address = ILLEGAL.matcher(value.strip())
                .replaceAll(m -> "%%%02X".formatted((int) m.group().charAt(0)));
        if (SCHEME.matcher(address).lookingAt()) {
            return address;
        }
        try {
            return base.resolve(address.startsWith("?") ? base.getRawPath() + address : address).toString();
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    private static ElementPolicy styled(String style) {
        return (element, attributes) -> withStyle(element, attributes, style);
    }

    /** Puts {@code style} before the element's own, so that what the author chose still wins. */
    private static String withStyle(String element, List<String> attributes, String style) {
        for (int i = 0; i < attributes.size(); i += 2) {
            if (STYLE.equals(attributes.get(i))) {
                attributes.set(i + 1, style + ";" + attributes.get(i + 1));
                return element;
            }
        }
        attributes.add(STYLE);
        attributes.add(style);
        return element;
    }
}
