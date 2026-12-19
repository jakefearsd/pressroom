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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Timestamp;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;

import jdk.jfr.Configuration;
import jdk.jfr.Recording;

/**
 * Times the related-blogs match on generated posts ({@link GeneratedCorpus}).
 * Run by hand, never by the build: surefire runs only classes named
 * {@code *Test}, and this one also needs {@code related.benchmark} set to the
 * directory its results and recordings go to. From the repository root, with
 * nothing else building in this tree:
 *
 * <pre>
 * mvn -ntp -pl app test -Dtest=RelatedMatchBenchmark -Dsurefire.failIfNoSpecifiedTests=false \
 *     -Djacoco.skip=true -DargLine="-Xmx1g -Drelated.benchmark=/tmp/related-bench -Drelated.benchmark.jfr=true"
 * </pre>
 *
 * <p>{@code -Dtest=RelatedMatchBenchmark#scorerAndMatcher} runs the in-memory
 * part only ({@code #wholeMatch} the database part). {@code related.benchmark.jfr=true}
 * records each part with Flight Recorder's {@code profile} settings
 * ({@code jfr view hot-methods x.jfr}, {@code jfr view allocation-by-site x.jfr}).
 * Results are appended to {@code results.txt} in that directory, labelled with
 * {@code related.benchmark.label}. Heap is the sum of the heap pools' peaks
 * after a reset, which counts garbage and so overstates what is live.
 */
@EnabledIfSystemProperty(named = "related.benchmark", matches = ".+")
class RelatedMatchBenchmark {

    private static final int WORDS = 1_500;
    private static final double MIN = 0.12;
    private static final double DUPLICATE = 0.60;

    private final Path out = Path.of(System.getProperty("related.benchmark", "."));
    private final boolean jfr = Boolean.getBoolean("related.benchmark.jfr");
    private final String label = System.getProperty("related.benchmark.label", "");
    private final int runs = Integer.getInteger("related.benchmark.runs", 3);

    // ------------------------------------------------------------ scorer and matcher alone

    @Test
    void scorerAndMatcher() throws Exception {
        Files.createDirectories(out);
        inMemory("350 posts, 10 blogs of 35, each lists 3", 10, 35, 3);
        inMemory("2,000 posts, 20 blogs of 100, each lists 3", 20, 100, 3);
        inMemory("2,000 posts, 2 blogs of 1,000, listing each other", 2, 1_000, 1);
    }

    private void inMemory(String shape, int blogs, int postsPerBlog, int listed) throws Exception {
        List<PostText> corpus = GeneratedCorpus.texts(new GeneratedCorpus(42).posts(blogs, postsPerBlog, WORDS));
        Map<String, Set<String>> listings = GeneratedCorpus.listings(blogs, listed);
        try (Recording recording = record()) {
            for (int run = 1; run <= runs; run++) {
                Timed scorer = new Timed(new TfIdfScorer(MIN, DUPLICATE));
                gc();
                long start = System.nanoTime();
                Map<String, List<MutualMatcher.Pick>> picks = MutualMatcher.match(corpus, listings, scorer);
                long end = System.nanoTime();
                long heap = peakHeap();
                int links = picks.values().stream().mapToInt(List::size).sum();
                report("in memory | %s | run %d | score %s | match %s | total %s | %d posts with picks, %d picks"
                        + " | peak heap %d MB | picks digest %s", shape, run, s(scorer.end - scorer.start),
                        s(end - scorer.end), s(end - start), picks.size(), links, heap, digest(picks));
            }
            save(recording, "memory-" + blogs + "x" + postsPerBlog);
        }
    }

    // ------------------------------------------------------------ the whole match against the database

    @Test
    void wholeMatch() throws Exception {
        Files.createDirectories(out);
        TestUtils.setupWeblogger();
        assertTrue(weblogger().getThreadManager().awaitBackgroundIdle(60, TimeUnit.SECONDS));
        User user = TestUtils.setupUser("relbench");
        TestUtils.endSession(true);
        try {
            againstTheDatabase(user, 10, 35);
            againstTheDatabase(user, 20, 100);
        } finally {
            TestUtils.teardownUser(user.getUserName());
            TestUtils.endSession(true);
        }
    }

    private void againstTheDatabase(User user, int blogs, int postsPerBlog) throws Exception {
        String shape = (blogs * postsPerBlog) + " posts, " + blogs + " blogs of " + postsPerBlog + ", each lists 3";
        List<String> blogIds = new ArrayList<>();
        try {
            List<String> entryIds = seed(user, blogs, postsPerBlog, blogIds);
            Phases phases = new Phases();
            JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), phases.watch(strategy()),
                    phases.timed(new TfIdfScorer(MIN, DUPLICATE)), phases.rendering(), Runnable::run, () -> { });
            try (Recording recording = record()) {
                strategy().getEntityManager(false).getEntityManagerFactory().getCache().evictAll();
                TestUtils.endSession(true);
                phases.run(manager, "first after a restart, cold caches", shape);

                WeblogEntry edited = entries().getWeblogEntry(entryIds.get(entryIds.size() / 2));
                edited.setText(edited.getText() + "\n\nAn edit.");
                entries().saveWeblogEntry(edited);
                TestUtils.endSession(true);
                phases.run(manager, "one post edited", shape);

                phases.run(manager, "nothing changed", shape);
                save(recording, "db-" + blogs * postsPerBlog);
            }
        } finally {
            TestUtils.endSession(false);
            for (String id : blogIds) {
                TestUtils.teardownWeblog(id);
            }
            TestUtils.endSession(true);
        }
    }

    private List<String> seed(User user, int blogs, int postsPerBlog, List<String> blogIds) throws Exception {
        long start = System.nanoTime();
        List<Weblog> weblogs = new ArrayList<>();
        for (int b = 0; b < blogs; b++) {
            Weblog weblog = TestUtils.setupWeblog("relbench_%02d_%d".formatted(b, postsPerBlog), user);
            blogIds.add(weblog.getId());
            weblogs.add(weblog);
        }
        TestUtils.endSession(true);
        List<String> entryIds = new ArrayList<>();
        int count = 0;
        for (GeneratedCorpus.Post post : new GeneratedCorpus(42).posts(blogs, postsPerBlog, WORDS)) {
            Weblog weblog = weblogger().getWeblogManager().getWeblog(blogIds.get(post.blog()));
            WeblogEntry e = new WeblogEntry();
            e.setTitle(post.title());
            e.setText(post.markdown());
            e.setAnchor(post.entryId());
            Timestamp at = Timestamp.from(GeneratedCorpus.published(post));
            e.setPubTime(at);
            e.setUpdateTime(at);
            e.setStatus(PubStatus.PUBLISHED);
            e.setWebsite(weblog);
            e.setCreatorUserName(user.getUserName());
            e.setCategory(weblog.getWeblogCategories().iterator().next());
            for (String tag : post.tags()) {
                e.addTag(tag);
            }
            entries().saveWeblogEntry(e);
            entryIds.add(e.getId());
            if (++count % 100 == 0) {
                TestUtils.endSession(true);
            }
        }
        TestUtils.endSession(true);
        for (int b = 0; b < blogs; b++) {
            Weblog managed = weblogger().getWeblogManager().getWeblog(blogIds.get(b));
            Set<String> listed = new HashSet<>();
            for (int k = 1; k <= 3; k++) {
                listed.add(blogIds.get((b + k) % blogs));
            }
            managed.setRelatedWeblogIds(listed);
            weblogger().getWeblogManager().saveWeblog(managed);
        }
        TestUtils.endSession(true);
        assertTrue(weblogger().getThreadManager().awaitBackgroundIdle(300, TimeUnit.SECONDS));
        report("seeded %d posts in %s", entryIds.size(), s(System.nanoTime() - start));
        return entryIds;
    }

    /** Where a match's time goes: marks taken by the scorer, the text rule and the store's lock. */
    private final class Phases {
        private final AtomicLong rendering = new AtomicLong();
        private final AtomicLong rendered = new AtomicLong();
        private long storeStart;
        private Timed scorer;

        JPAPersistenceStrategy watch(JPAPersistenceStrategy strategy) throws Exception {
            JPAPersistenceStrategy watched = spy(strategy);
            doAnswer(call -> {
                storeStart = System.nanoTime();
                return call.callRealMethod();
            }).when(watched).lockUntilCommit(anyString(), anyInt());
            return watched;
        }

        SimilarityScorer timed(SimilarityScorer real) {
            scorer = new Timed(real);
            return scorer;
        }

        Function<WeblogEntry, String> rendering() {
            Function<WeblogEntry, String> real = JPARelatedPostsManagerImpl.searchableText(weblogger());
            return e -> {
                long start = System.nanoTime();
                try {
                    return real.apply(e);
                } finally {
                    rendering.addAndGet(System.nanoTime() - start);
                    rendered.incrementAndGet();
                }
            };
        }

        void run(JPARelatedPostsManagerImpl manager, String which, String shape) throws Exception {
            rendering.set(0);
            rendered.set(0);
            scorer.start = 0;
            scorer.end = 0;
            storeStart = 0;
            gc();
            long start = System.nanoTime();
            manager.match();
            TestUtils.endSession(true);
            long end = System.nanoTime();
            long heap = peakHeap();
            RelatedRun run = manager.getLastRun();
            if (scorer.start == 0) {
                report("database | %s | %s | total %s | no work | peak heap %d MB", shape, which, s(end - start),
                        heap);
                return;
            }
            report("database | %s | %s | read and render %s (%d rendered, %s) | score %s | match %s | store %s"
                    + " | total %s | %d picks | peak heap %d MB", shape, which, s(scorer.start - start),
                    rendered.get(), s(rendering.get()), s(scorer.end - scorer.start), s(storeStart - scorer.end),
                    s(end - storeStart), s(end - start), run.links(), heap);
        }
    }

    /** Times its scorer's {@code score}. */
    private static final class Timed implements SimilarityScorer {
        private final SimilarityScorer real;
        long start;
        long end;

        Timed(SimilarityScorer real) {
            this.real = real;
        }

        @Override
        public String id() {
            return real.id();
        }

        @Override
        public double minScore() {
            return real.minScore();
        }

        @Override
        public double duplicateScore() {
            return real.duplicateScore();
        }

        @Override
        public Similarities score(List<PostText> corpus) throws ScorerUnavailableException {
            start = System.nanoTime();
            try {
                return real.score(corpus);
            } finally {
                end = System.nanoTime();
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private Recording record() throws IOException, ParseException {
        Recording recording = new Recording(Configuration.getConfiguration("profile"));
        if (jfr) {
            recording.start();
        }
        return recording;
    }

    private void save(Recording recording, String name) throws IOException {
        if (jfr) {
            recording.stop();
            recording.dump(out.resolve(name + (label.isEmpty() ? "" : "-" + label) + ".jfr"));
        }
    }

    /** The picks, their order and their scores to the last bit, so two versions can be compared. */
    private static String digest(Map<String, List<MutualMatcher.Pick>> picks) throws NoSuchAlgorithmException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        new TreeMap<>(picks).forEach((entryId, chosen) -> {
            sha.update(entryId.getBytes(StandardCharsets.UTF_8));
            for (MutualMatcher.Pick pick : chosen) {
                sha.update(pick.entryId().getBytes(StandardCharsets.UTF_8));
                sha.update(Long.toHexString(Double.doubleToLongBits(pick.score())).getBytes(StandardCharsets.UTF_8));
            }
        });
        return HexFormat.of().formatHex(sha.digest()).substring(0, 16);
    }

    private static void gc() throws InterruptedException {
        System.gc();
        Thread.sleep(200);
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                pool.resetPeakUsage();
            }
        }
    }

    /** MB: the heap pools' peaks since the last {@link #gc()}, garbage included. */
    private static long peakHeap() {
        long bytes = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                bytes += pool.getPeakUsage().getUsed();
            }
        }
        return bytes / (1024 * 1024);
    }

    private static String s(long nanos) {
        return "%.2f s".formatted(nanos / 1e9);
    }

    private void report(String format, Object... args) throws IOException {
        String line = (label.isEmpty() ? "" : "[" + label + "] ") + format.formatted(args);
        System.out.println("BENCH " + line);
        Files.writeString(out.resolve("results.txt"), line + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static Weblogger weblogger() {
        return TestUtils.weblogger();
    }

    private static WeblogEntryManager entries() {
        return weblogger().getWeblogEntryManager();
    }

    private static JPAPersistenceStrategy strategy() throws Exception {
        Object manager = entries();
        Field f = manager.getClass().getDeclaredField("strategy");
        f.setAccessible(true);
        return (JPAPersistenceStrategy) f.get(manager);
    }
}
