package com.wikantik.pressroom.business.fetch;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import com.wikantik.pressroom.business.MediaKinds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Leading-bytes recognition of the video, audio and caption files an import takes, near misses included. */
class AvKindTest {

    private static byte[] latin1(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static Optional<AvKind> sniff(byte[] head) {
        return AvKind.sniff(head);
    }

    /** Each kind's type and extension are MediaKinds' own: the extension maps back to the type. */
    @ParameterizedTest
    @EnumSource(AvKind.class)
    void typesAndExtensionsComeFromMediaKinds(AvKind kind) {
        assertEquals(MediaKinds.canonicalType(null, "x." + kind.extension()), kind.contentType());
        assertEquals(MediaKinds.isAv(kind.contentType(), null), kind.isAv());
    }

    @Test
    void onlyCaptionsAreNotAudioOrVideo() {
        for (AvKind kind : AvKind.values()) {
            assertEquals(kind != AvKind.VTT, kind.isAv(), kind.name());
        }
    }

    @Test
    void isoBoxesAreMp4OrM4aByBrand() {
        assertEquals(Optional.of(AvKind.MP4), sniff(latin1("\0\0\0\u0018ftypisom\0\0\0\0")));
        assertEquals(Optional.of(AvKind.MP4), sniff(latin1("\0\0\0\u0018ftypmp42")));
        assertEquals(Optional.of(AvKind.M4A), sniff(latin1("\0\0\0\u0018ftypM4A ")));
        assertEquals(Optional.of(AvKind.M4A), sniff(latin1("\0\0\0\u0018ftypM4B ")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis"})
    void imageBrandsAreNotVideo(String brand) {
        assertEquals(Optional.empty(), sniff(latin1("\0\0\0\u0018ftyp" + brand)));
    }

    @Test
    void anIsoBoxNeedsFtypAtOffsetFourAndABrand() {
        assertEquals(Optional.empty(), sniff(latin1("ftypisom\0\0\0\0")));
        assertEquals(Optional.empty(), sniff(latin1("\0\0\0\u0018ftypiso")));
        assertEquals(Optional.empty(), sniff(latin1("\0\0\0\u0018moovisom")));
    }

    @Test
    void ebmlIsWebmAndOggSIsOgg() {
        assertEquals(Optional.of(AvKind.WEBM), sniff(bytes(0x1A, 0x45, 0xDF, 0xA3)));
        assertEquals(Optional.empty(), sniff(bytes(0x1A, 0x45, 0xDF)));
        assertEquals(Optional.of(AvKind.OGG), sniff(latin1("OggS")));
        assertEquals(Optional.empty(), sniff(latin1("Ogg")));
    }

    @Test
    void anId3TagIsMp3WhenItsHeaderIsPlausible() {
        assertEquals(Optional.of(AvKind.MP3), sniff(latin1("ID3\u0004\0\0\0\0\u0001\u007F")));
        assertEquals(Optional.empty(), sniff(latin1("ID3\u0004\0\0\0\0\u0001")), "shorter than a tag header");
        assertEquals(Optional.empty(), sniff(latin1("ID3ÿ\0\0\0\0\0\0")), "a version byte of FF");
        assertEquals(Optional.empty(), sniff(latin1("ID3\u0004ÿ\0\0\0\0\0")), "a revision byte of FF");
        assertEquals(Optional.empty(), sniff(latin1("ID3\u0004\0\0\u0080\0\0\0")), "a size byte over 7 bits");
        assertEquals(Optional.empty(), sniff(latin1("ID3\u0004\0\0\0\0\0\u0080")), "the last size byte over 7 bits");
    }

    @Test
    void anMpegLayerThreeFrameIsMp3() {
        assertEquals(Optional.of(AvKind.MP3), sniff(bytes(0xFF, 0xFB, 0x90, 0x64)), "MPEG-1 Layer III");
        assertEquals(Optional.of(AvKind.MP3), sniff(bytes(0xFF, 0xF3, 0x48, 0xC4)), "MPEG-2 Layer III");
        assertEquals(Optional.of(AvKind.MP3), sniff(bytes(0xFF, 0xE3, 0x18, 0xC4)), "MPEG-2.5 Layer III");
    }

    @Test
    void aFrameSyncWithAnImplausibleHeaderIsNotMp3() {
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xFB, 0x90)), "shorter than a frame header");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0)), "a JPEG");
        assertEquals(Optional.empty(), sniff(bytes(0xFE, 0xFB, 0x90, 0x64)), "no sync in the first byte");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xEB, 0x90, 0x64)), "the reserved version");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xF1, 0x50, 0x80)), "AAC ADTS: layer bits 00");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xFD, 0x90, 0x64)), "Layer II, not Layer III");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xFB, 0xF0, 0x64)), "the bad bitrate index");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xFB, 0x00, 0x64)), "the free-format bitrate");
        assertEquals(Optional.empty(), sniff(bytes(0xFF, 0xFB, 0x9C, 0x64)), "the reserved sample rate");
    }

    @Test
    void webvttFollowedByWhitespaceOrNothingIsCaptions() {
        for (String text : new String[] {"WEBVTT", "WEBVTT\n", "WEBVTT\r\n", "WEBVTT Title\n", "WEBVTT\tx",
            "﻿WEBVTT\n"}) {
            assertEquals(Optional.of(AvKind.VTT), sniff(text.getBytes(StandardCharsets.UTF_8)), text);
        }
        for (String text : new String[] {"WEBVTTX\n", "WEBVT", "webvtt\n", " WEBVTT\n", "﻿WEBVT"}) {
            assertEquals(Optional.empty(), sniff(text.getBytes(StandardCharsets.UTF_8)), text);
        }
    }

    @Test
    void nothingElseIsRecognised() {
        assertEquals(Optional.empty(), sniff(new byte[0]));
        assertEquals(Optional.empty(), sniff(latin1("%PDF-1.7")));
        assertEquals(Optional.empty(), sniff(latin1("<!doctype html>")));
        assertEquals(Optional.empty(), sniff(latin1("MZ\u0090\0")));
        byte[] zeros = new byte[64];
        assertFalse(sniff(zeros).isPresent());
        assertTrue(sniff(Arrays.copyOf(latin1("OggS"), 64)).isPresent());
    }
}
