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
package com.wikantik.pressroom.pojos;

import java.util.Locale;
import java.util.Optional;

/**
 * A blog's site-theme look (sites phase 2): five closed lists, each stored as
 * the enum name in a {@code weblog.site_*} column. Nothing is free-form. A
 * stored value outside its list reads as that list's default and never fails
 * a render; input is parsed strictly by the rules.
 *
 * @param palette the colour set
 * @param typePair the heading and body fonts
 * @param header the header layout
 * @param density the vertical rhythm
 * @param images the image corner treatment
 */
public final class SiteSettings {

    private final Palette palette;
    private final TypePair typePair;
    private final HeaderStyle header;
    private final Density density;
    private final ImageStyle images;

    public SiteSettings(Palette palette, TypePair typePair, HeaderStyle header, Density density,
                        ImageStyle images) {
        this.palette = palette;
        this.typePair = typePair;
        this.header = header;
        this.density = density;
        this.images = images;
    }

    public Palette palette() {
        return palette;
    }

    public TypePair typePair() {
        return typePair;
    }

    public HeaderStyle header() {
        return header;
    }

    public Density density() {
        return density;
    }

    public ImageStyle images() {
        return images;
    }

    /** The colour sets; SLATE and EMBER are the dark ones. */
    public enum Palette {
        CHALK, HARBOR, LINEN, SAGE, PLUM, NEWSPRINT, SLATE, EMBER;

        public boolean isDark() {
            return this == SLATE || this == EMBER;
        }

        public static Palette of(String stored) {
            return parse(stored).orElse(CHALK);
        }

        public static Optional<Palette> parse(String input) {
            return StoredEnums.parse(values(), input);
        }
    }

    /** The font pairs. */
    public enum TypePair {
        SYSTEM, STUDIO, EDITORIAL, PLEX, GALLERY, WARM;

        public static TypePair of(String stored) {
            return parse(stored).orElse(SYSTEM);
        }

        public static Optional<TypePair> parse(String input) {
            return StoredEnums.parse(values(), input);
        }
    }

    /** The header layouts. */
    public enum HeaderStyle {
        INLINE, CENTRED, MINIMAL;

        public static HeaderStyle of(String stored) {
            return parse(stored).orElse(INLINE);
        }

        public static Optional<HeaderStyle> parse(String input) {
            return StoredEnums.parse(values(), input);
        }
    }

    /** The vertical rhythm. */
    public enum Density {
        COMFORTABLE, COMPACT;

        public static Density of(String stored) {
            return parse(stored).orElse(COMFORTABLE);
        }

        public static Optional<Density> parse(String input) {
            return StoredEnums.parse(values(), input);
        }
    }

    /** Image corners. */
    public enum ImageStyle {
        ROUNDED, SQUARE;

        public static ImageStyle of(String stored) {
            return parse(stored).orElse(ROUNDED);
        }

        public static Optional<ImageStyle> parse(String input) {
            return StoredEnums.parse(values(), input);
        }
    }

    /**
     * The body classes the site stylesheet reads: palette, type pair and
     * header always, then {@code st-compact} and {@code st-square} only off
     * their defaults.
     */
    public String siteClasses() {
        StringBuilder classes = new StringBuilder(96)
                .append("st-pal-").append(palette.name().toLowerCase(Locale.ROOT))
                .append(" st-tp-").append(typePair.name().toLowerCase(Locale.ROOT))
                .append(" st-hd-").append(header.name().toLowerCase(Locale.ROOT));
        if (density == Density.COMPACT) {
            classes.append(" st-compact");
        }
        if (images == ImageStyle.SQUARE) {
            classes.append(" st-square");
        }
        return classes.toString();
    }
}
