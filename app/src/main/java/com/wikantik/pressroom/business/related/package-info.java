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

/**
 * Picks what a post page offers after the article: the nearest posts and the
 * most related ones of the same blog. Pure: the caller loads candidates and
 * shared-tag counts, and nothing here reads the database. {@code GeoBox} is the
 * cheap latitude/longitude cut a query makes before exact distances are worked out.
 *
 * <p>It also chooses the posts one blog offers from the blogs it lists: a
 * {@link com.wikantik.pressroom.business.related.SimilarityScorer} says how alike two
 * posts are ({@code TfIdfScorer} today; an embedding scorer lands on the same seam),
 * and {@link com.wikantik.pressroom.business.related.MutualMatcher} applies the
 * mutual top-three rule over its scores. Those are pure too; only
 * {@link com.wikantik.pressroom.business.related.RelatedPostsManager} reads the
 * database: it runs them in the background and stores the picks a page reads.
 */
package com.wikantik.pressroom.business.related;
