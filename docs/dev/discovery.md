# Front page discovery

What `/` shows when no site page or blog is the front door, the "more from
the site" block on every blog page, "places you've been", and the posts of
related blogs offered under an article (section "Related blogs"). Specs:
`docs/superpowers/specs/2026-11-01-front-page-discovery-design.md` (the
picker) and `2026-11-03-front-page-redesign-design.md` (the page).

## The page (2026-11-03 redesign)

One template, `WEB-INF/velocity/templates/weblog/discovery.vm`, whatever
the site space's theme (themes-and-templates.md). Top to bottom: masthead
(site name is the one `h1`), blog pills, lead story with image beside the
numbered popular rail and a newsletter card, house slot A, Latest beside a
sticky sidebar (house slot B, then "Recently updated"), shelves,
newsletter band, something different, house slot C, places, all blogs,
footer (site pages, directory, colophon).

- **Section sizes** (`JPADiscoveryManagerImpl`): headline 1, popular 5,
  three cards of 3, different 3, latest 8. **Latest is picked last**, from
  the newest posts no other section took, so it never changes the others;
  on a small site it can be short or empty (the template hides it).
- **Popular takes at most two posts of one blog** (`POPULAR_PER_BLOG`, a
  constant): a third is passed over for the next-ranked post of another
  blog, and random picks keep to it too (`DiscoverySlots.fill` with a group
  and a cap). **The headline's blog starts with one counted** (0.9.1: the
  lead sits beside the rail, so uncounted it gave one blog three places
  above the fold; `fill`'s `alreadyShown` map), so that blog gets one more
  post in the rail, ranked or random. The cap is relaxed only when no other
  blog has a post left, passed-over posts first in rank order, so the rail
  is never shorter for it. No other section is capped.
- **Share picture**: the lead story's featured image is the page's
  `og:image` (and `twitter:card` is `summary_large_image`). The template
  hands it to the `showSeoHead` macro's optional `$seoLeadImage`, which
  sizes and escapes it as an entry's; no lead picture, no `og:image`.
- **Three blog lists, three jobs.** The pills are navigation. The sidebar's
  "Recently updated" is `activeBlogs`: at most `ACTIVE_BLOGS` (5), the blog
  with the newest eligible post first, blogs with no post left out, so the
  sticky sidebar never outgrows the screen; when it leaves blogs out it
  links down to All blogs. All blogs is the one complete list, and shows
  each blog's tagline (its post count when it has none).
- **The pills are one row that scrolls** (0.9.2; before, the row was clipped
  at the page edge with the scrollbar hidden and no cue). The list fades at
  whichever end has more (`data-more="back on"`, set by the `data-fd-row`
  script), a step button sits over each fade (hidden under `hover: none`: a
  finger scrolls the row itself), and "All N blogs" sits outside the list so
  it never scrolls away and works without script. Headless Chrome reports
  `hover: none`, so a screenshot shows no buttons.
- **Blog hues**: six, assigned by a blog's position in `allBlogs` (by name),
  `data-b="1".."6"`; the mark is `DiscoveryModel.initials`.
- **House slots** `data-slot="a|b|c"` hold the future ad positions. Until
  AdSense is wired (phase 2 of the spec) each spotlights a blog the shelves
  do not show (else any blog). No ad code renders.
- **Newsletter**: the rail card and the band render only when the site
  space has a `newsletterListUuid` (Weblog Settings of the site's pages);
  the form is the subscribe slot the audience script builds.
- **Excerpts** are `WeblogEntryWrapper.getExcerpt`, which passes over a
  search description that is only the post's opening cut mid-sentence
  (`Excerpts.isCutFrom`); the SEO audit reports those as
  `search_description_cut`, and meta titles cut mid-word as `meta_title_cut`.
- **Post counts** (sidebar, shelves, all blogs without a tagline) are
  `DiscoveryModel.postCount`: every blog's count in one grouped query
  (`WeblogEntryManager.getPublishedEntryCounts`) on the render's first call,
  not `$blog.entryCount` (a COUNT query per read: 2N+3 per render before
  2026-11-03, one per blog until 2026-11-06). **Taglines** are escaped (`$utils.escapeHTML`): a blog's owner
  writes them, and every reader of the site sees this page.
- **The lead picture loads eagerly** (`#fdMedia(... true)` passes the
  `showResponsiveImage` macro's optional `$eager`: `loading="eager"
  fetchpriority="high"`): it is the page's likely Largest Contentful Paint.
  Every other picture on the page stays lazy; a theme's post hero is the
  other eager one (themes-and-templates.md, "After the article").
- **Excerpts and reading times** come from `EntryRenderer.cachedOpening` /
  `cachedPlainText`, kept in the entry-HTML cache beside the text
  (themes-and-templates.md), not re-read out of each post's HTML per render.
- **Reading time** is `getReadingMinutes()` (rendered words / 230, rounded
  up). Dates are absolute: the page is cached until the next generation.

## Site search

`<ctx>/search` (routing.md, "The site root") is the site space's search,
chosen like the discovery page: `SearchServlet.selectTemplate` gives the
site space its theme's template named `site-search` when it has one (a
forked theme), else the shared
`WEB-INF/velocity/templates/weblog/site-search.vm`, also when that lookup
throws. No bundled theme ships one, so it is one page on every install. A
blog's search is untouched (its theme's search template, else its default).
`PageServlet.rejectionReason` refuses a page named `site-search` on every
weblog, hidden or not, so a blog on a theme that ships one never serves it
at `/<handle>/page/site-search`.

Site-wide search also shows a "Pages" group above the posts (at most 3, first
results page only): published, indexable pages of the blogs the search covers
plus the site space's own pages (they appear only here, never in a blog's
search). See `architecture.md`, "Document kinds".

**It is the front page's page.** Both templates share their chrome, and the
front page renders as before (same markup; the same CSS rules, in a
different order):
- `templates/weblog/site-styles.vm`, parsed inside each page's `<style>`:
  the Quiet Instrument tokens, Plex faces, base type and link treatment
  (`body.fd-front`), `.fd-wrap`, `.fd-label`, `.fd-mark`, the masthead and
  its search field, and the footer. A parsed template rather than a macro,
  because it carries colours and the webjars font urls (no `#` or `$` in a
  macro's style). Each page adds its own rules after it; nothing of the
  front page's own sections reaches the search page.
- The showSiteMasthead macro (`weblog.vm`, args weblog, term, newsletter
  button): mark, site name as the one `h1`, the site search box filled with
  the term ("" on the front page), the newsletter button (front page only:
  it links that page's band), the description row.
- The showSiteFooter macro: name and description, site pages, directory,
  colophon.

The search page's own rules: one column of 48rem aligned with the masthead,
a rule under the masthead (the front page has its blog row there), serif
result titles, and one quiet paging line (the next/prev macro: summary in
mono, links in the accent colour) after the results. The error line
(`search.unavailable`) or the empty line (`search.siteEmpty`, only when there
was a query) comes before the results. `<body class="fd-front
site-search-page">`. Noindex through the showSeoHead macro; the title is
"Search: q — Site" (`search.title`/`search.titleNone`). The front page's
search box posts to this address, so the form markup
(`form.site-search` in `header.fd-mast`) is a contract.
`SearchServletRenderingTest` pins that both pages draw the same masthead and
footer and carry the shared rules.

`SearchResultsModel` has one notion of "the site", `isTheSite`: the
searched weblog `isSiteSpace()`, or the legacy aggregated front-page blog
(`WebloggerRuntimeConfig.isSiteWideWeblog`). Either is `isSiteScope()`: one
`Scope.SITE` find, paged by ten, and never an other-blogs query. On the site
space `scope=blog` and `cat` are dropped before anything reads them (query,
view, pager links): the site's one address always shows the site's results.
The aggregated blog keeps `scope=blog`, which pages its own posts.

## Snapshot and generation

`JPADiscoveryManagerImpl` keeps one snapshot of eligible posts, scores and
the selections built from them. It rebuilds on `PopularityRefreshTask`
(`tasks.enabled`; interval `site.discovery.refreshSeconds`, default 3600,
rounded up to whole minutes, as Global Config also shows it), on Maintenance
"Refresh now", and when a Global Config save or `PATCH /v1/admin/config`
changes a `site.discovery.*` value.

A page request never waits on Umami (it never calls it). After a restart the snapshot is empty
and the scheduled refresh may be an interval away (`TaskLock.lastRun`), so the
first selection builds one on the request thread from candidates only (one
local query, no scores, status unchanged) and hands a full refresh to the
`ThreadManager` background pool; the scores arrive with that. Concurrent first
requests share the one build. The first build never takes the refresh lock,
so it does not queue behind a scheduled or admin refresh that is already
waiting on Umami; whichever swaps second loses only if it is the first build
(a refresh's snapshot is newer and scored, so it always stands). A failed read of the traffic cache keeps the last scores but
still builds a new snapshot (new candidates, so new posts appear, and the
random picks reshuffle); the failure is logged and shown in Maintenance.

`DiscoveryGeneration` (util) is a process-wide, monotonic millisecond stamp
advanced on every rebuild. It is stamped right before the swap, after every
read, never at the rebuild's start: a page rendered from the old snapshot
while a slow rebuild reads is dated after the start, and a generation older
than that page would leave it cached (and 304'd) a whole extra interval. The
snapshot is swapped in before the generation is published.

It is the cache hook: a cached page carries the generation its render read
(`RenderCache.Basis`) and is a miss once the current one is newer, and
`RenderCaches.lastModifiedOfPage` and the pages-side `SiteWideRenderCache`
floor a page's last-modified at the generation, so a
rendered blog page, search page or the front page expires exactly when the
selection reshuffles (and answers 304 until then). Rendered pages expire only
through `lastModified`; do not try to invalidate them any other way. Feeds,
per-weblog and site-wide, carry no picks and do not follow the generation
(`RenderCaches.lastModifiedOf`, `forFeed`). Theme stylesheets are still served
by `PageServlet` through the page caches, so they do expire with each
generation (one refetch per interval; not split out).

**Testing rule (ruling 8).** The generation is process-wide and never goes
backwards. A test asserting an exact `lastModified` / `Last-Modified` / 304
must date its fixtures after `max(now, DiscoveryGeneration.current())`, and
must never advance the generation into the future (it cannot be undone for
the rest of the JVM).

## Seeding

Random picks are seeded by the snapshot generation, so they are stable for a
generation and reshuffle only when the snapshot rebuilds. At least one random
slot per row of 3 or more when `site.discovery.sharePercent` > 0; at 0 only
gap-fill is random. The headline is the top-scoring post, else the newest
eligible post, never random. It is labelled "Most read lately"
(`discovery.headline`) only when it has views of its own
(`FrontPageSelection.headlineRanked`), else "Newest"
(`discovery.headline.newest`); both templates choose the key.

## What `active` means

`active=false` means only "not listed in community listings" (ruled
2026-12-15, DR-1). The blog stays readable, commentable and followable;
`visible=false` is what takes a blog offline. `active` is honoured by:
discovery (below), site search, the `SeoController` sitemap, the site
directory (`SiteDirectoryController`), the unlettered `WeblogsPager` list
(its by-letter form does not filter on `active`), cross-blog Nearby
(`FurtherReading`, through `DiscoveryEligibility`), and the listed-only
site-wide entry list (`WeblogEntrySearchCriteria.listedOnly()`,
set by `WeblogEntriesListPager` when it has no weblog; it also leaves out the
site space and `noindex` posts). Reader state (`ReaderVisibility`,
`ReaderStore`) and `CommentService` look at `visible` only. A site-wide
`getWeblogEntries` without `listedOnly()` (`ScheduledEntriesTask`) still sees
every visible blog.

## Eligibility

`PUBLISHED`, `noindex` not true, on blogs that are visible and active and not
the site space. Never pages, drafts, scheduled, pending or trashed. A
selection is memoized as ids per snapshot and re-resolved and re-checked
each time it is rendered, but a rendered page is cached: the re-check runs
only on a cache miss. So a post unpublished between rebuilds drops out of
whatever renders next, while a page already cached (another blog's block, or
`/`) can still link it until that page is rendered again, at the latest after
the next generation. `pinnedToMain` is ignored. A blog opts out of the other
blogs' posts with `showMoreFromSite` (it stays in `/` and in other blogs'
blocks); the block then keeps only the places list and the link home, as it
does when no other blog has an eligible post, because every blog links back
to the front page.

The rule is `DiscoveryEligibility` (pure, public). A post page's cross-blog
Nearby (themes-and-templates.md, "After the article") applies the same class
to other blogs' posts and honours the same `showMoreFromSite` opt-out; it
reads no snapshot, so it needs no refresh. Search applies the same rule too
(`LuceneIndexManager.find`, scopes `SITE` and `OTHER_BLOGS`): the entry half
as the `site:1` index flag and again on each hit, the blog half at query time
from `WeblogManager`, so hiding a blog needs no reindex. A blog's own search
(`BLOG`) is not filtered by it. Change the rule there, once.

## Popularity source

`CachedTrafficSource` asks `AnalyticsManager.entryViewsAllBlogs(windowDays)`
for views per entry from the analytics cache (filled by `AnalyticsSyncTask`;
see `audience-and-analytics.md`): one local database read, never Umami. It
replaced `UmamiTrafficSource` and the `analytics.jdbc.*` settings, so there is
no connection, credential or query timeout to configure. `isConfigured` is the
analytics status's `configured` flag: with analytics off (blank
`analytics.umami.apiUrl`) the front page is all-random, no error.

Each blog is its own Umami website (website ID = weblog ID), so blogs no
longer share an ID and cannot credit each other's posts. Scores are as fresh
as the sync (15 minutes) plus the discovery refresh (hourly by default).
Deploy notes: `docker_deployment.md`, "Front page popularity".

## The promotion seam

`JPADiscoveryManagerImpl.pickFrontPage` has a "promoted first" comment: the
next project (hand-promoted posts) fills slots there, before ranking.
Nothing is built for it yet.

## The site bar (every blog page)

`showSiteBar` in `weblog.vm` (0.9.2): the strip above each bundled theme's
header with the site's mark and name linking the front page and, on a site
of more than one blog, a "Blogs" menu (a `details`; script only closes it on
Escape or an outside click). Before it, a blog's only way to the front page
was the footer's "Visit the front page" link. The bundled themes call it
right after the skip link in all four templates; a forked theme has no bar
until its templates call it (it keeps the footer link). Nothing on the site
space or in a preview. The list is `$discovery.frontPage.allBlogs`, so the
bar and the front page's row agree. Its rules are `showSiteBarStyles`,
emitted by `showContentAssets`; they set no colour: the bar inherits the
theme's ink, and a theme names `--site-bar-surface` and `--site-bar-line`
(last block of each theme stylesheet). Pinned by `SiteBarRenderingTest`.

**The way in and out** (2026-11-24) sits at the bar's right end: Sign in for
a visitor (`.site-bar-sign-in`, to `login.rol`), else the account's screen
name (`.site-bar-who`, hidden under 480px), Main menu under `isUserAuthor()`,
and Sign out: the `showAccountLinks` macro, prefix `site-bar`. The site
masthead (discovery `/` and site search) calls it with prefix `fd` in its own
top row (`.fd-account-row`); the frontpage theme's top bar does the same by
hand (`.fd-sign-in`, `.fd-topbar-who`). The `showSignInReturnScript` macro appends the page's path
as `return` in the browser, so a cached page carries nothing per request; the
sign-in page keeps only a path `ReturnPaths.sanitize` accepts, and both
password and Google sign-in go back there (`docs/dev/sso.md`). Not on the site
space (no bar there) nor on a custom-domain blog, which is a site and has no
bar or account links at all (`themes-and-templates.md`, "Site chrome"). The colophon's links are unchanged. **With reader
sign-in on (0.18.0)** the visitor's Sign in is the provider's button instead
(the showGoogleSignIn macro, via `header`), and the colophon's Sign in is the
authors' way in, carrying the return path (`docs/dev/sso.md`).

## Places you've been

`localStorage["pressroom.places"]` only: a JSON array of `{handle, name,
url}`, newest first, per origin; renders nothing without storage or
JavaScript. The recording element and inline script come from
`showPlacesYouveBeen` in `weblog.vm`; the markup contract is pinned by
`MoreFromSiteRenderingTest` and `DiscoveryIT`.

**Custom domains.** A blog with a custom domain is a site (sites phase 1): it
neither records itself nor shows the list (`themes-and-templates.md`, "Site
chrome"), and it has no site bar or More from the site either.

**Previews.** Preview pages deliberately carry neither the block nor the
recording (their links would be preview urls of other blogs, and an author's
preview is not a reader's visit); `DiscoveryModel` is not in
`rendering.previewModels` and both macros guard on `$discovery`.

## Related blogs

A blog names other blogs of this site as related, and each of its posts then
offers, under the article, up to two posts of those blogs that continue it.
Nobody chooses or approves a link. Spec:
`docs/superpowers/specs/2026-12-17-related-blogs-design.md` (why, the evidence
behind the cutoffs, and the measurements). Code: `business.related`. The page
side (the macro, `FurtherReading`) is in themes-and-templates.md, "After the
article"; the API in `docs/api/README.md`, "Related blogs".

### How it works

- **The setting.** `Weblog.relatedWeblogIds` (table `pressroom_weblog_related`,
  V069), set under blog settings, General, or as `relatedBlogs` on the weblog
  `PATCH`. At most 10, one-way, each a blog that passes `DiscoveryEligibility`.
  It has effect only while the blog may show other blogs
  (`Weblog.mayShowOtherBlogs()`: "more from the site" on, no custom domain).
- **When matching runs.** `PopularityRefreshTask` calls
  `RelatedPostsManager.match()` and then the discovery refresh. A settings save
  that changes the list or `mayShowOtherBlogs()` (turning "more from the site"
  on or off, adding or removing a custom domain; `WeblogSettingsApi.update` is
  the one route that changes either), and Maintenance "Refresh now", call `requestMatch()`,
  which queues a match on the `ThreadManager` background pool and returns.
  Requests made while one is queued coalesce into it until it has taken the
  match lock and cleared its flag, which it does before it reads any post; a
  request after that queues another, so one pool thread at most waits behind a
  running match. Only one match runs at a time:
  the scheduled one skips when another is running (so its task's discovery
  refresh is not held up), a queued one waits its turn (so a save is never
  lost). A queued match that changed any pick ends with a discovery refresh.
  Matching never runs on a request thread and never takes the discovery
  refresh lock.
- **Deletions** (`PicksLock`). The store's foreign keys lock the posts each
  pick names, and a deletion's cascade needs the pick rows, so the two once
  deadlocked and PostgreSQL could abort the owner's deletion. Every
  transaction that deletes posts (`removeWeblog`, `removeWeblogEntry`,
  `removeWeblogEntries`, the trash purge before its row lock) takes the
  advisory lock `pressroom_entry_match` shared, before any post lock; the
  store takes it exclusive, first in its transaction, after scoring. Both
  hold it to commit. Deletions never wait for one another, a deletion waits
  only for a store (under half a second at 2,000 posts), and a store waits for
  the deletions under way. Bounds: a deletion gives up after 120 s and fails
  (it may queue behind a store that is itself waiting), a store after 60 s,
  which is a failed match. A post deleted before the store is skipped; its
  picks of others leave with it through the cascade, and the next match, whose
  corpus has changed, chooses again (`RelatedPicksDeletionTest`, both orders).
- **What a match does** (`JPARelatedPostsManagerImpl`). It reads the eligible
  posts of the whole site (one projection query, the `DiscoveryEligibility`
  rule) and the listings among eligible blogs that may show other blogs. If
  scorer, thresholds, listings and every post's id, blog, language,
  publication and update time are what the last stored match saw (an
  in-memory fingerprint), it stops there. Otherwise it renders the text of each
  post that is new or whose update time moved (`SearchableText`, the text
  search indexes, rendered uncached), gives the whole corpus to the
  `SimilarityScorer`, lets `MutualMatcher` choose, and replaces every stored
  pick and the run row in one transaction. The corpus is every eligible post
  of the site, because the scorer's term weights come from it; only posts of
  listing blogs get picks, and only posts of the blogs they list become picks.
- **The rule** (`MutualMatcher`, pure). Same language only (the language part
  of the post's locale, else its blog's). A score below the scorer's minimum
  or at or above its duplicate limit is dropped. Q of blog B is kept for P of
  blog A only if Q is in P's best 3 in B and P is in Q's best 3 in A. The 5
  best over all listed blogs are stored, best first; ties go to the newer
  post, then the lower id.
- **What gets no picks.** A post of a hidden or unlisted blog, or of a blog
  that may not show other blogs, gets none and is never one. Unpublished,
  scheduled, `noindex` and trashed posts are not in the corpus.
- **On the page.** `FurtherReading` calls `picksFor(entry)`: one indexed read
  of the stored picks, then each pick is checked again with
  `RelatedPostsManager.mayShow` (still eligible, its blog still listed, this
  blog may show others), and posts already under Nearby are dropped. The first
  two are shown. A post unpublished after matching is gone at the next render.
- **Cached pages.** New picks are committed before the discovery refresh
  advances `DiscoveryGeneration`, and that expires cached pages ("Snapshot
  and generation" above). A changed list also stamps `weblog.lastModified`
  through the settings save. Matching itself never touches `lastModified`.
- **Failure.** Any exception from reading, scoring or storing keeps the last
  picks, is logged at ERROR, and is recorded in the run row as `FAILED` with
  the reason. It is never taken for "no matches". The next match does the full
  work. A failure never stops the discovery refresh that follows. An `Error`
  (out of memory, say) is recorded the same way and then rethrown:
  `PopularityRefreshTask` still runs the refresh first, and the queued path
  leaves nothing queued.
- **After a restart** the fingerprint and the rendered texts are gone, so the
  first match reads and renders every post: about 3.3 s at 2,000 posts (spec,
  "Measurements"). Later matches render only edited posts, but any change
  scores and matches the whole corpus again (about 1.6 s at 2,000 posts).
- **Measuring it.** `RelatedMatchBenchmark` (test scope, run by hand, never by
  the build) times the scorer and matcher alone and the whole match against
  Testcontainers PostgreSQL on generated posts, optionally under Flight
  Recorder; the command is in the spec, "Measured again, 2026-12-18".
  `RelatedPicksReferenceTest` holds the shipped picks to a plain computation of
  the same rule (scores within 1e-9), and `TfIdfScorerTest` pins a digest of
  every score of a generated corpus to the last bit, as release 0.23.0 gave
  them, so a faster scorer cannot change a score unseen. That digest follows
  `HashMap` iteration order: re-check it when the JDK moves.

### Reading the picks

- `GET /api/v1/weblogs/{handle}/related-posts` (MCP `weblogs`
  `list_related_posts`) lists a weblog's stored picks with `score`,
  `position` and `scorer`, plus `lastRun`. This is how links are inspected,
  since nobody approves them. A pick the pages would not show is left out of
  `items` but still counted in `total`. `lastRun.error` goes only to site
  administrators; a weblog owner sees the state alone, because the text may
  name hosts or paths.
- In the database: `pressroom_entry_match` (`entryid`, `matchid`, `position`,
  `score`, `scorer`) and the single row of `pressroom_entry_match_run`
  (`state`, `finished`, `scorer`, `posts`, `links`, `error`). The row is the
  last match that did work: one that finds the fingerprint unchanged stops
  before it writes anything, so `finished` is when picks were last stored or a
  match last failed, not when one last looked.
- In the log: `Related posts: N posts compared, M picks stored` at INFO after
  each match that stored picks; `Related posts: the match failed; the last picks
  stand` at ERROR.
- Clicks: links carry `data-umami-event="related-blog"`.

### Configuration

Startup properties (`pressroom.properties`; in production the `PRESSROOM_*`
form in `.env`, see configuration.md; a change needs a restart):

| Key | Default | Meaning |
|---|---|---|
| `related.scorer` | `tfidf` | The scorer. Any other value stops startup with a message naming it. |
| `related.tfidf.minScore` | `0.12` | A pair scoring below this is not offered. |
| `related.tfidf.duplicateScore` | `0.60` | A pair at or above this is a near-copy and is not offered. Must be above `minScore`, or startup stops. |

The scorer's id and thresholds are part of the fingerprint, so changing any
of them rematches everything at the next match. How often matching runs is
`site.discovery.refreshSeconds` (runtime, Global Config), shared with the
discovery refresh.

### Adding a scorer (for example embeddings)

The seam is `SimilarityScorer`: `id()`, `minScore()`, `duplicateScore()` and
`score(List<PostText>)`, which returns `Similarities.between(entryId,
otherEntryId)`. The picks' storage, the matcher, pages, settings and the API
do not change. Wiring it is a name in `SimilarityScorers.fromConfig` for a
scorer that needs only its settings; one that keeps vectors (step 3) needs the
`JPAPersistenceStrategy` as well, so the factory and the bean method that calls
it (`WebloggerBeanConfig.similarityScorer`) change to pass it in.

1. Write the class beside `TfIdfScorer`. Its `id()` names the method, model
   and dimensions and carries a version (`qwen3-0.6b-1024-1`): it is stored
   with each pick and is part of the fingerprint, so a new id rematches
   everything. Its thresholds are on its own scale; 0.12 means nothing to an
   embedding.
2. `score()` gets every eligible post of the site and runs on the background
   thread. `between()` is called about |A| x |B| times for each pair of
   listing and listed blog, so make it cheap: keep normalised vectors and
   take a dot product. The matcher asks about one post against every post of
   a blog in a row, from one thread, so the `Similarities` may keep state for
   that post between calls (TF-IDF keeps it as a dense row of weights). If a
   model service is down, throw `ScorerUnavailableException`: the last picks
   stand and the run row says `FAILED`.
3. Keep vectors in a table of its own (a new migration), keyed by entry,
   model, dimensions and a hash of the text, and embed only posts that are new
   or changed (`PostText.updated`). Nothing in the package assumes a
   dimension or pgvector. A scorer that mixes words and embeddings is just
   another implementation.
4. Give it a name in `SimilarityScorers.fromConfig` (and, if it keeps
   vectors, the strategy, as above), its own threshold keys
   (`related.<name>.minScore`, `.duplicateScore`) with defaults in
   `pressroom.properties`, and tests like `TfIdfScorerTest` and
   `SimilarityScorersTest`. `MutualMatcherTest` already runs the matcher with
   a stub on another scale, so the matcher needs nothing.
5. Judge it against the grades (below) before making it the default.

### Judging a scorer against `grades.tsv`

`docs/superpowers/specs/2026-12-17-related-blogs-eval/grades.tsv` holds 1,137
pairs, `source` and `candidate` as `handle/anchor`, each graded 0 to 2 by two
blind graders. A pair is useful when the mean of the two grades is 1 or more
(57 pairs), useful or borderline when it is 0.5 or more (116). The pairs are
`ml` with `dothemath`, `investing` with `marketupdates`, and `agenticdev`
with `wikantik`. `ml` was 41 wiki articles standing in for a machine
learning blog; they are not posts of this site, so to repeat those pairs the
same articles must be loaded as a blog first.

1. Run the new scorer through `MutualMatcher` over a copy of the production
   posts (restored into a dev database, never against production), with the
   same three pairs of blogs listing each other.
2. Keep the first two picks of each post, as a page shows them, and look up
   each pick as `source`, `candidate` in `grades.tsv`.
3. Report: links, posts with a link, the share useful, the share useful or
   borderline, and how many picks have no grade. If more than a few have no
   grade, grade those blind the same way before comparing; an ungraded pick is
   not a good one.
4. Compare with TF-IDF's row in the spec ("Evidence"): 26 links, 17 posts,
   73% useful, 81% useful or borderline. Replace TF-IDF only if the new scorer
   is at least as useful and finds at least as many useful links. Choose its
   thresholds on these pairs, and expect somewhat worse in production, as
   with TF-IDF.
5. Measure it at 2,000 posts within the production heap as the spec did.

## Browser coverage

`RelatedBlogsIT` names a related blog in the settings, presses Maintenance
"Refresh now", reloads the post until "From related blogs" appears, and
follows the link, with the real TF-IDF scorer and no pick stored by hand.

`DiscoveryIT` (read lock on `GLOBAL_CONFIG`: `/` is the discovery page only
while no site page or blog is the front door). It was written after the
behaviour; analytics is not configured in the IT stack, so no
assertion depends on a score. `frontPageShowsSections` and
`blogPageLinksHome` do depend on the seeded `it_weblog` entry being an
eligible post (the headline link; the block's posts from other blogs).
