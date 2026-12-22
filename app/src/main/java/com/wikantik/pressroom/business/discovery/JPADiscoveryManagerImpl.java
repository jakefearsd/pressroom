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
package com.wikantik.pressroom.business.discovery;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BackgroundTasks;
import com.wikantik.pressroom.business.UnitOfWork;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.util.DiscoveryGeneration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * The discovery picker over Pressroom's own database (candidates) and a
 * {@link TrafficSource} (scores).
 *
 * <p>A refresh builds an immutable {@link DiscoverySnapshot} and swaps it in through a
 * volatile reference, so readers never wait on a refresh. Only the very first
 * selection, when there is no snapshot at all (after every restart, while the
 * scheduled refresh may still be an interval away), builds one on the calling
 * thread, and concurrent first requests share that one build. It reads
 * candidates only, one local query, and hands the scored refresh to the
 * background pool. It never takes the refresh lock, so a refresh already
 * waiting on Umami does not hold it up either: no page ever waits on the
 * traffic source. Selections are computed as
 * ids once per snapshot (seeded by its generation, so random picks hold until
 * the next rebuild) and resolved to entities on every call, dropping anything
 * that stopped being eligible in between.
 */
public class JPADiscoveryManagerImpl implements DiscoveryManager {

    private static final Logger log = LoggerFactory.getLogger(JPADiscoveryManagerImpl.class);

    private final Weblogger weblogger;
    private final TrafficSource trafficSource;
    private final Clock clock;
    private final Executor background;
    private final FrontPageResolver resolver;

    /** Serialises refreshes. Readers and the first build never take it. */
    private final Object refreshLock = new Object();

    /** Serialises first builds, so concurrent first requests share one. */
    private final Object firstBuildLock = new Object();

    /**
     * Guards the swap: snapshot, generation and status move together. Held
     * for no I/O, so a first build that meets a refresh's swap waits only for
     * a few assignments.
     */
    private final Object swapLock = new Object();

    private volatile DiscoverySnapshot snapshot;
    private volatile DiscoveryStatus status =
            new DiscoveryStatus(DiscoveryStatus.State.NEVER, null, null, 0, 0, null);

    public JPADiscoveryManagerImpl(Weblogger weblogger, TrafficSource trafficSource) {
        this(weblogger, trafficSource, Clock.systemUTC(), BackgroundTasks.inBackgroundOf(weblogger));
    }

    JPADiscoveryManagerImpl(Weblogger weblogger, TrafficSource trafficSource, Clock clock, Executor background) {
        this.weblogger = weblogger;
        this.trafficSource = trafficSource;
        this.clock = clock;
        this.background = background;
        this.resolver = new FrontPageResolver(weblogger);
    }

    // ------------------------------------------------------------ refresh

    @Override
    public void refresh() {
        synchronized (refreshLock) {
            refreshWithTraffic();
        }
    }

    /** What a rebuild reads from the database: every candidate entry and every weblog. */
    private record Inputs(List<DiscoveryCandidate> candidates, List<Weblog> weblogs) {
    }

    /** The scores a snapshot is built with, and what the status then says about how they were got. */
    private record Scoring(Map<String, Long> scores, DiscoveryStatus.State state, boolean succeeded, String error) {

        /** The traffic source was not asked: no scores, and the status keeps the last real refresh's state, attempt and error. */
        static Scoring unscored() {
            return new Scoring(Map.of(), null, false, null);
        }
    }

    /**
     * The scored refresh, run by the scheduled task and after the first build: reads candidates and
     * traffic and swaps in a snapshot whatever is there.
     */
    private void refreshWithTraffic() {
        Instant now = clock.instant();
        Inputs inputs = readInputs(now);
        if (inputs == null) {
            return;
        }
        DiscoverySnapshot previous = snapshot;
        Scoring scoring;
        if (trafficSource.isConfigured()) {
            try {
                scoring = new Scoring(
                        score(trafficSource.viewsByEntry(DiscoverySettings.windowDays()), inputs.candidates()),
                        DiscoveryStatus.State.OK, true, null);
            } catch (WebloggerException | RuntimeException e) {
                log.error("Discovery refresh could not read traffic; keeping the last scores", e);
                scoring = new Scoring(previous == null ? Map.of() : previous.scores, DiscoveryStatus.State.FAILED,
                        false, describe(e));
            }
        } else {
            scoring = disabled();
        }
        swapIn(now, inputs, scoring, false);
    }

    /**
     * The first build, on a request thread: candidates only. A configured traffic source is not read,
     * so the snapshot has no scores and the status still says how the last real refresh went; the
     * snapshot is swapped in only if no refresh got there first.
     *
     * @return whether a snapshot was swapped in
     */
    private boolean buildWithoutTraffic() {
        Instant now = clock.instant();
        Inputs inputs = readInputs(now);
        return inputs != null
                && swapIn(now, inputs, trafficSource.isConfigured() ? Scoring.unscored() : disabled(), true);
    }

    private static Scoring disabled() {
        return new Scoring(Map.of(), DiscoveryStatus.State.DISABLED, false, null);
    }

    /**
     * Reads the candidates and weblogs, or records the failure in the status and returns null: there is
     * nothing new to swap in, and the previous snapshot (if any) stands.
     */
    private Inputs readInputs(Instant now) {
        try {
            return new Inputs(weblogger.getWeblogEntryManager().getDiscoveryCandidates(),
                    weblogger.getWeblogManager().getWeblogs(Boolean.TRUE, Boolean.TRUE, null, null, 0, -1));
        } catch (WebloggerException | RuntimeException e) {
            log.error("Discovery refresh could not read candidates; keeping the last snapshot", e);
            synchronized (swapLock) {
                DiscoveryStatus before = status;
                status = new DiscoveryStatus(DiscoveryStatus.State.FAILED, now, before.lastSuccess(),
                        before.scoredEntries(), before.candidates(), describe(e));
            }
            return null;
        }
    }

    /**
     * Builds the snapshot from {@code inputs} and {@code scoring} and swaps it in, with its status.
     *
     * @param onlyIfNone swap in only while there is no snapshot: the first build gives way to a
     *                   refresh that got there while it read the candidates
     * @return whether a snapshot was swapped in
     */
    private boolean swapIn(Instant now, Inputs inputs, Scoring scoring, boolean onlyIfNone) {
        // Always a new generation, even within one millisecond of the last:
        // a rebuild is what reshuffles the random picks.
        //
        // Stamped now, after every read, not when the rebuild started: a page
        // rendered from the old snapshot while the reads ran is dated by the
        // old generation, so its date may be later than the start, and a
        // generation older than that page would leave it cached (and 304'd)
        // for a whole extra interval.
        //
        // Ordering invariant: the snapshot is swapped in BEFORE its generation
        // is published. A rendering dated by DiscoveryGeneration.current() must
        // already read that generation's snapshot; published the other way
        // round, a page rendered in between carries the old picks under the
        // new date, and a generation-keyed cache keeps them a whole interval.
        // Both writes are volatile, so a reader that sees the new generation
        // also sees the new snapshot. Swaps are serialised by swapLock, so
        // nothing else moves the generation between these lines.
        synchronized (swapLock) {
            if (onlyIfNone && snapshot != null) {
                // a refresh swapped in while the candidates were read: newer, and scored
                return false;
            }
            DiscoveryStatus before = status;
            long generation = Math.max(clock.instant().toEpochMilli(), DiscoveryGeneration.current() + 1);
            DiscoverySnapshot built = new DiscoverySnapshot(generation, now, inputs.candidates(), inputs.weblogs(),
                    scoring.scores());
            snapshot = built;
            DiscoveryGeneration.advance(generation);
            boolean carried = scoring.state() == null;
            status = new DiscoveryStatus(carried ? before.state() : scoring.state(),
                    carried ? before.lastAttempt() : now,
                    scoring.succeeded() ? now : before.lastSuccess(),
                    built.scoredEntries(), built.pool.size(),
                    carried ? before.lastError() : scoring.error());
            return true;
        }
    }

    /**
     * Hands the first scored refresh to the background pool. Display path: a
     * refresh that cannot be scheduled leaves the unscored snapshot to the
     * scheduled task, and the page is unaffected.
     */
    private void scoreInBackground() {
        try {
            background.execute(UnitOfWork.releasing(weblogger, this::refresh));
        } catch (RuntimeException e) {
            log.warn("Discovery could not schedule the first scored refresh; the scheduled one will score", e);
        }
    }

    private static String describe(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /** Views per candidate entry id; a view count for anything else is ignored. */
    private static Map<String, Long> score(Map<String, Long> views, List<DiscoveryCandidate> candidates) {
        Map<String, Long> scores = new HashMap<>();
        for (DiscoveryCandidate c : candidates) {
            Long count = views.get(c.entryId());
            if (count != null && count > 0) {
                scores.put(c.entryId(), count);
            }
        }
        return Map.copyOf(scores);
    }

    /** The generation the current snapshot was built as; 0 before the first. For tests. */
    long snapshotGeneration() {
        DiscoverySnapshot s = snapshot;
        return s == null ? 0 : s.generation;
    }

    @Override
    public DiscoveryStatus getStatus() {
        return status;
    }

    /**
     * The current snapshot, building the first one if there is none; null if
     * that build failed. The first build reads candidates only; the scored
     * refresh follows in the background.
     */
    private DiscoverySnapshot current() {
        DiscoverySnapshot s = snapshot;
        if (s != null) {
            return s;
        }
        boolean built = false;
        synchronized (firstBuildLock) {
            if (snapshot == null) {
                built = buildWithoutTraffic();
            }
            s = snapshot;
        }
        if (built && trafficSource.isConfigured()) {
            scoreInBackground();
        }
        return s;
    }

    // ------------------------------------------------------------ front page

    @Override
    public FrontPageSelection selectFrontPage() {
        DiscoverySnapshot s = current();
        if (s == null) {
            return FrontPageSelection.empty();
        }
        DiscoverySnapshot.FrontPageIds ids = s.frontPage.get();
        if (ids == null) {
            // deterministic for the snapshot, so a racing duplicate computes the same ids
            s.frontPage.compareAndSet(null, FrontPagePicker.pick(s));
            ids = s.frontPage.get();
        }
        return resolver.resolve(s, ids);
    }

    // ------------------------------------------------------------ more from the site

    @Override
    public List<WeblogEntry> selectMoreFromSite(Weblog current, int count) {
        if (count <= 0) {
            return List.of();
        }
        DiscoverySnapshot s = current();
        if (s == null) {
            return List.of();
        }
        String excluded = current == null ? null : current.getId();
        List<String> ids = s.moreFromSite.computeIfAbsent(excluded + "#" + count,
                key -> FrontPagePicker.moreFromSite(s, excluded, count));
        List<WeblogEntry> result = new ArrayList<>();
        for (WeblogEntry entry : resolver.entries(ids)) {
            if (excluded == null || !excluded.equals(entry.getWebsite().getId())) {
                result.add(entry);
            }
        }
        return result;
    }
}
