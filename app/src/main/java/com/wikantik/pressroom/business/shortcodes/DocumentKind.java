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

import java.util.Locale;
import java.util.Map;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

/**
 * What a downloadable file is, in the five words an author knows: the
 * {@code [file]} card shows its icon and label. The content type decides
 * first (parameters and case folded), then the file name's last extension;
 * anything else is {@link #OTHER}.
 */
enum DocumentKind {
    PDF("file-text"),
    DOCUMENT("file-text"),
    SPREADSHEET("chart-bar"),
    SLIDES("laptop"),
    ARCHIVE("database"),
    OTHER("download");

    private static final Map<String, DocumentKind> BY_TYPE = Map.ofEntries(
            Map.entry("application/pdf", PDF),
            Map.entry("application/msword", DOCUMENT),
            Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document", DOCUMENT),
            Map.entry("application/vnd.oasis.opendocument.text", DOCUMENT),
            Map.entry("application/rtf", DOCUMENT),
            Map.entry("text/rtf", DOCUMENT),
            Map.entry("application/vnd.ms-excel", SPREADSHEET),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", SPREADSHEET),
            Map.entry("application/vnd.oasis.opendocument.spreadsheet", SPREADSHEET),
            Map.entry("text/csv", SPREADSHEET),
            Map.entry("application/vnd.ms-powerpoint", SLIDES),
            Map.entry("application/vnd.openxmlformats-officedocument.presentationml.presentation", SLIDES),
            Map.entry("application/vnd.oasis.opendocument.presentation", SLIDES),
            Map.entry("application/zip", ARCHIVE),
            Map.entry("application/x-zip-compressed", ARCHIVE),
            Map.entry("application/gzip", ARCHIVE),
            Map.entry("application/x-gzip", ARCHIVE),
            Map.entry("application/x-tar", ARCHIVE),
            Map.entry("application/x-7z-compressed", ARCHIVE),
            Map.entry("application/vnd.rar", ARCHIVE),
            Map.entry("application/x-rar-compressed", ARCHIVE));

    private static final Map<String, DocumentKind> BY_EXTENSION = Map.ofEntries(
            Map.entry("pdf", PDF),
            Map.entry("doc", DOCUMENT), Map.entry("docx", DOCUMENT), Map.entry("odt", DOCUMENT),
            Map.entry("rtf", DOCUMENT), Map.entry("txt", DOCUMENT),
            Map.entry("xls", SPREADSHEET), Map.entry("xlsx", SPREADSHEET), Map.entry("ods", SPREADSHEET),
            Map.entry("csv", SPREADSHEET),
            Map.entry("ppt", SLIDES), Map.entry("pptx", SLIDES), Map.entry("odp", SLIDES),
            Map.entry("zip", ARCHIVE), Map.entry("gz", ARCHIVE), Map.entry("tgz", ARCHIVE),
            Map.entry("tar", ARCHIVE), Map.entry("7z", ARCHIVE), Map.entry("rar", ARCHIVE));

    private final String icon;

    DocumentKind(String icon) {
        this.icon = icon;
    }

    /** The kind of a file from its content type, else its extension; unknown or null is {@link #OTHER}. */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Folds a stored content type and a file extension to lower case only to pick a card's "
                    + "icon and label from two closed lists. It decides nothing about access or serving "
                    + "(MediaResponseHeaders does, from the stored type as written), and a non-ASCII fold onto "
                    + "a listed key (KELVIN SIGN to k) can only choose another icon.")
    static DocumentKind of(String contentType, String fileName) {
        if (contentType != null) {
            int semicolon = contentType.indexOf(';');
            String type = (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).strip()
                    .toLowerCase(Locale.ROOT);
            DocumentKind byType = BY_TYPE.get(type);
            if (byType != null) {
                return byType;
            }
        }
        if (fileName != null) {
            int dot = fileName.lastIndexOf('.');
            if (dot >= 0) {
                return BY_EXTENSION.getOrDefault(fileName.substring(dot + 1).strip().toLowerCase(Locale.ROOT), OTHER);
            }
        }
        return OTHER;
    }

    /** The lower-case class and test token: {@code pdf}, {@code document}, ... */
    String token() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The message key of the type label, written out so the key scan sees every one. */
    String labelKey() {
        return switch (this) {
            case PDF -> "shortcode.file.kind.pdf";
            case DOCUMENT -> "shortcode.file.kind.document";
            case SPREADSHEET -> "shortcode.file.kind.spreadsheet";
            case SLIDES -> "shortcode.file.kind.slides";
            case ARCHIVE -> "shortcode.file.kind.archive";
            case OTHER -> "shortcode.file.kind.other";
        };
    }

    /** The block icon name (listed in {@code block-icons.txt}) for the card's thumbnail. */
    String icon() {
        return icon;
    }
}
