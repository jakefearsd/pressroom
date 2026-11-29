package com.wikantik.pressroom.business.fetch;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import com.wikantik.pressroom.business.MediaKinds;

/**
 * The video, audio and caption files an import recognises, by their first
 * bytes only, never by a header or a URL. The stored type and extension are
 * {@link MediaKinds}' own (the extension is the table's key, the type its
 * canonical value), so a recognised file is stored exactly as an upload of
 * the same file would be.
 */
public enum AvKind {
    MP4("mp4"), M4A("m4a"), WEBM("webm"), MP3("mp3"), OGG("ogg"), VTT("vtt");

    private static final byte[] FTYP = ascii("ftyp");
    private static final Set<String> AUDIO_BRANDS = Set.of("M4A ", "M4B ");
    /** HEIF and AVIF are ISO boxes too; their brands name images, never video. */
    private static final Set<String> IMAGE_BRANDS = Set.of("heic", "heix", "heim", "heis", "hevc", "hevx",
            "mif1", "msf1", "avif", "avis");
    private static final byte[] EBML = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};
    private static final byte[] ID3 = ascii("ID3");
    private static final int ID3_HEADER = 10;
    private static final byte[] OGG_S = ascii("OggS");
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte[] WEBVTT = ascii("WEBVTT");

    private final String extension;

    AvKind(String extension) {
        this.extension = extension;
    }

    /** The extension a file of this kind is stored under. */
    public String extension() {
        return extension;
    }

    /** The canonical stored type, as {@link MediaKinds} gives it for {@link #extension()}. */
    public String contentType() {
        return MediaKinds.canonicalType(null, "media." + extension);
    }

    /** True for video and audio, which take the video and audio limit; captions take the file limit. */
    public boolean isAv() {
        return MediaKinds.isAv(contentType(), null);
    }

    /**
     * The kind {@code head} (a body's first bytes, or all of a shorter body) begins as: an ISO {@code ftyp}
     * box at offset 4 (brand {@code M4A }/{@code M4B } is M4A, an image brand is nothing, any other MP4),
     * the EBML magic (WebM), an ID3v2 tag or an MPEG Layer III frame header (MP3), {@code OggS}, or
     * {@code WEBVTT} after an optional byte-order mark and followed by whitespace or the end (captions).
     */
    public static Optional<AvKind> sniff(byte[] head) {
        if (head.length >= 12 && Arrays.equals(head, 4, 8, FTYP, 0, FTYP.length)) {
            String brand = new String(head, 8, 4, StandardCharsets.ISO_8859_1);
            if (IMAGE_BRANDS.contains(brand)) {
                return Optional.empty();
            }
            return Optional.of(AUDIO_BRANDS.contains(brand) ? M4A : MP4);
        }
        if (startsWith(head, 0, EBML)) {
            return Optional.of(WEBM);
        }
        if (isId3(head) || isMpegLayerThree(head)) {
            return Optional.of(MP3);
        }
        if (startsWith(head, 0, OGG_S)) {
            return Optional.of(OGG);
        }
        return isWebVtt(head) ? Optional.of(VTT) : Optional.empty();
    }

    /** An ID3v2 header: "ID3", two version bytes that are never FF, flags, and a size of four 7-bit bytes. */
    private static boolean isId3(byte[] head) {
        if (head.length < ID3_HEADER || !startsWith(head, 0, ID3)) {
            return false;
        }
        if (head[3] == (byte) 0xFF || head[4] == (byte) 0xFF) {
            return false;
        }
        for (int i = 6; i < ID3_HEADER; i++) {
            if ((head[i] & 0x80) != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * An MPEG audio frame header: eleven sync bits, a version that is not the reserved one, Layer III, a
     * bitrate index that is neither free-format nor the bad one, and a sample rate that is not reserved.
     */
    private static boolean isMpegLayerThree(byte[] head) {
        if (head.length < 4 || (head[0] & 0xFF) != 0xFF || (head[1] & 0xE0) != 0xE0) {
            return false;
        }
        int version = (head[1] >> 3) & 0x03;
        int layer = (head[1] >> 1) & 0x03;
        int bitrate = (head[2] >> 4) & 0x0F;
        int sampleRate = (head[2] >> 2) & 0x03;
        return version != 1 && layer == 1 && bitrate != 0 && bitrate != 0x0F && sampleRate != 3;
    }

    private static boolean isWebVtt(byte[] head) {
        int start = startsWith(head, 0, BOM) ? BOM.length : 0;
        if (!startsWith(head, start, WEBVTT)) {
            return false;
        }
        int next = start + WEBVTT.length;
        return next == head.length || head[next] == ' ' || head[next] == '\t' || head[next] == '\n'
                || head[next] == '\r';
    }

    private static boolean startsWith(byte[] head, int offset, byte[] magic) {
        return head.length >= offset + magic.length
                && Arrays.equals(head, offset, offset + magic.length, magic, 0, magic.length);
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
