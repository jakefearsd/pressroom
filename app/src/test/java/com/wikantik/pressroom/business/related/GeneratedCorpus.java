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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Posts made up for measuring and checking the match, the same for one seed.
 * Each post is Markdown paragraphs: 45% English stop words, 35% from a
 * 20,000-word vocabulary and 20% from one of its blog's topics, all drawn on a
 * Zipf curve (the second most common word half as often as the first), so a
 * few words are everywhere and most are rare, as in real text. It has a title
 * and three tags from its topic. Blog {@code i} writes on topics {@code i} to
 * {@code i + 3} of 60, so a blog shares three topics with the next blog, two
 * with the one after and one with the third: listing those three gives the
 * matcher real matches to find.
 */
final class GeneratedCorpus {

    static final int VOCABULARY = 20_000;
    static final int TOPICS = 60;
    static final int TOPIC_WORDS = 200;
    static final int TOPICS_PER_BLOG = 4;

    /** One made-up post. {@code blog} counts from 0. */
    record Post(int blog, int index, String title, List<String> tags, String markdown) {

        String entryId() {
            return "b%02d-p%04d".formatted(blog, index);
        }

        String weblogId() {
            return "blog-%02d".formatted(blog);
        }
    }

    /** Early enough that no post is in the future, which would make a published post scheduled. */
    private static final Instant BASE = Instant.parse("2020-01-01T00:00:00Z");

    private final Random random;
    private final List<String> stopWords;
    private final Zipf stopCurve;
    private final Zipf vocabularyCurve;
    private final Zipf topicCurve;

    GeneratedCorpus(long seed) {
        random = new Random(seed);
        stopWords = stopWords();
        stopCurve = new Zipf(stopWords.size());
        vocabularyCurve = new Zipf(VOCABULARY);
        topicCurve = new Zipf(TOPIC_WORDS);
    }

    /** {@code blogs} blogs of {@code postsPerBlog} posts of about {@code words} words. */
    List<Post> posts(int blogs, int postsPerBlog, int words) {
        List<Post> posts = new ArrayList<>(blogs * postsPerBlog);
        for (int blog = 0; blog < blogs; blog++) {
            for (int i = 0; i < postsPerBlog; i++) {
                posts.add(post(blog, i, words));
            }
        }
        return posts;
    }

    /** The scorer's view of the posts, as the manager would hand them over (all English). */
    static List<PostText> texts(List<Post> posts) {
        List<PostText> texts = new ArrayList<>(posts.size());
        for (Post p : posts) {
            Instant at = published(p);
            texts.add(new PostText(p.entryId(), p.weblogId(), "en", p.title(), p.tags(), p.markdown(), at, at));
        }
        return texts;
    }

    /** An hour apart within a blog, a blog's posts after the last blog's. */
    static Instant published(Post p) {
        return BASE.plusSeconds(3600L * (p.blog() * 1000L + p.index()));
    }

    /** Each blog lists the next {@code count} blogs, wrapping round; with two blogs, each lists the other. */
    static Map<String, Set<String>> listings(int blogs, int count) {
        Map<String, Set<String>> listings = new HashMap<>();
        for (int blog = 0; blog < blogs; blog++) {
            Set<String> listed = new LinkedHashSet<>();
            for (int k = 1; k <= Math.min(count, blogs - 1); k++) {
                listed.add("blog-%02d".formatted((blog + k) % blogs));
            }
            listings.put("blog-%02d".formatted(blog), Set.copyOf(listed));
        }
        return listings;
    }

    private Post post(int blog, int index, int words) {
        int topic = (blog + random.nextInt(TOPICS_PER_BLOG)) % TOPICS;
        List<String> title = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            title.add(i % 2 == 0 ? topicWord(topic) : vocabularyWord());
        }
        Set<String> tags = new LinkedHashSet<>();
        while (tags.size() < 3) {
            tags.add(topicWord(topic));
        }
        StringBuilder text = new StringBuilder(words * 9);
        int sentence = 0;
        int sentenceLength = 8 + random.nextInt(14);
        for (int i = 0; i < words; i++) {
            double roll = random.nextDouble();
            String word = roll < 0.45 ? stopWords.get(stopCurve.next(random))
                    : roll < 0.80 ? vocabularyWord() : topicWord(topic);
            if (sentence == 0) {
                text.append(Character.toUpperCase(word.charAt(0))).append(word, 1, word.length());
            } else {
                text.append(' ').append(word);
            }
            if (++sentence == sentenceLength) {
                boolean paragraph = random.nextInt(6) == 0;
                text.append(paragraph ? ".\n\n" : ". ");
                sentence = 0;
                sentenceLength = 8 + random.nextInt(14);
            }
        }
        text.append('.');
        String titleText = String.join(" ", title);
        return new Post(blog, index, Character.toUpperCase(titleText.charAt(0)) + titleText.substring(1),
                List.copyOf(tags), text.toString());
    }

    private String vocabularyWord() {
        return word(vocabularyCurve.next(random), 'v');
    }

    private String topicWord(int topic) {
        return word(topic * TOPIC_WORDS + topicCurve.next(random), 't');
    }

    private static final String CONSONANTS = "bdfgklmnprstvz";
    private static final String VOWELS = "aeiou";

    /** A made-up word for a number: never an English stop word, never shared between the two kinds. */
    private static String word(int n, char kind) {
        StringBuilder w = new StringBuilder().append(kind);
        int rest = n;
        do {
            w.append(CONSONANTS.charAt(rest % CONSONANTS.length()));
            rest /= CONSONANTS.length();
            w.append(VOWELS.charAt(rest % VOWELS.length()));
            rest /= VOWELS.length();
        } while (rest > 0);
        return w.toString();
    }

    /** The scorer's packaged English stop list. */
    static List<String> stopWords() {
        try (InputStream in = TfIdfScorer.class.getResourceAsStream("english-stop-words.txt")) {
            if (in == null) {
                throw new IllegalStateException("missing english-stop-words.txt");
            }
            List<String> words = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    if (!line.isBlank()) {
                        words.add(line.strip());
                    }
                }
            }
            return words;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Ranks 0 to n - 1, rank r drawn with weight 1 / (r + 1). */
    private static final class Zipf {
        private final double[] cumulative;

        Zipf(int n) {
            cumulative = new double[n];
            double sum = 0;
            for (int r = 0; r < n; r++) {
                sum += 1.0 / (r + 1);
                cumulative[r] = sum;
            }
            for (int r = 0; r < n; r++) {
                cumulative[r] /= sum;
            }
        }

        int next(Random random) {
            int at = Arrays.binarySearch(cumulative, random.nextDouble());
            return Math.min(at >= 0 ? at : -at - 1, cumulative.length - 1);
        }
    }
}
