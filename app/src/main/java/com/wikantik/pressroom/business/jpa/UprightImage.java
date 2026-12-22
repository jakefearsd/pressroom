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
package com.wikantik.pressroom.business.jpa;

import java.awt.image.BufferedImage;
import java.io.IOException;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.ExifSupport;
import com.wikantik.pressroom.business.FileContentManager;
import com.wikantik.pressroom.business.ImageDecoding;
import com.wikantik.pressroom.business.RenditionSupport;
import com.wikantik.pressroom.pojos.FileContent;
import com.wikantik.pressroom.pojos.Weblog;

/**
 * A stored photo's pixels the way a viewer sees them.
 *
 * <p>A phone or camera held upright stores a landscape raster and an EXIF
 * Orientation tag. Browsers turn the original by its tag, but Java's decoder
 * hands back the raster as stored. Everything Pressroom derives from a photo
 * (its stored dimensions, thumbnail, renditions, BlurHash, a crop) must start
 * from the turned image, so this is the one way to load it. The original file
 * is never changed.
 *
 * @param pixels the image, turned upright
 * @param source the stored original, for its EXIF details
 */
record UprightImage(BufferedImage pixels, FileContent source) {

    /**
     * @return the image, or null when no installed reader can decode the file
     * @throws ImageDecoding.TooLarge when decoding it would take too much memory
     */
    static UprightImage load(FileContentManager files, Weblog weblog, String mediaFileId)
            throws IOException, WebloggerException {
        FileContent source = files.getFileContent(weblog, mediaFileId);
        BufferedImage raster = ImageDecoding.read(source.getInputStream());
        if (raster == null) {
            return null;
        }
        int orientation = ExifSupport.readOrientation(source.getInputStream());
        return new UprightImage(RenditionSupport.applyOrientation(raster, orientation), source);
    }
}
