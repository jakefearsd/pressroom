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
package com.wikantik.pressroom.business.shortcodes;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The document kind of a media file: its content type first, then its extension. */
class DocumentKindTest {

    @Test
    void kindFromTypeThenExtension() {
        assertEquals(DocumentKind.PDF, DocumentKind.of(null, "Report.PDF"));
        assertEquals(DocumentKind.DOCUMENT, DocumentKind.of("application/octet-stream", "letter.docx"));
        assertEquals(DocumentKind.PDF, DocumentKind.of("application/pdf; charset=x", "no-extension"));
        assertEquals(DocumentKind.PDF, DocumentKind.of("APPLICATION/PDF", "whatever.docx"));
        assertEquals(DocumentKind.SPREADSHEET,
                DocumentKind.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "a.bin"));
        assertEquals(DocumentKind.SPREADSHEET, DocumentKind.of("text/csv", "a.csv"));
        assertEquals(DocumentKind.SLIDES,
                DocumentKind.of("application/vnd.openxmlformats-officedocument.presentationml.presentation", null));
        assertEquals(DocumentKind.ARCHIVE, DocumentKind.of("application/zip", "a.zip"));
        assertEquals(DocumentKind.ARCHIVE, DocumentKind.of(null, "backup.tar.gz"));
    }

    @Test
    void unknownOrMissingIsOther() {
        assertEquals(DocumentKind.OTHER, DocumentKind.of(null, null));
        assertEquals(DocumentKind.OTHER, DocumentKind.of("", ""));
        assertEquals(DocumentKind.OTHER, DocumentKind.of("application/x-thing", "thing.xyz"));
        assertEquals(DocumentKind.OTHER, DocumentKind.of(null, "trailingdot."));
        assertEquals(DocumentKind.OTHER, DocumentKind.of(null, ".pdfx"));
    }

    @Test
    void everyKindNamesATokenALabelKeyAndAListedIcon() {
        for (DocumentKind kind : DocumentKind.values()) {
            assertEquals(kind.name().toLowerCase(java.util.Locale.ROOT), kind.token());
            assertEquals("shortcode.file.kind." + kind.token(), kind.labelKey());
            assertTrue(BlockIcons.known(kind.icon()), kind + " icon " + kind.icon());
        }
        assertEquals("file-text", DocumentKind.PDF.icon());
    }
}
