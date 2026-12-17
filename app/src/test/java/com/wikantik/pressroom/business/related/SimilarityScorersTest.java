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

import com.wikantik.pressroom.business.jpa.WebloggerBeanConfig;
import com.wikantik.pressroom.config.ConfigSource;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code related.scorer} chooses the scorer when the tier starts: TF-IDF by
 * default, with its thresholds overridable; anything else stops the start with
 * a message that names the value.
 */
class SimilarityScorersTest {

    @Test
    void tfidfIsTheDefaultWithTheMeasuredThresholds() {
        SimilarityScorer scorer = SimilarityScorers.fromConfig(key -> null);

        assertInstanceOf(TfIdfScorer.class, scorer);
        assertEquals("tfidf-1", scorer.id());
        assertEquals(0.12, scorer.minScore());
        assertEquals(0.60, scorer.duplicateScore());
    }

    @Test
    void theShippedPropertiesChooseTfidf() {
        SimilarityScorer scorer = SimilarityScorers.fromConfig(ConfigSource.staticConfig());

        assertEquals("tfidf-1", scorer.id());
        assertEquals(0.12, scorer.minScore());
        assertEquals(0.60, scorer.duplicateScore());
    }

    @Test
    void theThresholdsCanBeOverridden() {
        SimilarityScorer scorer = SimilarityScorers.fromConfig(config(Map.of("related.scorer", " tfidf ",
                "related.tfidf.minScore", "0.08", "related.tfidf.duplicateScore", "0.7")));

        assertEquals(0.08, scorer.minScore());
        assertEquals(0.7, scorer.duplicateScore());
    }

    @Test
    void anUnknownScorerStopsTheStartAndNamesTheValue() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> SimilarityScorers.fromConfig(config(Map.of("related.scorer", "qwen3"))));

        assertTrue(e.getMessage().contains("related.scorer"), e.getMessage());
        assertTrue(e.getMessage().contains("qwen3"), e.getMessage());
    }

    /** The bean reads the static config through the factory, so an unknown name fails its creation. */
    @Test
    void theBeanIsTheConfiguredScorer() {
        assertEquals("tfidf-1", new WebloggerBeanConfig().similarityScorer().id());
    }

    @Test
    void aThresholdThatIsNotANumberOrOutOfOrderStopsTheStart() {
        IllegalStateException notANumber = assertThrows(IllegalStateException.class,
                () -> SimilarityScorers.fromConfig(config(Map.of("related.tfidf.minScore", "low"))));
        assertTrue(notANumber.getMessage().contains("related.tfidf.minScore"), notANumber.getMessage());
        assertTrue(notANumber.getMessage().contains("low"), notANumber.getMessage());

        IllegalStateException order = assertThrows(IllegalStateException.class,
                () -> SimilarityScorers.fromConfig(config(Map.of("related.tfidf.minScore", "0.7"))));
        assertTrue(order.getMessage().contains("0.7"), order.getMessage());
    }

    private static ConfigSource config(Map<String, String> values) {
        return values::get;
    }
}
