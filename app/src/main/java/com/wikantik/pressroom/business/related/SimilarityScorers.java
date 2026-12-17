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

package com.wikantik.pressroom.business.related;

import com.wikantik.pressroom.config.ConfigSource;

/**
 * The scorer {@code related.scorer} names, built once when the tier starts. A
 * new scorer is a class beside {@link TfIdfScorer} and a name here (spec
 * 2026-12-17, "The seam"). One that keeps its own vectors in the database also
 * needs the persistence strategy, which this factory is not given today: then
 * it takes the strategy, and the bean method that calls it
 * ({@code WebloggerBeanConfig.similarityScorer}) passes it in. Storage of the
 * picks, the matcher, pages, settings and the API do not change.
 */
public final class SimilarityScorers {

    /** The property that names the scorer. */
    public static final String SCORER = "related.scorer";
    /** TF-IDF's minimum score, overriding {@link #TFIDF_MIN_SCORE}. */
    public static final String TFIDF_MIN = "related.tfidf.minScore";
    /** TF-IDF's duplicate limit, overriding {@link #TFIDF_DUPLICATE_SCORE}. */
    public static final String TFIDF_DUPLICATE = "related.tfidf.duplicateScore";

    /** The cutoffs measured with the reference scorer (spec, "Evidence"). */
    static final double TFIDF_MIN_SCORE = 0.12;
    static final double TFIDF_DUPLICATE_SCORE = 0.60;

    private static final String TFIDF = "tfidf";

    private SimilarityScorers() {
    }

    /**
     * @throws IllegalStateException when {@code related.scorer} names no known
     *         scorer, or a threshold is not a number or not below the duplicate
     *         limit: the tier does not start, and the message names the value
     */
    public static SimilarityScorer fromConfig(ConfigSource config) {
        String name = config.raw(SCORER);
        String chosen = name == null || name.isBlank() ? TFIDF : name.trim();
        if (!TFIDF.equals(chosen)) {
            throw new IllegalStateException(SCORER + " is '" + name + "', which names no scorer; the one known is '"
                    + TFIDF + "'");
        }
        double min = number(config, TFIDF_MIN, TFIDF_MIN_SCORE);
        double duplicate = number(config, TFIDF_DUPLICATE, TFIDF_DUPLICATE_SCORE);
        if (min >= duplicate) {
            throw new IllegalStateException(TFIDF_MIN + " (" + min + ") must be below " + TFIDF_DUPLICATE
                    + " (" + duplicate + ")");
        }
        return new TfIdfScorer(min, duplicate);
    }

    private static double number(ConfigSource config, String key, double fallback) {
        String value = config.raw(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            double parsed = Double.parseDouble(value.trim());
            if (Double.isFinite(parsed)) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            throw new IllegalStateException(key + " is '" + value + "', which is not a number", e);
        }
        throw new IllegalStateException(key + " is '" + value + "', which is not a finite number");
    }
}
