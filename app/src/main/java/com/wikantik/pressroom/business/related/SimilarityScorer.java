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

import java.util.List;

/**
 * How alike two posts are. The seam an embedding scorer will land on: the
 * thresholds belong to the scorer, because 0.12 in TF-IDF means nothing to an
 * embedding.
 */
public interface SimilarityScorer {

    /** Stored with each pick and part of the "has anything changed" check, e.g. {@code tfidf-1}. */
    String id();

    /** A score below this is dropped. */
    double minScore();

    /** A score at or above this is a duplicate, and is dropped. */
    double duplicateScore();

    /**
     * Scores every pair of the corpus.
     *
     * @throws ScorerUnavailableException when the scorer cannot run now (a model
     *                                    service that is down); the caller keeps its last picks
     */
    Similarities score(List<PostText> corpus) throws ScorerUnavailableException;
}
