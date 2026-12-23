package com.wikantik.pressroom.ui.restapi.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.business.ContentHashes;
import com.wikantik.pressroom.pojos.JsonLdType;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.business.newsletter.MailingStatus;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntryTag;
import com.wikantik.pressroom.ui.controllers.EntryFieldRules;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ColumnLimits;
import com.wikantik.pressroom.ui.restapi.FieldErrors;
import com.wikantik.pressroom.ui.restapi.Paging;
import com.wikantik.pressroom.ui.restapi.ProblemCode;

/**
 * Views of a weblog entry for the automation API, plus the two status
 * parsers every write/filter call site uses.
 */
public final class EntryDtos {

    private static final double MAX_LATITUDE = 90;
    private static final double MAX_LONGITUDE = 180;

    /** What {@code clear} may name on an entry, and how each is cleared. */
    public static final ClearPolicy<WeblogEntry> ENTRY_CLEAR = ClearPolicy.<WeblogEntry>builder()
            .field("summary", e -> e.setSummary(null))
            .field("metaTitle", e -> e.setMetaTitle(null))
            .field("searchDescription", e -> e.setSearchDescription(null))
            .field("canonicalUrl", e -> e.setCanonicalUrl(null))
            .field("featuredImageId", e -> e.setFeaturedImageId(null))
            .field("ogImageId", e -> e.setOgImageId(null))
            .field("jsonLdType", e -> e.setJsonLdType(JsonLdType.BLOG_POSTING))
            .field("geoLatitude", e -> e.setGeoLatitude(null))
            .field("geoLongitude", e -> e.setGeoLongitude(null))
            .field("eventStart", e -> e.setEventStart(null))
            .field("eventEnd", e -> e.setEventEnd(null))
            .field("eventLocation", e -> e.setEventLocation(null))
            // A draft goes back to having no publish time; a PUBLISHED write re-stamps it as now.
            .field("pubTime", e -> e.setPubTime(null))
            // Both fields, as WeblogEntryManager.leaveStrand clears them.
            .field("strand", e -> {
                e.setStrandPageId(null);
                e.setStrandPosition(null);
            })
            .pair("geoLatitude", "geoLongitude")
            .build();

    /** The fields {@code clear} may name on an entry. */
    public static final List<String> ENTRY_CLEARABLE = ENTRY_CLEAR.names();

    /** {@code edits}' text, one for update and preview, since one MCP property serves both. */
    static final String EDITS_DESCRIPTION = "Find/replace pairs applied to the entry's stored text, in order, "
            + "each to the text as the previous ones left it: on update, and on preview with id. Each find must "
            + "occur exactly once, or the request is refused naming every failing edit, and nothing is saved. At "
            + "most 50; not with text. The result is saved as though sent as text (importExternalImages included).";

    /**
     * {@code expectedContentHash}'s text, one for update and a revision
     * restore, since one MCP property serves both.
     */
    static final String EXPECTED_CONTENT_HASH_DESCRIPTION = "On update and on a revision restore, the contentHash "
            + "the entry was read with. When the stored text's hash differs, someone changed the entry since: the "
            + "request is a 409 entry-changed whose currentContentHash is the stored text's hash, and nothing is "
            + "saved. Get the entry again and redo the change. Without it, the write overwrites whatever is stored.";

    private EntryDtos() {
    }

    /** The automatic email of an entry that has not been mailed. */
    public record MailingView(
            @Schema(description = "WAITING (it goes out at the given time), RETRYING (a try failed; the next is at "
                    + "the given time), CANCELLED (a person chose not to email it), FAILED (every try failed) or "
                    + "LIMITED (the weblog had emailed as many posts as it may in a day).",
                    allowableValues = {"WAITING", "RETRYING", "CANCELLED", "FAILED", "LIMITED"})
            String state,
            @Schema(description = "When it goes out or is tried again; absent in the other states.")
            Instant at) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EntryView(
            String id, String anchor, String title, String summary, String text,
            @Schema(description = "SHA-256 of the stored text (UTF-8), lower-case hex. Send it back as "
                    + "expectedContentHash on update so the update is refused if the entry changed meanwhile.")
            String contentHash,
            String status, String category, List<String> tags,
            Instant pubTime, Instant updateTime, String permalink,
            String metaTitle, String searchDescription, String canonicalUrl,
            Boolean noindex, String featuredImageId, String ogImageId,
            String jsonLdType, Double geoLatitude, Double geoLongitude,
            Instant eventStart, Instant eventEnd, String eventLocation, Boolean commentsClosed,
            @Schema(description = "True when the entry is pinned to the top of its blog's home listing.")
            Boolean pinned,
            @Schema(description = "Id of the strand page this entry is a part of; absent when it is in none.")
            String strand,
            @Schema(description = "The entry's locale, for example en_US; a new entry without one has its weblog's.")
            String locale,
            @Schema(description = "True when the entry is pinned to the site's main page (a site administrator's "
                    + "setting).")
            Boolean pinnedToMain,
            @Schema(description = "When the entry was sent as a newsletter; absent until it has been (see "
                    + "POST .../entries/{id}/send-newsletter).")
            Instant newsletterSentAt,
            @Schema(description = "When the entry was moved to the trash; absent for an entry that is not in it. "
                    + "Trashed entries are listed only by GET .../entries?status=TRASHED.")
            Instant trashedAt,
            @Schema(description = "Page views over the last 30 days, as the entries page's Views (30d) column. Only "
                    + "a list asked for it with fields=views30d carries it (it costs one analytics read per list), "
                    + "and only when analytics is configured and the count is known: an entry with no recorded "
                    + "views is a known 0 once the blog has a complete snapshot, and absent before that.")
            Long views30d,
            @Schema(description = "How the entry's automatic email stands, on a weblog that emails its new posts "
                    + "(newsletterAuto); absent when it was sent, when none is planned, and in a list.")
            MailingView newsletterAuto) {

        /** This view with its 30-day views set (null leaves them absent). */
        public EntryView withViews30d(Long views) {
            return with(views, newsletterAuto);
        }

        /** This view with how the entry's automatic email stands (null leaves it absent). */
        public EntryView withNewsletterAuto(MailingStatus mailing) {
            return with(views30d, mailing == null ? null
                    : new MailingView(mailing.state().name(), mailing.at()));
        }

        private EntryView with(Long views, MailingView mailing) {
            return new EntryView(id, anchor, title, summary, text, contentHash, status, category, tags, pubTime,
                    updateTime, permalink, metaTitle, searchDescription, canonicalUrl, noindex, featuredImageId,
                    ogImageId, jsonLdType, geoLatitude, geoLongitude, eventStart, eventEnd, eventLocation,
                    commentsClosed, pinned, strand, locale, pinnedToMain, newsletterSentAt, trashedAt, views,
                    mailing);
        }
    }

    public record EntryPage(
            @Schema(description = Paging.ITEMS_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED)
            List<EntryView> items,
            @Schema(description = Paging.OFFSET_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED) int offset,
            @Schema(description = Paging.LIMIT_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED) int limit,
            @Schema(description = Paging.HAS_MORE_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED)
            boolean hasMore) {
    }

    /**
     * A preview request. {@code text} is nullable and null (or the whole
     * body being absent -- {@code ApiExceptionHandler} turns that into a 400
     * before a controller method ever runs) is treated as an empty draft
     * rather than rejected: an author previewing a blank editor is a normal
     * moment, not an error. {@code edits}, previewing an existing entry,
     * apply to its stored text in place of {@code text}. {@code featuredImageId}
     * is accepted and ignored: it only served a warning about the body
     * repeating the featured image, retired with spec 2026-11-07.
     * {@code sourceMarks} is the editor's: with it, each top-level block
     * names its offset in the text ({@code SourceMarks}); without it, the
     * response is what it always was.
     */
    public record PreviewRequest(
            @Schema(description = "The text to render, in Markdown; absent renders an empty draft.")
            String text,
            @Schema(description = EDITS_DESCRIPTION)
            List<TextEdit> edits,
            @Schema(description = "Ignored; accepted so older clients keep working. It served a warning about "
                    + "the body repeating the featured image, which no theme does any more.", deprecated = true)
            String featuredImageId,
            @Schema(description = "When true, each top-level block of the HTML carries a class pr-src-<offset>, "
                    + "the offset of its source in the submitted text. For editors; default false.")
            Boolean sourceMarks) {

        /** Whether the editor asked for source marks. */
        public boolean marked() {
            return Boolean.TRUE.equals(sourceMarks);
        }
    }

    /**
     * The rendered HTML fragment a preview call returns, and what in it will
     * render badly on some theme or for some reader (never null; empty when
     * nothing does). Advice only: the same text saves without complaint.
     */
    public record PreviewView(String html, List<String> warnings) {
    }

    /**
     * Titles are stored HTML-escaped (see CLAUDE.md's entry/page title
     * asymmetry) but the API speaks plain text both ways: the view unescapes
     * the stored value, and a write escapes it once, so a GET followed by a
     * PATCH of the same value leaves the stored title unchanged.
     * {@code permalink} is passed in rather than computed here because the
     * entity does not know its own url (that is the {@code URLStrategy}'s
     * job), and this pure mapper has no business depending on the tier.
     */
    public static EntryView toView(WeblogEntry entry, String permalink) {
        return new EntryView(
                entry.getId(),
                entry.getAnchor(),
                EntryFieldRules.plainTitle(entry.getTitle()),
                entry.getSummary(),
                entry.getText(),
                contentHash(entry.getText()),
                entry.getStatus() == null ? null : entry.getStatus().name(),
                entry.getCategory() == null ? null : entry.getCategory().getName(),
                entry.getTags().stream().map(WeblogEntryTag::getName).sorted().toList(),
                instant(entry.getPubTime()),
                instant(entry.getUpdateTime()),
                permalink,
                entry.getMetaTitle(),
                entry.getSearchDescription(),
                entry.getCanonicalUrl(),
                entry.getNoindex(),
                entry.getFeaturedImageId(),
                entry.getOgImageId(),
                entry.getJsonLdType() == null ? null : entry.getJsonLdType().name(),
                entry.getGeoLatitude(),
                entry.getGeoLongitude(),
                instant(entry.getEventStart()),
                instant(entry.getEventEnd()),
                entry.getEventLocation(),
                entry.getCommentsClosed(),
                entry.getPinned(),
                entry.getStrandPageId(),
                entry.getLocale(),
                entry.getPinnedToMain(),
                instant(entry.getNewsletterSentAt()),
                instant(entry.getTrashedAt()),
                null,
                null);
    }

    /**
     * SHA-256 of {@code text} as UTF-8, bare lower-case hex: the scheme of
     * Wikantik's read_page/update_page, so an agent working across the stack
     * learns one. Null for null text.
     */
    public static String contentHash(String text) {
        return text == null ? null : ContentHashes.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    /**
     * Parses a client-supplied status for a WRITE.
     *
     * <p>TRASHED is deliberately not writable: trashing and restoring go
     * through their own endpoints, which are also the paths that keep the
     * Lucene index consistent and bump weblog.lastModified. Letting a PATCH
     * set TRASHED would skip both and leave a trashed entry findable by site
     * search, linking to a permalink that 404s.
     */
    public static WeblogEntry.PubStatus parseWritableStatus(String raw) {
        WeblogEntry.PubStatus status = parseStatus(raw);
        if (status == WeblogEntry.PubStatus.TRASHED) {
            throw ApiException.problem(ProblemCode.ENTRY_TRASH_STATUS_NOT_WRITABLE);
        }
        return status;
    }

    /**
     * Parses a client-supplied status for a FILTER -- the same four statuses
     * as {@link #parseWritableStatus} plus TRASHED, because reading the
     * trash is exactly what a trash listing is for.
     *
     * <p>Kept as a separate method rather than a boolean parameter on a
     * shared parser: a write check must never be relaxed into a filter check
     * by flipping an argument, so there is no argument that could flip it.
     * {@link #parseWritableStatus}'s TRASHED rejection is unconditional and
     * lives only in that method.
     */
    public static WeblogEntry.PubStatus parseFilterStatus(String raw) {
        return parseStatus(raw);
    }

    private static WeblogEntry.PubStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.problemOnField("status", ProblemCode.FIELD_REQUIRED, "status");
        }
        try {
            return WeblogEntry.PubStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.problemOnField("status", ProblemCode.STATUS_UNKNOWN, e, raw);
        }
    }

    /**
     * A create or partial update. Every component is nullable and null means
     * ABSENT, not "clear this" -- a PATCH that omits a field must leave the
     * stored value alone. {@code category} and {@code tags} are read by the
     * controller instead of {@link #applyWrite}, because both need a manager
     * lookup this pure mapper has no business making.
     */
    public record EntryWrite(
            @Schema(description = "The entry's title, as plain text in and out: send and receive \"Tom & Jerry\", "
                    + "never \"Tom &amp; Jerry\". The server escapes it once for storage and unescapes it on every "
                    + "read, so a title read back can be sent back unchanged.")
            String title,
            @Schema(description = "A sentence or two shown under the title in lists of entries, and as the "
                    + "feed's summary. Markdown is accepted; lists show it as plain text. Without one, lists show "
                    + "the first couple of sentences of the text.")
            String summary,
            @Schema(description = "The entry's text, in Markdown. On update it replaces the whole text; not with "
                    + "edits.")
            String text,
            @Schema(description = "DRAFT, PUBLISHED, PENDING or SCHEDULED; a new entry without one is a "
                    + "DRAFT. Without publish rights on the weblog, PUBLISHED and SCHEDULED are saved as PENDING, "
                    + "for review. TRASHED is not writable: trash, restore and delete-forever are their own calls.")
            String status,
            @Schema(description = "The category's name, not its id. Omitted on create, the weblog's "
                    + "default category.")
            String category,
            @Schema(description = "Wall-clock publication time in the weblog's own timezone, for example "
                    + "2026-03-01T09:30, or an instant with Z or an offset (2026-03-01T08:30:00Z, the form "
                    + "an entry is read back with). Publishing without one means now; SCHEDULED needs one.")
            String pubTime,
            @Schema(description = "The entry's tags. On update, replaces the whole set. A tag holds only letters, digits, "
                    + "underscore and hyphen, lower-cased; any other character is dropped silently (\"s&p\" is stored as "
                    + "\"sp\") and a tag left empty is dropped. At most 30 distinct tags, counted as stored "
                    + "(tags.tooMany).")
            List<String> tags,
            @Schema(description = "The search-result title: replaces the whole <title> and og:title. At most 60 characters, "
                    + "the length a search result shows; write one, not a copy of the title and not the title cut "
                    + "off: lead with the place or topic. Without one the page title is the title, plus the blog's name "
                    + "when that fits.")
            String metaTitle,
            @Schema(description = "The meta description search engines and share previews show: one or two whole sentences, "
                    + "50 to 160 characters (longer is cut off in a search result), saying what a reader will find.")
            String searchDescription,
            @Schema(description = "An absolute http(s) URL this entry canonicalises to, when it was first "
                    + "published elsewhere.")
            String canonicalUrl,
            @Schema(description = "True asks search engines not to index the entry. Not clearable.")
            Boolean noindex,
            @Schema(description = "Id of a media file in this weblog, used as the featured image.")
            String featuredImageId,
            @Schema(description = "Id of an image in this weblog's media, outside any private directory, "
                    + "used as the share image.")
            String ogImageId,
            @Schema(description = "Structured data the permalink emits beside BlogPosting: BLOG_POSTING "
                    + "(the default), TOURIST_ATTRACTION, TOURIST_TRIP, EVENT, FAQ_PAGE or TECH_ARTICLE (which makes the article block a TechArticle instead of a BlogPosting).")
            String jsonLdType,
            @Schema(description = "Latitude in decimal degrees, -90 to 90. With TOURIST_ATTRACTION it is "
                    + "the place's geo; it also centres the entry's [map].")
            Double geoLatitude,
            @Schema(description = "Longitude in decimal degrees, -180 to 180.")
            Double geoLongitude,
            @Schema(description = "With EVENT: the start, wall-clock time in the weblog's zone, "
                    + "for example 2026-08-02T19:30, or an instant such as 2026-08-02T17:30:00Z.")
            String eventStart,
            @Schema(description = "The end, in the same form; not before eventStart.")
            String eventEnd,
            @Schema(description = "The venue's name.")
            String eventLocation,
            @Schema(description = "True to stop new comments on this entry; existing ones stay. Not clearable.")
            Boolean commentsClosed,
            @Schema(description = "The entry's URL slug: lower-case letters and digits in words joined by - or _, "
                    + "for example torrey-pines. On create it sets the slug, made from the title when omitted, and "
                    + "one another entry of the weblog holds, a trashed one included, answers 409; it cannot change "
                    + "after. entries get (GET .../entries/by-anchor/{anchor}) finds the entry by it.")
            String anchor,
            @Schema(description = "A public http(s) URL of a JPEG, PNG, GIF or WebP image to import as the "
                    + "featured image, in one call. An image already in the weblog's default directory with the "
                    + "same bytes is reused. Not with featuredImageId.")
            String featuredImageUrl,
            @Schema(description = "Alt text for the image featuredImageUrl imports: what the picture shows, "
                    + "in a short phrase. Always send it with featuredImageUrl. It fills the file's alt text only "
                    + "when that has none.")
            String featuredImageAlt,
            @Schema(description = "Import every image the text loads from another site (HTML img src and "
                    + "Markdown images, at most 10) and point the text at the copies. Default: on, best effort, "
                    + "when the write sends text or edits: an image that cannot be copied stays linked and the "
                    + "write saves. False keeps linking. True is all or nothing: if any image fails, the entry "
                    + "is not written (images already imported stay and a retry reuses them); with no text on "
                    + "an update it imports from the stored text. With no featured image, the first picture "
                    + "becomes it.")
            Boolean importExternalImages,
            @Schema(description = "On update, fields to remove: summary, metaTitle, searchDescription, "
                    + "canonicalUrl, featuredImageId, ogImageId, jsonLdType (back to BLOG_POSTING), "
                    + "geoLatitude with geoLongitude, eventStart, eventEnd, eventLocation, strand (out of its "
                    + "strand). Null never removes anything.")
            List<String> clear,
            @Schema(description = EDITS_DESCRIPTION)
            List<TextEdit> edits,
            @Schema(description = EXPECTED_CONTENT_HASH_DESCRIPTION)
            String expectedContentHash,
            @Schema(description = "On update, why this change is made, at most 255 characters, for example "
                    + "\"Shorten the intro\". It labels, in the entry's revision list, the revision the update "
                    + "leaves: the content it replaced. An update that changes no title, text or summary leaves no "
                    + "revision, and its note is dropped. Not on create.")
            String revisionNote,
            @Schema(description = "True to pin this entry to the top of its blog's home listing; at most 3 per "
                    + "blog. Needs publish rights.")
            Boolean pinned,
            @Schema(description = "Id of one of this blog's strand pages: the entry joins it as the last part. "
                    + "clear: [\"strand\"] takes it out. Needs publish rights.")
            String strand,
            @Schema(description = "The entry's locale, at most 20 characters, for example en_US. Omitted on create, "
                    + "the weblog's locale; blank on update is the same. Not clearable.")
            String locale,
            @Schema(description = "True to pin this entry to the site's main page. Needs a site administrator. "
                    + "Not clearable.")
            Boolean pinnedToMain) {

        /**
         * This write with what the import step produced: the featured image it
         * set and the text it rewrote. A null argument keeps the write's own value.
         */
        public EntryWrite withImports(String importedFeaturedImageId, String rewrittenText) {
            return with(importedFeaturedImageId != null ? importedFeaturedImageId : featuredImageId,
                    rewrittenText != null ? rewrittenText : text);
        }

        /**
         * This write with {@code resolvedText} as its text: what its {@code
         * edits} made of the stored text. From here on the write is handled
         * exactly as though the caller had sent that text.
         */
        public EntryWrite withText(String resolvedText) {
            return with(featuredImageId, resolvedText);
        }

        private EntryWrite with(String newFeaturedImageId, String newText) {
            return new EntryWrite(title, summary, newText, status, category, pubTime, tags, metaTitle,
                    searchDescription, canonicalUrl, noindex, newFeaturedImageId, ogImageId, jsonLdType,
                    geoLatitude, geoLongitude, eventStart, eventEnd, eventLocation, commentsClosed, anchor,
                    featuredImageUrl, featuredImageAlt, importExternalImages, clear, edits, expectedContentHash,
                    revisionNote, pinned, strand, locale, pinnedToMain);
        }
    }

    /** One exact-text replacement of an update's {@code edits}. */
    public record TextEdit(
            @Schema(description = "Text of the entry, exactly as stored (get returns it), that must occur exactly "
                    + "once; include surrounding text until it does.")
            String find,
            @Schema(description = "What replaces it; an empty string deletes it.")
            String replace) {
    }

    /**
     * Applies every field {@code write} actually carries onto {@code entry}.
     * {@code category} and {@code tags} are deliberately left untouched here
     * -- see {@link EntryWrite}'s javadoc -- the controller applies both
     * itself after this call returns. {@code cleared} (already validated by
     * {@code ClearFields}) is applied after the sets, before the event-order check.
     * Every field's problem is collected; the one 400 thrown at the end names them all.
     */
    public static void applyWrite(WeblogEntry entry, EntryWrite write, Weblog weblog, Set<String> cleared) {
        FieldErrors errors = new FieldErrors();
        applyText(entry, write, weblog, errors);
        applyPresentation(entry, write, errors);
        applyLocation(entry, write, errors);
        boolean[] timeOk = applyEvent(entry, write, weblog, errors);
        ENTRY_CLEAR.apply(entry, cleared);
        if (timeOk[0] && timeOk[1] && EntryFieldRules.endsBeforeStart(entry.getEventStart(), entry.getEventEnd())) {
            errors.add("eventEnd", ProblemCode.EVENT_END_BEFORE_START);
        }
        errors.throwIfAny();
    }


    /** The title, summary, text, status and publication time a write carries. */
    private static void applyText(WeblogEntry entry, EntryWrite write, Weblog weblog, FieldErrors errors) {
        if (write.title() != null) {
            errors.check("title", () -> {
                // The one place raw author input becomes escaped markup
                // (EntryFieldRules.escapeTitle, kept in one class so every
                // writer escapes alike). Checked AFTER
                // escaping, not before: escapeHtml4 can grow a title up to 5x
                // (every '&' becomes "&amp;"), so a raw value under the column
                // limit can still overflow it once stored -- a guard on the raw
                // input would pass and still 500 on save.
                String escaped = EntryFieldRules.escapeTitle(write.title());
                ColumnLimits.requireMaxLength("title", escaped, ColumnLimits.ENTRY_TITLE);
                entry.setTitle(escaped);
            });
        }
        if (write.summary() != null) {
            entry.setSummary(write.summary());
        }
        if (write.text() != null) {
            errors.check("text", () -> {
                ColumnLimits.requireMaxLength("text", write.text(), ColumnLimits.ENTRY_TEXT);
                entry.setText(write.text());
            });
        }
        if (write.status() != null) {
            errors.check("status", () -> entry.setStatus(parseWritableStatus(write.status())));
        }
        if (write.pubTime() != null) {
            errors.check("pubTime", () -> entry.setPubTime(pubTime(write.pubTime(), weblog)));
        }
    }

    /** How the entry presents: its search fields, comments, indexing and images. */
    private static void applyPresentation(WeblogEntry entry, EntryWrite write, FieldErrors errors) {
        if (write.metaTitle() != null) {
            errors.check("metaTitle", () -> entry.setMetaTitle(SeoFields.metaTitle(write.metaTitle())));
        }
        if (write.searchDescription() != null) {
            errors.check("searchDescription",
                    () -> entry.setSearchDescription(SeoFields.searchDescription(write.searchDescription())));
        }
        if (write.canonicalUrl() != null) {
            errors.check("canonicalUrl", () -> entry.setCanonicalUrl(SeoFields.canonicalUrl(write.canonicalUrl())));
        }
        if (write.commentsClosed() != null) {
            entry.setCommentsClosed(write.commentsClosed());
        }
        if (write.noindex() != null) {
            entry.setNoindex(write.noindex());
        }
        // The pin limit needs a count, so the entry write rules check it (EntryWriteRules.check).
        if (write.pinned() != null) {
            entry.setPinned(write.pinned());
        }
        // Whether the caller may pin to the main page is the entry write rules' check (EntryWriteRules.check), as the pin's is.
        if (write.pinnedToMain() != null) {
            entry.setPinnedToMain(write.pinnedToMain());
        }
        if (write.locale() != null) {
            errors.check("locale", () -> {
                ColumnLimits.requireMaxLength("locale", write.locale(), ColumnLimits.LOCALE);
                // Blank is no locale: the save fills in the weblog's, as it does for a new entry.
                entry.setLocale(StringUtils.trimToNull(write.locale()));
            });
        }
        if (write.featuredImageId() != null) {
            errors.check("featuredImageId", () -> {
                ColumnLimits.requireMaxLength(
                        "featuredImageId", write.featuredImageId(), ColumnLimits.FEATURED_IMAGE_ID);
                entry.setFeaturedImageId(write.featuredImageId());
            });
        }
        if (write.ogImageId() != null) {
            errors.check("ogImageId", () -> entry.setOgImageId(SeoFields.ogImageId(write.ogImageId())));
        }
    }

    /**
     * The location: the type decides which structured-data block the
     * permalink emits (TOURIST_ATTRACTION carries the coordinates as its
     * geo), and the coordinates also centre the entry's [map].
     */
    private static void applyLocation(WeblogEntry entry, EntryWrite write, FieldErrors errors) {
        if (write.jsonLdType() != null) {
            errors.check("jsonLdType", () -> entry.setJsonLdType(parseJsonLdType(write.jsonLdType())));
        }
        if (write.geoLatitude() != null) {
            errors.check("geoLatitude", () -> entry.setGeoLatitude(
                    requireOnTheGlobe("geoLatitude", write.geoLatitude(), MAX_LATITUDE)));
        }
        if (write.geoLongitude() != null) {
            errors.check("geoLongitude", () -> entry.setGeoLongitude(
                    requireOnTheGlobe("geoLongitude", write.geoLongitude(), MAX_LONGITUDE)));
        }
    }

    /**
     * The event times and place a write carries. Returns {start, end}, each
     * false while a sent time has not parsed: the order check is skipped
     * then, or it would judge the other time against a stale one.
     */
    private static boolean[] applyEvent(WeblogEntry entry, EntryWrite write, Weblog weblog, FieldErrors errors) {
        boolean[] timeOk = {write.eventStart() == null, write.eventEnd() == null};
        if (write.eventStart() != null) {
            errors.check("eventStart", () -> {
                entry.setEventStart(eventTime("eventStart", write.eventStart(), weblog));
                timeOk[0] = true;
            });
        }
        if (write.eventEnd() != null) {
            errors.check("eventEnd", () -> {
                entry.setEventEnd(eventTime("eventEnd", write.eventEnd(), weblog));
                timeOk[1] = true;
            });
        }
        if (write.eventLocation() != null) {
            errors.check("eventLocation", () -> {
                ColumnLimits.requireMaxLength("eventLocation", write.eventLocation(), ColumnLimits.EVENT_LOCATION);
                entry.setEventLocation(write.eventLocation());
            });
        }
        return timeOk;
    }

    /**
     * {@code raw} read as wall-clock time in the weblog's zone.
     * EntryFieldRules.parsePubTime throws DateTimeParseException, NOT
     * IllegalArgumentException -- DateTimeParseException does not extend it,
     * so catching the wrong type here would let a mistyped pubtime escape as
     * an opaque 500 instead of the 400 this exists to produce.
     */
    private static Timestamp pubTime(String raw, Weblog weblog) {
        try {
            return EntryFieldRules.parsePubTime(raw, weblog.getTimeZoneInstance());
        } catch (DateTimeParseException e) {
            throw ApiException.problem(ProblemCode.PUBTIME_INVALID, e);
        }
    }

    /**
     * A detached copy of {@code entry} carrying exactly what a write's
     * cross-field checks read -- status, pubTime and the event times -- so a
     * write can be checked in full before anything touches the real entry.
     * Checking against the managed entity itself would leave it half-written
     * on a refusal, and the import step that runs between checking and
     * applying commits the persistence context.
     */
    public static WeblogEntry scratchOf(WeblogEntry entry) {
        WeblogEntry scratch = new WeblogEntry();
        scratch.setWebsite(entry.getWebsite());
        scratch.setStatus(entry.getStatus());
        scratch.setPubTime(entry.getPubTime());
        scratch.setEventStart(entry.getEventStart());
        scratch.setEventEnd(entry.getEventEnd());
        return scratch;
    }

    /** A blank value is refused, not read as "remove": removing is clear's job. */
    private static Timestamp eventTime(String field, String raw, Weblog weblog) {
        if (raw.isBlank()) {
            throw ApiException.problem(ProblemCode.EVENT_TIME_INVALID, field);
        }
        try {
            return EntryFieldRules.parseEventTime(raw, weblog.getTimeZoneInstance());
        } catch (DateTimeParseException e) {
            throw ApiException.problem(ProblemCode.EVENT_TIME_INVALID, e, field);
        }
    }

    /**
     * Strict, unlike {@link JsonLdType#fromString}, which falls back to
     * BLOG_POSTING so a stored row it does not know still renders. From a
     * request that fallback would turn a typo into an entry that quietly
     * loses its structured data.
     */
    private static JsonLdType parseJsonLdType(String raw) {
        try {
            return JsonLdType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.problem(ProblemCode.JSONLD_TYPE_UNKNOWN, e, raw,
                    Arrays.stream(JsonLdType.values()).map(Enum::name).collect(Collectors.joining(", ")));
        }
    }

    /**
     * The renderer drops coordinates that are not finite or lie off the
     * globe (EntryJsonLd.geoOf, MapShortcode.centerOf), so storing them
     * would accept a location no reader or search engine ever sees.
     */
    private static Double requireOnTheGlobe(String field, Double value, double max) {
        if (!Double.isFinite(value) || Math.abs(value) > max) {
            throw ApiException.problem(ProblemCode.GEO_OUT_OF_RANGE, field, Integer.toString((int) max));
        }
        return value;
    }
}
