package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.ui.rendering.servlets.ByteRanges.Decision;
import com.wikantik.pressroom.ui.rendering.servlets.ByteRanges.Slice;
import com.wikantik.pressroom.ui.rendering.servlets.ByteRanges.Unsatisfiable;
import com.wikantik.pressroom.ui.rendering.servlets.ByteRanges.Whole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The one-range subset of RFC 9110 byte ranges the media servlet answers:
 * every doubt about a Range header is the whole file (RFC 9110 permits
 * ignoring Range), and only a well-formed single range past the end is 416.
 */
class ByteRangesTest {

    private static final long LENGTH = 1000;
    private static final long LAST_MODIFIED = 1_700_000_000_123L;

    private static Decision decide(String range) {
        return ByteRanges.decide(range, null, LENGTH, LAST_MODIFIED);
    }

    private static String httpDate(long millis) {
        return DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC));
    }

    @Test
    void firstBytes() {
        assertEquals(new Slice(0, 99), decide("bytes=0-99"));
    }

    @Test
    void middle() {
        assertEquals(new Slice(100, 199), decide("bytes=100-199"));
    }

    @Test
    void openEnded() {
        assertEquals(new Slice(900, 999), decide("bytes=900-"));
    }

    @Test
    void suffix() {
        assertEquals(new Slice(900, 999), decide("bytes=-100"));
    }

    @Test
    void lastByte() {
        assertEquals(new Slice(999, 999), decide("bytes=999-999"));
    }

    @Test
    void singleByte() {
        assertEquals(new Slice(0, 0), decide("bytes=0-0"));
        assertEquals(1, new Slice(0, 0).length());
    }

    @Test
    void whitespaceAroundTheRangeIsAllowed() {
        assertEquals(new Slice(0, 9), decide("bytes= 0-9 "));
    }

    @Test
    void endClampedToLength() {
        assertEquals(new Slice(0, 999), decide("bytes=0-5000"));
    }

    @Test
    void startPastEndIs416() {
        assertInstanceOf(Unsatisfiable.class, decide("bytes=1000-"));
        assertInstanceOf(Unsatisfiable.class, decide("bytes=1000-1200"));
    }

    @Test
    void zeroSuffixIs416() {
        assertInstanceOf(Unsatisfiable.class, decide("bytes=-0"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=0-0", "bytes=0-", "bytes=-5", "bytes=10-20"})
    void emptyFileIs416(String range) {
        assertInstanceOf(Unsatisfiable.class, ByteRanges.decide(range, null, 0, LAST_MODIFIED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=0-1,5-9", "bytes=0-1, 5-9", "bytes=0-1,", "bytes=-1,-2"})
    void multiRangeIsWhole(String range) {
        assertInstanceOf(Whole.class, decide(range));
    }

    /** A header of thousands of ranges is one more multi-range request: the whole file, decided in one pass. */
    @Test
    void aCommaHeavyHeaderIsWhole() {
        assertInstanceOf(Whole.class, decide("bytes=0-1" + ",2-3".repeat(2000)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=abc", "bytes=", "", "  ", "bytes=1-2-3", "bytes=-", "bytes=+1-2", "bytes=1-+2",
            "bytes=--1", "bytes=1 -2", "bytes=0x10-20", "bytes=١-2", "bytes 0-1", "bytes"})
    void malformedIsWhole(String range) {
        assertInstanceOf(Whole.class, decide(range));
    }

    @Test
    void noHeaderIsWhole() {
        assertInstanceOf(Whole.class, decide(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"items=0-1", "byte=0-1", "bytesx=0-1"})
    void otherUnitIsWhole(String range) {
        assertInstanceOf(Whole.class, decide(range));
    }

    @Test
    void theUnitIsCaseInsensitive() {
        assertEquals(new Slice(0, 1), decide("Bytes=0-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=0-99999999999999999999", "bytes=99999999999999999999-", "bytes=-99999999999999999999",
            "bytes=9223372036854775808-9223372036854775809"})
    void overflowingRangeIsIgnored(String range) {
        assertInstanceOf(Whole.class, decide(range));
    }

    @Test
    void theLargestLongStillWorksAsAnEnd() {
        assertEquals(new Slice(5, 999), decide("bytes=5-9223372036854775807"));
        assertInstanceOf(Unsatisfiable.class, decide("bytes=9223372036854775807-"));
    }

    @Test
    void invertedRangeIsIgnored() {
        assertInstanceOf(Whole.class, decide("bytes=5-3"));
    }

    @Test
    void suffixLargerThanFileIsWholeFile() {
        assertEquals(new Slice(0, 999), decide("bytes=-5000"));
        assertEquals(new Slice(0, 999), decide("bytes=-1000"));
    }

    @Test
    void ifRangeDateMatchHonoursRange() {
        assertEquals(new Slice(0, 99), ByteRanges.decide("bytes=0-99", httpDate(LAST_MODIFIED), LENGTH, LAST_MODIFIED));
    }

    @Test
    void ifRangeDateMismatchIsWhole() {
        assertInstanceOf(Whole.class,
                ByteRanges.decide("bytes=0-99", httpDate(LAST_MODIFIED - 1000), LENGTH, LAST_MODIFIED));
        assertInstanceOf(Whole.class,
                ByteRanges.decide("bytes=0-99", httpDate(LAST_MODIFIED + 1000), LENGTH, LAST_MODIFIED));
    }

    @Test
    void ifRangeMismatchIgnoresEvenAnUnsatisfiableRange() {
        assertInstanceOf(Whole.class,
                ByteRanges.decide("bytes=5000-", httpDate(LAST_MODIFIED - 1000), LENGTH, LAST_MODIFIED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"abc\"", "W/\"abc\"", "", "yesterday", "Tue, 99 Nov 2023 22:13:20 GMT"})
    void ifRangeEtagFormIsWhole(String ifRange) {
        assertInstanceOf(Whole.class, ByteRanges.decide("bytes=0-99", ifRange, LENGTH, LAST_MODIFIED));
    }

    @Test
    void ifRangeMatchesToTheSecond() {
        long sameSecond = LAST_MODIFIED - LAST_MODIFIED % 1000 + 999;
        assertEquals(new Slice(0, 99), ByteRanges.decide("bytes=0-99", httpDate(sameSecond), LENGTH, LAST_MODIFIED));
    }

    @Test
    void ifRangeWithoutRangeIsWhole() {
        assertInstanceOf(Whole.class, ByteRanges.decide(null, httpDate(LAST_MODIFIED), LENGTH, LAST_MODIFIED));
    }

    // ---- copy

    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            b[i] = (byte) i;
        }
        return b;
    }

    @Test
    void copyWritesExactlySlice() throws IOException {
        byte[] source = bytes(20_000);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        ByteRanges.copy(new ByteArrayInputStream(source), out, 9000, 9500);

        assertArrayEquals(Arrays.copyOfRange(source, 9000, 18_500), out.toByteArray());
    }

    @Test
    void copyNeverReadsPastCount() throws IOException {
        ByteArrayInputStream in = new ByteArrayInputStream(bytes(20_000));

        ByteRanges.copy(in, new ByteArrayOutputStream(), 10, 8200);

        assertEquals(20_000 - 10 - 8200, in.available(), "read only what the slice needs");
    }

    @Test
    void copyStopsOnShortFile() throws IOException {
        byte[] source = bytes(100);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        ByteRanges.copy(new ByteArrayInputStream(source), out, 90, 50);

        assertArrayEquals(Arrays.copyOfRange(source, 90, 100), out.toByteArray());
    }

    @Test
    void copySkippingPastAShortFileWritesNothing() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        ByteRanges.copy(new ByteArrayInputStream(bytes(100)), out, 500, 50);

        assertEquals(0, out.size());
    }

    @Test
    void copyWithAnUnboundedCountSendsTheRest() throws IOException {
        byte[] source = bytes(20_000);
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        ByteRanges.copy(new ByteArrayInputStream(source), out, 0, Long.MAX_VALUE);

        assertArrayEquals(source, out.toByteArray());
    }
}
