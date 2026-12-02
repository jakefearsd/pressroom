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

import java.util.ArrayList;
import java.util.List;

/**
 * Where the expanded text of a preview came from, so a block the Markdown
 * step finds in it can be marked with its offset in the text as written.
 *
 * <p>It holds the top-level tag replacements, in order: source
 * {@code [sourceFrom, sourceTo)} became {@code [outFrom, outTo)} of the
 * expanded text (an escape that loses its doubled brackets is one too). Text
 * between replacements is copied as written, so its offsets shift by what the
 * replacements before it gained or lost. It also holds the source that is
 * code: a tag there renders as text, so its output gets no mark.
 *
 * <p>Offsets are UTF-16 code units, as {@link String} counts them. One map
 * serves one render and is not thread-safe.
 */
public final class SourceMap {

    /** sourceFrom, sourceTo, outFrom, outTo. */
    private final List<int[]> replacements = new ArrayList<>();

    /** from, to: source that renders as code. */
    private final List<int[]> code = new ArrayList<>();

    /** Top-level tag replacements, in order: {@code [sourceFrom, sourceTo)} became {@code [outFrom, outTo)}. */
    public void add(int sourceFrom, int sourceTo, int outFrom, int outTo) {
        replacements.add(new int[] {sourceFrom, sourceTo, outFrom, outTo});
    }

    /**
     * The source offset for an offset of the expanded text; inside a
     * replacement, that replacement's sourceFrom.
     */
    public int toSource(int outOffset) {
        int shift = 0;
        for (int[] replacement : replacements) {
            if (outOffset < replacement[2]) {
                break;
            }
            if (outOffset < replacement[3]) {
                return replacement[0];
            }
            shift = replacement[1] - replacement[3];
        }
        return outOffset + shift;
    }

    /** The source {@code [sourceFrom, sourceTo)} renders as code: a tag in it gets no mark. */
    public void skip(int sourceFrom, int sourceTo) {
        code.add(new int[] {sourceFrom, sourceTo});
    }

    /** Whether a tag starting at this source offset is marked: it is not in code. */
    public boolean marks(int sourceOffset) {
        for (int[] range : code) {
            if (sourceOffset >= range[0] && sourceOffset < range[1]) {
                return false;
            }
        }
        return true;
    }
}
