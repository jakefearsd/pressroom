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

package com.wikantik.pressroom.business;

import com.wikantik.pressroom.pojos.Weblog;
import java.io.ByteArrayInputStream;

/**
 * A document's page-one preview: a JPEG stored as the derived sibling file
 * {@code <mediaId>_pv} next to the original, as {@code _sm} and the rendition
 * ladder are. Derived data like the others: it is deleted wherever the
 * original's derived files are (replace, crop, delete), so the file on disk
 * never describes bytes the row no longer has.
 */
public final class PreviewFiles {

    private static final String SUFFIX = "_pv";

    private PreviewFiles() {
    }

    /** The file id of a media file's preview sibling. */
    public static String fileId(String mediaFileId) {
        return mediaFileId + SUFFIX;
    }

    /** True when the media file has a stored preview. */
    public static boolean exists(FileContentManager cmgr, Weblog weblog, String mediaFileId) {
        try {
            cmgr.getFileContent(weblog, fileId(mediaFileId));
            return true;
        } catch (FileNotFoundException | FilePathException e) {
            // no preview (never rendered, or none for this file): not an error
            return false;
        }
    }

    /**
     * Stores the preview JPEG; {@code saveFileContent} writes a temp file and
     * moves it into place, so a reader never sees half a preview.
     */
    public static void write(FileContentManager cmgr, Weblog weblog, String mediaFileId, byte[] jpeg)
            throws FileNotFoundException, FilePathException, FileIOException {
        cmgr.saveFileContent(weblog, fileId(mediaFileId), new ByteArrayInputStream(jpeg));
    }
}
