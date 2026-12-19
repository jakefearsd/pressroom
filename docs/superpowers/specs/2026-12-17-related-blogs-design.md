# Related blogs: automatic links between posts of different blogs

Status: approved by Jake 2026-12-17; built 2026-12-17 (commits 77419002b to the
documentation commit), not yet released. How it works, how to read the picks and how
to add a scorer: `docs/dev/discovery.md`, "Related blogs".

## Intent

A blog's owner names the blogs it is related to. From then on Pressroom decides,
with nobody choosing or approving, which posts of those blogs to offer under each
post, and shows nothing when nothing fits. Example: a machine learning blog and
`dothemath`.

Asked for by Jake (2026-12-17): the automatic option; TF-IDF over the whole post
now; all the mechanics built; a seam where embeddings land later, when his hardware
is ready; no human intervention.

Naming the related blogs is a one-time setting, not a per-post step.

**Goals:** a reader who finishes a post sees the one or two posts elsewhere that
really continue it; it runs unattended; the scoring method can be replaced without
touching storage, pages, settings or the API.

**Non-goals:** embeddings, a vector table or a model service; deciding which of two
posts is the prerequisite; relating blogs automatically; per-post overrides; links to
pages or to blogs outside this site; any change to Keep reading, Nearby or the
footer's "More from the site".

**It has failed if** it fills space with loosely related posts, offers a reader the
post they have just read, or can slow down or break a page.

## Evidence

A test on 2026-12-17 ran 346 public posts plus 41 wiki articles standing in for a
machine learning blog. Two AI graders scored 1,137 pairs 0 to 2 without knowing which
method chose them (weighted kappa 0.68). "Useful" is an average grade of 1 or more.
72 source posts; 57 useful pairs known.

| Rule, TF-IDF, at most 2 links | Links | Posts with a link | Useful | Useful or borderline |
|---|---|---|---|---|
| Score 0.08 or more | 104 | 57 | 32% | 46% |
| Score 0.12 or more | 44 | 29 | 50% | 64% |
| 0.08 and each in the other's top 3 | 42 | 27 | 60% | 76% |
| **0.12 and each in the other's top 3** | 26 | 17 | **73%** | **81%** |

- Whole-post TF-IDF ranked better than Lucene's `MoreLikeThis` as Pressroom runs it
  (nDCG 0.66 against 0.51) and was level with or ahead of every embedding tried.
- The mutual rule uses rank, not score, so it carries over to another scorer. It did
  not rescue embeddings here: 40% useful for Qwen at 1024 dimensions, no cutoff.
- `berlinwiki` and `exploringberlin` hold near-copies of one post, scoring 0.62 to 1.0;
  separate articles on one place scored 0.53 and below.

Limits: the cutoffs were chosen on the same pairs they are scored on, the numbers are
small, and the graders were AI reading titles, summaries and some openings. Expect
somewhat worse in production. `investing` with `marketupdates` was the weakest pair.

The grades and the reference scorer are in `2026-12-17-related-blogs-eval/`. An
embedding scorer is judged against the same pairs before it replaces this one.

## Approaches

1. **Automatic, TF-IDF, with a cutoff (chosen by Jake).** No new service. Some poor
   links will go live.
2. **Shortlist, then an owner or agent chooses.** Better picks and could label
   direction; rejected, because it needs a person or an agent per post.
3. **Embeddings now.** Needs a model service and did not score better; deferred behind
   the seam.

Where the matching runs was also a choice. Working it out per page view is simplest
but ties page speed to the scorer, which embeddings would make worse. Keeping it only
in memory loses the picks at each restart. **Chosen: work them out in the background
and store them.**

## Behaviour

### Declaring related blogs

- Blog settings, General, gains **Related blogs**: a list of this site's blogs.
- It is one-way: a blog controls what its own pages show. For links both ways, each
  blog lists the other. (Claude's call: no owner can put links on another's blog.)
- Any blog that passes `DiscoveryEligibility` can be listed, up to 10. The blog itself,
  the site space, an unknown handle and an ineligible blog are refused, the last two
  with the same message, so the setting does not reveal hidden blogs.
- A listed blog that later becomes ineligible stays listed and shows nothing.
- "More from the site" off, or a custom domain (`Weblog.mayShowOtherBlogs()` false),
  also turns this off. The setting keeps its value and its help text says so.

### Choosing posts

For a post P on blog A, over the eligible posts of the blogs A lists:

1. Compare only posts in the same language: the language part of the post's locale
   (`en` for both `en_US` and `en_GB`), or of its blog's locale when the post has none.
2. Drop a score below the scorer's minimum (TF-IDF: 0.12).
3. Drop a score at or above its duplicate limit (TF-IDF: 0.60).
4. Keep candidate Q of blog B only if Q is in P's top 3 among B's posts **and** P is in
   Q's top 3 among A's posts. Ranks are taken after steps 1 and 3.
5. Store the 5 best over all the listed blogs, best first; ties go to the newer post,
   then the lower id. A page shows the first 2 it may.

Step 4 needs no declaration from B; it is a test of fit, not consent.

### On the page

- A third list in the `showAfterEntry` macro, after Keep reading, headed "From related
  blogs", as `section.entry-more.entry-related-blogs`. It looks like an other-blog
  Nearby item: absolute permalink, with the blog's name in `span.entry-more-blog`.
- Nothing to show means no section at all: no filler.
- At render each pick is checked again: still eligible, its blog still listed, and not
  already under Nearby on this page. The spare stored picks cover what that drops.
- Links carry `data-umami-event="related-blog"`, so clicks show whether it works.
- A post may also appear in the footer's "More from the site"; that is accepted.
- It sits after the article rather than in a side column because the themes' reading
  pages already place their lists there. (Claude's call.)

### Staying current

- Matching is its own job. `PopularityRefreshTask` (hourly by default) runs it first,
  then the discovery refresh. New picks are committed **before** `DiscoveryGeneration`
  advances, so cached pages expire through the existing mechanism. No new cache rule,
  and matching does not touch `weblog.lastModified`.
- It runs before, not inside, `JPADiscoveryManagerImpl.refresh()`: it never holds the
  discovery refresh lock, and the first snapshot built on a page request never matches.
  Only one match runs at a time. The scheduled match skips when another is running, so
  its task's discovery refresh is not held up; a queued match waits its turn, so no
  request is lost.
- Maintenance "Refresh now" and the settings effects call `refresh()` on the request
  thread. They keep doing that, and "Refresh now" also queues a match in the
  background. Saving a changed list queues one too, as does a save that changes
  whether the blog may show other blogs ("more from the site", a custom domain). A queued match that changed any
  pick ends with a discovery refresh, which reads only the local analytics cache.
- Removing a related blog takes effect at once: the settings save already stamps
  `lastModified`, and the render check drops that blog's picks.
- A new or edited post therefore gets its links at the next refresh, not at once.
- It skips the work when no eligible post, list, scorer or threshold has changed. A
  post whose `updated` time has not moved is not rendered again while the process runs.
- It never runs on a request thread; a page render does one indexed read.
- Posts of a blog whose pages may not show other blogs get no picks. Neither do posts of
  a hidden or unlisted blog: the corpus is eligible posts only, so they are neither
  matched nor offered.
- If matching fails, the last picks stand, the failure is logged and recorded, and the
  discovery refresh goes on. A failure never becomes "no matches". The next match does
  the full work again and records how it went.

## Structure

| Unit | Does |
|---|---|
| `SimilarityScorer` (interface) | **The seam.** Given the corpus, returns a `Similarities` |
| `TfIdfScorer` | The only implementation now |
| `MutualMatcher` | The choosing rules above; pure, no database |
| `RelatedPostsManager` | Loads the corpus, runs scorer and matcher, stores and reads picks |

All in `business.related`.

### The seam

```java
interface SimilarityScorer {
    /** Stored with each pick and part of the "has anything changed" check. */
    String id();                     // "tfidf-1"; later e.g. "qwen3-0.6b-1024-1"
    double minScore();
    double duplicateScore();
    Similarities score(List<PostText> corpus) throws ScorerUnavailableException;
}
interface Similarities { double between(String entryId, String otherEntryId); }
record PostText(String entryId, String weblogId, String language, String title,
                List<String> tags, String text, Instant published, Instant updated) { }
```

`published` was added while building: the tie rule ("ties go to the newer post") needs
the publication time, and `updated` is not it (an old post edited today is not newer).

- Thresholds belong to the scorer: 0.12 in TF-IDF means nothing to an embedding.
- `related.scorer` (default `tfidf`) selects it at startup; an unknown value stops
  startup with a clear message. `related.tfidf.minScore` and
  `related.tfidf.duplicateScore` override the defaults.
- `ScorerUnavailableException` exists for a model service that is down; the last picks
  stand.
- An embedding scorer will keep its own vectors, keyed by entry, model, dimensions and
  content, in a table added with it. Nothing here assumes a dimension or pgvector. A
  scorer that combines words and embeddings is just another implementation.

### The scorer

It must match `reference_tfidf.py`, because the cutoffs were measured with it:

- text: title three times (unescaped), stored tag names twice, then the post's rendered
  plain text, the same text search indexes. `SearchableText` is package-private today;
  share it rather than copy it, and do not fill the render cache from this job;
- lower case, words of two or more word characters, scikit-learn's English stop list
  (shipped as a resource, with its licence notice), no stemming; single words and
  adjacent pairs, paired after stop words are removed;
- drop terms in only one post or in more than half of them; weight
  `(1 + ln tf) * (ln((1 + n) / (1 + df)) + 1)`; normalise; cosine.

For a language other than English no stop list applies. The cutoffs were measured on
English only.

The corpus for term weights is every eligible post of the site, not only related blogs'.
Scores therefore drift a little as the site grows or changes mix. That is accepted: the
mutual rule does not depend on the scale, and both cutoffs are configurable.

### Data (migration V069, idempotent)

- `pressroom_weblog_related`: `weblogid`, `relatedid`, both cascading on delete;
  primary key on the pair; a check that they differ.
- `pressroom_entry_match`: `entryid`, `matchid`, both cascading on delete; `position`,
  `score`, `scorer`; primary key (`entryid`, `matchid`).
- `pressroom_entry_match_run`, a single row for the last run that did work (a match that finds nothing
  changed writes nothing): state, time, scorer, posts compared, links stored, error.

Picks are replaced in one transaction, so a reader sees the old set or the new one.

### API and MCP

- `relatedBlogs` (handles) on the weblog read and on the settings `PATCH`: absent leaves
  it alone, `[]` clears it. Same rules and messages as the form.
- `GET /api/v1/weblogs/{handle}/related-posts`: each stored pick with source, target,
  score and position, plus the last run. Paged, for whoever may read the blog's
  settings. With nobody approving links, this is how they are inspected. The last run's
  failure text goes only to site administrators; a weblog owner sees the state alone,
  because the text may name hosts or paths.
- `GET /api/v1/weblogs/{handle}/related-blogs/candidates` (added while building, for the
  settings field): the blogs `relatedBlogs` may name, handle and name. It offers exactly
  what the `PATCH` accepts, so it reveals no hidden or unlisted blog.
- All over MCP too (`weblogs` `list_related_posts`, `list_related_blog_candidates`). An
  `SA-<n>` entry records the new fields when this ships.

## Done means

Each is a test, written first.

1. `TfIdfScorer` agrees with the reference script within 0.0001 on a committed fixture
   of at least 12 short posts, including ties, a term in one post only and a term in
   more than half.
2. `MutualMatcher`, with a stub scorer: the minimum, the duplicate limit, the language
   rule, one-way declaration, the mutual top 3, the 5 stored, and tie order.
3. A second stub scorer with another scale and thresholds works with no change outside
   its own class.
4. An unpublished, `noindex` or trashed post, or a post of a hidden or unlisted blog, is
   never matched; one that becomes so after matching is gone at the next render.
5. A scorer that throws leaves stored picks unchanged, records the failure, and the
   discovery refresh still completes.
6. A cached post page shows new picks after a refresh, and a removed relation is gone
   from the page after the settings save.
7. The `journal`, `travel` and `portfolio` themes render the section, omit it when empty, escape the blog
   name and title correctly, and never repeat a Nearby post.
8. Every refusal under "Declaring related blogs", through the form's path, API and MCP.
9. A second run with nothing changed does no scoring; "Refresh now" returns without
   waiting for a match; a slow match does not delay a page or a discovery refresh that
   something else starts.
10. 2,000 already rendered posts of 1,500 words score and match in under 60 seconds within the production
    heap (measured once and recorded, not a build gate). Met: see "Measurements".
11. Browser test: list a related blog in settings, refresh, see the link, follow it.

After deployment: list `agenticdev` and `wikantik` as related to each other, read the
picks through the new endpoint, and record how many are good.

## Measurements

Measured once on 2026-12-17, not a build gate. Production sets no heap (`JAVA_OPTS` is
empty, so the JVM takes a quarter of the machine's memory); these runs used `-Xmx1g`. 16
cores, PostgreSQL 19 in Testcontainers on the same machine.

Posts were generated as Markdown paragraphs of 1,500 words each: 45% English stop words,
35% from a 20,000-word vocabulary, 20% from one of 60 topics, and three tags. Blogs share
topics with their neighbours, so matches exist: 1,181 of the 2,000 posts got a pick,
3,521 picks in all.

Scorer and matcher alone, 2,000 posts:

| Shape | Score | Match | Total | Before the fix |
|---|---|---|---|---|
| 20 blogs of 100, each lists 3 | 1.4 s | 3.6 s | 5.0 s | 8.0 s |
| 2 blogs of 1,000, listing each other | 1.4 s | 8.9 s | 10.3 s | 41.6 s |

The whole match against the database (`JPARelatedPostsManagerImpl.match()`), 20 blogs of 100,
each listing 3 (10 of 35 for the 350):

| Posts | Case | Read and render | Score | Match | Store | Total |
|---|---|---|---|---|---|---|
| 350 | first after a restart, cold caches | 0.4 s | 0.3 s | 0.2 s | 0.1 s | 1.1 s |
| 350 | one post edited | 0.0 s | 0.2 s | 0.2 s | 0.1 s | 0.5 s |
| 2,000 | first after a restart, cold caches | 2.0 s | 1.3 s | 3.4 s | 0.4 s | 7.2 s |
| 2,000 | one post edited | 0.0 s | 1.3 to 1.8 s | 3.6 s | 0.2 s | 5.6 s |
| any | nothing changed | | | | | 0.01 s |

A page's read of its picks took 0.1 ms. Heap: the sum of the heap pools' peaks, which
counts garbage and so overstates, was about 540 MB for the scorer and matcher and 560 MB
for a cold match at 2,000 posts. The same runs pass at `-Xmx512m`; the scorer and matcher
alone run out of memory at `-Xmx256m`. By the code, most of it should be the scorer's
per-post term counts (single words and pairs), held until the vectors are built; that was
not measured separately.

Fixed, because the numbers showed it:

- `MutualMatcher` ranked a candidate's own blog again for every post that had it as a
  candidate: 41.6 s for two blogs of 1,000. It now works out each post's ranking in a
  blog once per match (same picks).
- Storing picks used the default flush mode, so before each `INSERT` the persistence
  layer checked every post the match had read for changes: 12.3 of a cold match's
  19.3 s at 2,000 posts. The match changes no entity, so its writes skip the flush.

Left as they are, because they cost little:

- The first match after a restart loads each post and its tags one at a time: 0.9 to
  1.4 s at 2,000 posts with a cold cache, plus about 1 s to render them.
- Every change rewrites all picks, one `INSERT` each: 3,437 picks in 0.2 to 0.3 s.
- Any change scores and matches the whole corpus again, about 5 s at 2,000 posts, at
  most once per refresh interval and once per settings save.

To watch: production should set a heap (`-Xmx` in `JAVA_OPTS`) of at least 1 GB before
the site nears 2,000 posts, since the default depends on the machine.

### Measured again, 2026-12-18

A profile under Java Flight Recorder put 70 to 83% of the scorer and matcher's CPU in one
place: the dot product, a merge of two sorted lists of about 2,000 terms with an
unpredictable branch at every step, done once per pair the matcher asks about. Most of the
rest, and most of the heap, was the scorer keeping every post's term counts as its own map
of strings until the last post was counted. Two changes, each with every score the same to
the last bit (the benchmark hashes the picks and their scores; the hashes did not move):

- The matcher asks about one post against every post of a blog in a row, so the scorer
  spreads that post into a dense row of weights once, and each score is one pass over the
  other post's terms. Same terms, same order, so the same sums.
- The scorer counts terms into one map for the whole corpus; a post keeps references into
  it and its counts, and each term carries its document count, id and idf. Ids are given
  and vector lengths summed in the same order as before.

Same shapes and machine as above (16 cores, `-Xmx1g`), the old and new scorer run back to back
on generated posts with Zipf-distributed words (`GeneratedCorpus`): 45% stop words, 35% from a
20,000-word vocabulary, 20% from one of the blog's four topics of 60. These posts get fewer
picks than the 2026-12-17 ones: 1,083 of 2,000 posts and 3,009 picks for 20 blogs of 100.

Scorer and matcher alone, the second of three runs:

| Shape | Before: score | match | total | After: score | match | total |
|---|---|---|---|---|---|---|
| 2,000 posts, 20 blogs of 100, each lists 3 | 1.4 s | 3.8 s | 5.2 s | 0.8 s | 0.4 s | 1.2 s |
| 2,000 posts, 2 blogs of 1,000, listing each other | 1.5 s | 10.8 s | 12.3 s | 0.9 s | 1.3 s | 2.2 s |
| 350 posts, 10 blogs of 35, each lists 3 | 0.15 s | 0.20 s | 0.35 s | 0.10 s | 0.02 s | 0.12 s |

The whole match against the database, 2,000 posts, 20 blogs of 100, each listing 3:

| Case | | Read and render | Score | Match | Store | Total |
|---|---|---|---|---|---|---|
| first after a restart, cold caches | before | 1.9 s | 1.4 s | 3.9 s | 0.3 s | 7.5 s |
| | after | 1.6 s | 1.0 s | 0.4 s | 0.3 s | 3.3 s |
| one post edited | before | 0.0 s | 1.4 s | 3.8 s | 0.3 s | 5.5 s |
| | after | 0.0 s | 0.9 s | 0.4 s | 0.3 s | 1.6 s |
| nothing changed | both | | | | | 0.01 s |

At 350 posts the first match went from 1.3 s to 1.2 s and an edit's from 0.5 s to 0.2 s.
Reading and rendering did not change; its difference is run-to-run noise.

Heap: the scorer and matcher alone at 2,000 posts now run at `-Xmx192m` (not at `-Xmx128m`);
before, they ran out of memory at `-Xmx256m` and passed at `-Xmx384m`. The sum of the heap
pools' peaks (garbage included) for a cold match fell from 680 MB to 500 MB.

Left as they are:

- Reading the posts after a restart, one entity and its tags at a time: about 0.7 to
  1 s of the 1.6 to 1.9 s, nearly all of it waiting on the database. Loading them in
  batches would save most of that, once per restart, at the price of a second way to read
  posts.
- Tokenising every post again on every change: about half of the 0.9 s of scoring at 2,000
  posts. Caching each post's counts between matches would save that, but would keep a few
  hundred MB of term strings alive between matches to save under half a second.
- Scoring pairs of blogs that do not list each other: the matcher never asks for those.
- A lower bound to skip pairs that cannot reach a post's top 3, and scoring on several
  threads: more gain at 10,000 posts than at 2,000, and both are more than a low-risk
  change.

To rerun (by hand; never part of the build), from the repository root with nothing else
building in the tree:

```bash
mvn -ntp -pl app test -Dtest=RelatedMatchBenchmark -Dsurefire.failIfNoSpecifiedTests=false \
    -Djacoco.skip=true -DargLine="-Xmx1g -Drelated.benchmark=/tmp/related-bench -Drelated.benchmark.jfr=true"
```

Results go to `results.txt` in that directory, a Flight Recorder file per part beside them
(`jfr view hot-methods`, `jfr view allocation-by-site`). `#scorerAndMatcher` or `#wholeMatch`
after the class name runs one part; `RelatedPicksReferenceTest` checks the shipped picks
against a plain computation of the same rule.

## Left to the builder

The picker's look within the existing settings components, class-internal design, index
choices, message wording and translations, and how "nothing changed" is detected.
