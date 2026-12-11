/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.ui.controllers;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.TimeZone;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.apache.commons.validator.routines.UrlValidator;

/**
 * The rules that turn an author's raw entry input into stored values.
 *
 * <p>Shared by the admin editor's save path and the automation API so
 * the two cannot drift. Two rules matter more than the rest:
 *
 * <ul>
 *   <li>An entry title is stored HTML-escaped. This is the only place raw
 *       author input becomes escaped markup for an entry, which is why
 *       {@code WeblogEntry.getTitle()} returns entity-escaped text and every
 *       theme emits {@code $entry.title} bare. A PAGE title is the opposite --
 *       stored raw, escaped at render -- so copying this rule to the page side
 *       double-encodes and copying the page rule here is stored XSS.</li>
 *   <li>A pubtime is wall-clock time in the WEBLOG's zone, unless it carries
 *       its own offset or {@code Z}. Blank means
 *       "publish now"; an unparseable non-blank value throws, so a mistyped
 *       time blocks the save instead of silently publishing immediately.</li>
 *   <li>An event time is wall-clock time in the WEBLOG's zone, like a pubtime.</li>
 * </ul>
 */
public final class EntryFieldRules {

    private EntryFieldRules() {
        // static rules only
    }

    /**
     * Same allowlist as {@code CtaShortcode}'s href check: an entry's
     * canonical-URL override is emitted straight into
     * {@code <link rel="canonical">}, {@code og:url} and JSON-LD
     * {@code mainEntityOfPage}, so it must be an absolute http(s) URL --
     * never a {@code javascript:}/{@code data:}/{@code file:} value.
     */
    private static final UrlValidator CANONICAL_URL_VALIDATOR = new UrlValidator(new String[] {"http", "https"});

    /**
     * Whether {@code url} may be stored as an entry's canonical URL: an
     * absolute http or https URL. Blank means "none" to both callers, which
     * check that before asking. The editor and the API share it, so neither
     * stores a value the other then refuses on every save.
     */
    public static boolean isValidCanonicalUrl(String url) {
        return CANONICAL_URL_VALIDATOR.isValid(url);
    }

    /** {@code weblogentry.anchor} is varchar(255) (V002__baseline_schema.sql). */
    public static final int ANCHOR_MAX_LENGTH = 255;

    /**
     * Whether a caller may choose {@code anchor} as an entry's slug. Stricter
     * than the anchors Pressroom generates or has stored, which may carry other
     * characters: a chosen anchor is refused, never normalised, so the URL is
     * exactly the one the caller asked for.
     */
    public static boolean isValidAnchor(String anchor) {
        if (anchor == null || anchor.length() > ANCHOR_MAX_LENGTH) {
            return false;
        }
        // A single pass, not a regex: a nested quantifier reads to SpotBugs as ReDoS,
        // and this needs no backtracking. Lower-case letters and digits, in words
        // joined by one '-' or '_'; the anchor may neither start nor end with a separator.
        boolean atWordStart = true;
        for (char c : anchor.toCharArray()) {
            if (c == '-' || c == '_') {
                if (atWordStart) {
                    return false;
                }
                atWordStart = true;
            } else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                atWordStart = false;
            } else {
                return false;
            }
        }
        return !atWordStart;
    }

    /**
     * An entry title as plain text, the exact inverse of {@link #escapeTitle}
     * (and of what the admin editor shows when it loads an entry). The
     * one place every API output that carries an entry title goes through, so
     * the surfaces cannot drift. Null-safe.
     */
    public static String plainTitle(String storedTitle) {
        return StringEscapeUtils.unescapeHtml4(storedTitle);
    }

    /**
     * HTML-escapes an entry title for storage. Null-safe: a null title
     * (never entered) stays null rather than becoming the literal string
     * {@code "null"}.
     */
    public static String escapeTitle(String rawTitle) {
        return StringEscapeUtils.escapeHtml4(rawTitle);
    }

    /**
     * Parses a {@code datetime-local} wall-clock string -- what an
     * {@code <input type="datetime-local">} submits -- as time in {@code
     * zone}. A value carrying {@code Z} or an offset ({@code
     * 2026-03-01T08:30:00Z}, {@code ...T09:30+01:00}) is read as the instant
     * it names instead, so the API accepts back the instants it returns. A blank value means "no time chosen" and returns null, which
     * callers read as "publish now". A non-blank value that will not parse
     * throws {@link DateTimeParseException} rather than being silently
     * discarded: a mistyped pubtime must surface as a validation error, not
     * quietly publish "now".
     */
    public static Timestamp parsePubTime(String wallClock, TimeZone zone) {
        if (StringUtils.isBlank(wallClock)) {
            return null;
        }
        String text = wallClock.trim();
        if (hasOffset(text)) {
            // An instant ("...Z") or an explicit offset names its own moment: what the
            // API reads back is an instant, and it must be writable again unchanged.
            OffsetDateTime offset = OffsetDateTime.parse(text);
            requireStorableYear(text, offset.getYear());
            return Timestamp.from(offset.toInstant());
        }
        LocalDateTime local = LocalDateTime.parse(text);
        requireStorableYear(text, local.getYear());
        return Timestamp.from(local.atZone(zone.toZoneId()).toInstant());
    }

    /**
     * The ISO parsers accept years of up to nine digits, which neither the timestamp column nor a
     * {@code java.sql.Timestamp} can hold: a mistyped pubtime of that kind is a validation error like any other.
     */
    private static void requireStorableYear(String text, int year) {
        if (year < 0 || year > 9999) {
            throw new DateTimeParseException("The year must be between 0000 and 9999", text, 0);
        }
    }

    /** True when the time part ends in Z or carries a +/- offset; the date's own dashes do not count. */
    private static boolean hasOffset(String text) {
        int t = text.indexOf('T');
        if (t < 0) {
            return false;
        }
        String time = text.substring(t + 1);
        return time.endsWith("Z") || time.endsWith("z") || time.indexOf('+') >= 0 || time.indexOf('-') >= 0;
    }

    private static final DateTimeFormatter WALL_CLOCK =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm", Locale.ROOT);

    /** An event's start or end: wall-clock time in the weblog's zone, the format a pubtime takes. */
    public static Timestamp parseEventTime(String wallClock, TimeZone zone) {
        return parsePubTime(wallClock, zone);
    }

    /** {@code instant} as wall-clock time in {@code zone}, to the minute; "" for null. */
    public static String formatWallClock(Timestamp instant, TimeZone zone) {
        if (instant == null) {
            return "";
        }
        return instant.toInstant().atZone(zone.toZoneId()).toLocalDateTime().format(WALL_CLOCK);
    }

    /** True when both are set and the end is before the start. */
    public static boolean endsBeforeStart(Timestamp start, Timestamp end) {
        return start != null && end != null && end.before(start);
    }
}
