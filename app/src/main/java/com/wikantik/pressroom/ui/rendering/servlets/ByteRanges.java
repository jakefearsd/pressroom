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
package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.util.PressroomConstants;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.DateTimeException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * The single-range subset of HTTP byte ranges (RFC 9110, section 14) that
 * the media servlet answers for video and audio originals.
 *
 * <p>Every doubt is {@link Whole}: RFC 9110 lets a server ignore Range, so a
 * malformed header, another unit, more than one range (no
 * multipart/byteranges, so no amplification), an inverted range, a number
 * that does not fit a long, and an {@code If-Range} that is not the file's
 * own Last-Modified date to the second all send the whole file. Only a
 * well-formed single range that starts past the end (or a zero suffix, or
 * any range of an empty file) is {@link Unsatisfiable}.
 */
final class ByteRanges {

    /** What to answer a request for a file of a known length. */
    sealed interface Decision permits Whole, Slice, Unsatisfiable {
    }

    /** 200 with the whole file. */
    record Whole() implements Decision {
    }

    /** 206 with bytes {@code first..last}, both inclusive, both inside the file. */
    record Slice(long first, long last) implements Decision {
        long length() {
            return last - first + 1;
        }
    }

    /** 416 with {@code Content-Range: bytes *}{@code /length} and no body. */
    record Unsatisfiable() implements Decision {
    }

    private static final String UNIT = "bytes=";

    /** What {@link #number} answers for an empty position, and for one that is not a number. */
    private static final long ABSENT = -1;
    private static final long MALFORMED = -2;

    private ByteRanges() {
    }

    /**
     * What to send for {@code rangeHeader} and {@code ifRangeHeader} (each
     * null when absent) on a file of {@code length} bytes last modified at
     * {@code lastModifiedMillis}.
     */
    static Decision decide(String rangeHeader, String ifRangeHeader, long length, long lastModifiedMillis) {
        if (rangeHeader == null || ifRangeHeader != null && !sameSecond(ifRangeHeader, lastModifiedMillis)) {
            return new Whole();
        }
        String header = rangeHeader.trim();
        if (!header.regionMatches(true, 0, UNIT, 0, UNIT.length())) {
            return new Whole();
        }
        String spec = header.substring(UNIT.length()).trim();
        int dash = spec.indexOf('-');
        if (dash < 0 || dash != spec.lastIndexOf('-')) {
            // no dash, or a list / a stray sign: "1-2-3", "0-1,5-9" (a comma
            // with only one dash is caught as a non-digit below)
            return new Whole();
        }
        long first = number(spec.substring(0, dash));
        long last = number(spec.substring(dash + 1));
        if (first == MALFORMED || last == MALFORMED || first == ABSENT && last == ABSENT) {
            return new Whole();
        }
        if (first == ABSENT) {
            return suffix(last, length);
        }
        if (last != ABSENT && last < first) {
            return new Whole();
        }
        if (first >= length) {
            return new Unsatisfiable();
        }
        return new Slice(first, last == ABSENT ? length - 1 : Math.min(last, length - 1));
    }

    /** The last {@code count} bytes; all of them when the file is shorter. */
    private static Decision suffix(long count, long length) {
        if (count == 0 || length == 0) {
            return new Unsatisfiable();
        }
        return new Slice(Math.max(0, length - count), length - 1);
    }

    /**
     * An ASCII-digit run as a long: {@link #ABSENT} when empty,
     * {@link #MALFORMED} for anything else (a sign, a space, a non-ASCII
     * digit {@code Long.parseLong} would take, or a value past
     * {@code Long.MAX_VALUE}).
     */
    private static long number(String digits) {
        if (digits.isEmpty()) {
            return ABSENT;
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return MALFORMED;
            }
        }
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException overflow) {
            return MALFORMED;
        }
    }

    /**
     * Whether {@code ifRange} is an HTTP date naming the same second as
     * {@code lastModifiedMillis}. The servlet sets no ETag, so an entity-tag
     * form never matches; neither does any date it cannot read.
     */
    private static boolean sameSecond(String ifRange, long lastModifiedMillis) {
        try {
            long seconds = ZonedDateTime.parse(ifRange.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toEpochSecond();
            return seconds == Math.floorDiv(lastModifiedMillis, PressroomConstants.SEC_IN_MS);
        } catch (DateTimeException notADate) {
            return false;
        }
    }

    /**
     * Skips {@code skip} bytes of {@code in}, then copies at most
     * {@code count} bytes to {@code out} through one 8 KB buffer, never
     * reading past them. A stream shorter than that ends the copy early
     * without an error (the file shrank after its length was read).
     */
    static void copy(InputStream in, OutputStream out, long skip, long count) throws IOException {
        try {
            in.skipNBytes(skip);
        } catch (EOFException shorter) {
            return;
        }
        byte[] buf = new byte[PressroomConstants.EIGHT_KB_IN_BYTES];
        long remaining = count;
        while (remaining > 0) {
            int read = in.read(buf, 0, (int) Math.min(buf.length, remaining));
            if (read < 0) {
                return;
            }
            out.write(buf, 0, read);
            remaining -= read;
        }
    }
}
