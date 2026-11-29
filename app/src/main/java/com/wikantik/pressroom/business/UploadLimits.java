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
import java.math.RoundingMode;

import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.util.PressroomConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The per-file upload limit, chosen by kind: video and audio answer to {@code uploads.av.maxsize}, everything
 * else (images, documents, captions) to {@code uploads.file.maxsize}. The one place the rule lives; the
 * upload gate and the callers that check before storing both ask here. Bytes are {@code long}: a limit above
 * 2047 MB overflows an {@code int}.
 *
 * <p>The video and audio limit never exceeds {@link #MULTIPART_CAP_BYTES}, the largest file the server's
 * multipart parser takes: above it a setting could not be met, so the limit applied and reported is the
 * smaller of the two (and Global Config refuses to store a larger one). A stored value that is not a number
 * reads as the shipped default.
 */
public final class UploadLimits {

    /**
     * The largest file Spring's multipart parser accepts: {@code spring.servlet.multipart.max-file-size} and
     * {@code max-request-size} in application.properties (UploadLimitDefaultsTest pins them to this).
     */
    public static final long MULTIPART_CAP_BYTES = 1_000_000_000L;

    /** {@link #MULTIPART_CAP_BYTES} in megabytes, rounded down to the settings' two places: 953.67. */
    public static final BigDecimal MULTIPART_CAP_MEGABYTES = BigDecimal.valueOf(MULTIPART_CAP_BYTES)
            .divide(BigDecimal.valueOf(PressroomConstants.ONE_MB_IN_BYTES), 2, RoundingMode.DOWN);

    /** The name of the video and audio limit. */
    public static final String AV = "uploads.av.maxsize";
    private static final String FILE = "uploads.file.maxsize";
    private static final String DEFAULT_FILE = "25.00";
    private static final String DEFAULT_AV = "90.00";
    private static final Logger LOG = LoggerFactory.getLogger(UploadLimits.class);

    private UploadLimits() {
    }

    /** The limit in megabytes that applies to this upload, as the setting is written (or the cap). */
    public static BigDecimal maxMegabytes(String contentType, String fileName) {
        return MediaKinds.isAv(contentType, fileName) ? avMegabytes() : megabytes(FILE, DEFAULT_FILE);
    }

    /** The same limit in bytes. */
    public static long maxBytes(String contentType, String fileName) {
        return toBytes(maxMegabytes(contentType, fileName));
    }

    /** The limit for video and audio, in bytes, at most the multipart cap. */
    public static long maxAvBytes() {
        return toBytes(avMegabytes());
    }

    /** The per-file limit for images and documents, in bytes. */
    public static long maxFileBytes() {
        return toBytes(megabytes(FILE, DEFAULT_FILE));
    }

    private static BigDecimal avMegabytes() {
        BigDecimal setting = megabytes(AV, DEFAULT_AV);
        return setting.compareTo(MULTIPART_CAP_MEGABYTES) > 0 ? MULTIPART_CAP_MEGABYTES : setting;
    }

    /**
     * A stored limit, or the shipped default while the runtime configuration has none (not yet loaded) or
     * holds something that is not a number (the settings screen and the API refuse one; a hand edit could not).
     */
    private static BigDecimal megabytes(String name, String shipped) {
        String stored = WebloggerRuntimeConfig.getProperty(name);
        if (stored == null || stored.isBlank()) {
            return new BigDecimal(shipped);
        }
        try {
            return new BigDecimal(stored.trim());
        } catch (NumberFormatException e) {
            LOG.warn("{} holds {}, which is not a number; using the default {} MB", name, stored, shipped);
            return new BigDecimal(shipped);
        }
    }

    private static long toBytes(BigDecimal megabytes) {
        return (long) (PressroomConstants.ONE_MB_IN_BYTES * megabytes.doubleValue());
    }
}
