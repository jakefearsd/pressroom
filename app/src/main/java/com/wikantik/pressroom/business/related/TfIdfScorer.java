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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TF-IDF cosine over whole posts, reproducing scikit-learn's
 * {@code TfidfVectorizer(sublinear_tf=True, stop_words="english", min_df=2,
 * max_df=0.5, ngram_range=(1, 2))}, because the cutoffs were measured with it.
 *
 * <p>The text is the title three times, the tag names twice, then the post text.
 * It is lower-cased, cut into words of two or more word characters, and cleared
 * of English stop words (English posts only: no stop list is known for another
 * language), and single words and adjacent pairs, paired after the stop words are
 * gone, are the terms. A term in only one post, or in more than half of them, is
 * dropped. The weight is {@code (1 + ln tf) * (ln((1 + n) / (1 + df)) + 1)},
 * normalised to length 1.
 *
 * <p>Java's {@code \w} includes combining marks and Python's does not, so text in
 * scripts that use them splits into words differently from the reference.
 *
 * <p>Vectors are sorted term ids with weights. The {@link Similarities} it returns
 * keeps state between calls and is for one thread, as a match uses it.
 */
public final class TfIdfScorer implements SimilarityScorer {

    private static final String ID = "tfidf-1";
    private static final String ENGLISH = "en";
    private static final Pattern WORD = Pattern.compile("\\b\\w\\w+\\b", Pattern.UNICODE_CHARACTER_CLASS);
    private static final String STOP_WORDS_RESOURCE = "english-stop-words.txt";

    private final double minScore;
    private final double duplicateScore;

    public TfIdfScorer(double minScore, double duplicateScore) {
        this.minScore = minScore;
        this.duplicateScore = duplicateScore;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public double minScore() {
        return minScore;
    }

    @Override
    public double duplicateScore() {
        return duplicateScore;
    }

    @Override
    public Similarities score(List<PostText> corpus) {
        int n = corpus.size();
        // one entry per distinct term of the corpus; a post keeps only references to them and its counts
        Map<String, Term> terms = new HashMap<>();
        List<Counts> counts = new ArrayList<>(n);
        for (PostText post : corpus) {
            counts.add(counts(termCounts(post), terms));
        }
        int kept = 0;
        double maxDocuments = 0.5 * n;
        for (Term term : terms.values()) {
            if (term.documents >= 2 && term.documents <= maxDocuments) {
                term.id = kept++;
                term.idf = Math.log((1.0 + n) / (1.0 + term.documents)) + 1.0;
            }
        }
        Map<String, Vector> byEntry = new HashMap<>();
        for (int i = 0; i < n; i++) {
            byEntry.put(corpus.get(i).entryId(), vector(counts.get(i)));
            counts.set(i, null);
        }
        return new Scores(byEntry, kept);
    }

    /**
     * A post's terms as references into the corpus's terms, in the order of its
     * own count map: the order its vector's length is summed in, which is part of
     * every score to the last bit.
     */
    private static Counts counts(Map<String, Integer> tf, Map<String, Term> terms) {
        Term[] postTerms = new Term[tf.size()];
        int[] postCounts = new int[tf.size()];
        int k = 0;
        for (Map.Entry<String, Integer> entry : tf.entrySet()) {
            Term term = terms.computeIfAbsent(entry.getKey(), t -> new Term());
            term.documents++;
            postTerms[k] = term;
            postCounts[k++] = entry.getValue();
        }
        return new Counts(postTerms, postCounts);
    }

    private static Vector vector(Counts post) {
        Term[] postTerms = post.terms();
        int[] postCounts = post.counts();
        double[] raw = new double[postTerms.length];
        // term id in the high half, the weight's index in the low: sorting these sorts by term id
        long[] byId = new long[postTerms.length];
        int size = 0;
        double norm = 0;
        for (int k = 0; k < postTerms.length; k++) {
            Term term = postTerms[k];
            if (term.id >= 0) {
                double weight = (1.0 + Math.log(postCounts[k])) * term.idf;
                raw[size] = weight;
                byId[size] = (long) term.id << 32 | size;
                size++;
                norm += weight * weight;
            }
        }
        norm = Math.sqrt(norm);
        Arrays.sort(byId, 0, size);
        int[] termIds = new int[size];
        double[] weights = new double[size];
        for (int i = 0; i < size; i++) {
            termIds[i] = (int) (byId[i] >>> 32);
            weights[i] = raw[(int) byId[i]] / norm;
        }
        return new Vector(termIds, weights);
    }

    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-casing and splitting words is the scoring itself, mirroring scikit-learn: "
                    + "the text is only counted, never matched against a security-relevant name.")
    private static Map<String, Integer> termCounts(PostText post) {
        List<String> words = new ArrayList<>();
        Set<String> stop = ENGLISH.equals(post.language()) ? StopWords.ENGLISH : Set.of();
        Matcher matcher = WORD.matcher(document(post).toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String word = matcher.group();
            if (!stop.contains(word)) {
                words.add(word);
            }
        }
        Map<String, Integer> tf = new HashMap<>();
        for (int i = 0; i < words.size(); i++) {
            tf.merge(words.get(i), 1, Integer::sum);
            if (i + 1 < words.size()) {
                tf.merge(words.get(i) + ' ' + words.get(i + 1), 1, Integer::sum);
            }
        }
        return tf;
    }

    private static String document(PostText post) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            parts.add(post.title());
        }
        for (int i = 0; i < 2; i++) {
            parts.addAll(post.tags());
        }
        parts.add(post.text());
        return String.join(" ", parts);
    }

    /** A term of the corpus: in how many posts, and once that is known, its id and idf (id -1: not kept). */
    private static final class Term {
        private int documents;
        private int id = -1;
        private double idf;
    }

    /** A post's terms and how often each occurs in it. */
    private record Counts(Term[] terms, int[] counts) {
    }

    /** A unit-length sparse vector: ascending term ids and their weights. */
    private record Vector(int[] termIds, double[] weights) {
    }

    /**
     * The scores of one corpus. The matcher asks for one post against every post
     * of a blog, then moves on, so the post asked about is spread into a dense
     * row once and each score is a pass over the other post's terms only: no
     * merge of two sparse lists, whose unpredictable branches took most of a
     * large match's time. The sum runs over the same common terms in the same
     * ascending order as the merge did, adding exact zeros in between, so every
     * score is the merge's to the last bit.
     *
     * <p>Keeps the row between calls: for one thread, as a match uses it.
     */
    private static final class Scores implements Similarities {
        private final Map<String, Vector> byEntry;
        /** The weights of {@link #rowOf} by term id; zero everywhere else. */
        private final double[] row;
        /** The entry whose vector is in the row, and that vector. */
        private String rowId;
        private Vector rowOf;

        Scores(Map<String, Vector> byEntry, int terms) {
            this.byEntry = byEntry;
            this.row = new double[terms];
        }

        @Override
        public double between(String entryId, String otherEntryId) {
            Vector a = byEntry.get(entryId);
            Vector b = byEntry.get(otherEntryId);
            if (a == null || b == null) {
                return 0.0;
            }
            if (otherEntryId.equals(rowId)) {
                return gather(a);
            }
            if (!entryId.equals(rowId)) {
                spread(entryId, a);
            }
            return gather(b);
        }

        private void spread(String entryId, Vector v) {
            if (rowOf != null) {
                for (int t : rowOf.termIds()) {
                    row[t] = 0.0;
                }
            }
            int[] termIds = v.termIds();
            double[] weights = v.weights();
            for (int k = 0; k < termIds.length; k++) {
                row[termIds[k]] = weights[k];
            }
            rowId = entryId;
            rowOf = v;
        }

        /** The row's vector dotted with {@code v}; a product of two doubles is the same either way round. */
        private double gather(Vector v) {
            int[] termIds = v.termIds();
            double[] weights = v.weights();
            double sum = 0;
            for (int k = 0; k < termIds.length; k++) {
                sum += row[termIds[k]] * weights[k];
            }
            return sum;
        }
    }

    /** The English stop list, read once from the packaged resource. */
    private static final class StopWords {

        static final Set<String> ENGLISH = load();

        private StopWords() {
        }

        private static Set<String> load() {
            try (InputStream in = TfIdfScorer.class.getResourceAsStream(STOP_WORDS_RESOURCE)) {
                if (in == null) {
                    throw new IllegalStateException("missing resource " + STOP_WORDS_RESOURCE);
                }
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    Set<String> words = new HashSet<>();
                    for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                        if (!line.isBlank()) {
                            words.add(line.strip());
                        }
                    }
                    return Set.copyOf(words);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
