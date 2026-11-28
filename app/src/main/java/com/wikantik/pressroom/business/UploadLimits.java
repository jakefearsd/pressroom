/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.business;

import java.math.BigDecimal;

import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.util.PressroomConstants;

/**
 * The per-file upload limit, chosen by kind: video and audio answer to {@code uploads.av.maxsize}, everything
 * else (images, documents, captions) to {@code uploads.file.maxsize}. The one place the rule lives; the
 * upload gate and the callers that check before storing both ask here. Bytes are {@code long}: a limit above
 * 2047 MB overflows an {@code int}.
 */
public final class UploadLimits {

    private static final String FILE = "uploads.file.maxsize";
    private static final String AV = "uploads.av.maxsize";
    private static final String DEFAULT_FILE = "25.00";
    private static final String DEFAULT_AV = "90.00";

    private UploadLimits() {
    }

    /** The limit in megabytes that applies to this upload, as the setting is written. */
    public static BigDecimal maxMegabytes(String contentType, String fileName) {
        return MediaKinds.isAv(contentType, fileName) ? megabytes(AV, DEFAULT_AV) : megabytes(FILE, DEFAULT_FILE);
    }

    /** The same limit in bytes. */
    public static long maxBytes(String contentType, String fileName) {
        return toBytes(maxMegabytes(contentType, fileName));
    }

    /** The limit for video and audio, in bytes. */
    public static long maxAvBytes() {
        return toBytes(megabytes(AV, DEFAULT_AV));
    }

    /** The per-file limit for images and documents, in bytes. */
    public static long maxFileBytes() {
        return toBytes(megabytes(FILE, DEFAULT_FILE));
    }

    /** A stored limit, or the shipped default while the runtime configuration has none (not yet loaded). */
    private static BigDecimal megabytes(String name, String shipped) {
        String stored = WebloggerRuntimeConfig.getProperty(name);
        return new BigDecimal(stored == null || stored.isBlank() ? shipped : stored.trim());
    }

    private static long toBytes(BigDecimal megabytes) {
        return (long) (PressroomConstants.ONE_MB_IN_BYTES * megabytes.doubleValue());
    }
}
