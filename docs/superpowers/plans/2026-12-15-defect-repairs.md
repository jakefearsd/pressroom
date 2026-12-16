# Defect Repairs (2026-12-15 hunt) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Repair the eight defects DR-1..DR-8 of the 2026-12-15 hunt.

**Architecture:** Eight independent, small repairs, one task and one commit each, in the classes that hold the defect. Two carry a ruling: `active` means "listed" only (Task 1), and the GPS-strip setting is removed (Task 8). Task 9 closes with docs and the full gates.

**Tech Stack:** Java 25, Spring Boot 4.2, JPA/EclipseLink on PostgreSQL 19, Velocity, commonmark, Lucene, commons-text, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-12-15-defect-repairs-design.md`

## Global Constraints

- Work on `master`, one local commit per task. **Never push.**
- Test first: every test below is run and seen to fail for the stated reason before the code that passes it.
- During Tasks 1-8 run single classes only: `mvn -pl app test -Dtest=<Class>`, behind the busy check in `CLAUDE.md`. The full suite and gates run once, in Task 9, as `flock /tmp/claude-1000/pressroom-build.lock mvn clean install`.
- Gates that fail the build: PMD, CPD, SpotBugs, `-Xlint:all`, JaCoCo floors, diff coverage ~90% on changed lines. No new suppression without a reason at the site.
- Paths below are under `app/src/main/java/com/wikantik/pressroom/` (tests: `app/src/test/java/com/wikantik/pressroom/`) unless they start with `app/`, `docs/` or `bin/`.
- Velocity is lenient: deleting or renaming a Java member a `.vm` can reach means grepping `app/src/main/webapp/themes` and `app/src/main/webapp/WEB-INF/velocity` first.
- Commit messages follow the repo's style (`fix: <what a user sees> (DR-n)`) and end with the session's attribution lines.

## Review Focus

1. A scheduled post on an unlisted blog whose time has come: it must still be published (Task 1 pins it; the task query shares the code being changed).
2. A blog with `visible=false`: comments and follows must still answer not-found after the `active` check goes (Task 1).
3. An FAQ answer holding a nested block tag (`[image]`) or a fenced code block with a blank line: the `<dl>` must stay one HTML block (Task 4).
4. A search match at the very start or end of unspaced text, and text made of emoji: no exception, no half surrogate pair (Task 5).
5. A photo with no GPS block, and a private directory: coordinates stay null, the map stays empty (Task 8).

---

### Task 1: `active` means listed only (DR-1)

**Files:**
- Modify: `business/reader/ReaderVisibility.java`, `business/reader/ReaderStore.java` (three SQL constants)
- Modify: `pojos/WeblogEntrySearchCriteria.java`, `business/jpa/JPAWeblogEntryManagerImpl.java:953-957`, `ui/rendering/pagers/WeblogEntriesListPager.java`
- Modify: `docs/dev/discovery.md`, `docs/dev/comments.md`, `docs/superpowers/specs/2026-11-26-reader-and-admin-experience-design.md:219`
- Test: `business/reader/ReaderVisibilityTest.java`, `business/reader/ReaderStateServiceTest.java`, `business/comments/CommentServiceTest.java`, `ui/controllers/core/CommentsControllerTest.java`, `business/PublishedEntriesInBoxTest.java`, `ui/rendering/pagers/WeblogEntriesListPagerTest.java`

**Interfaces:**
- Produces: `WeblogEntrySearchCriteria.listedOnly()` (fluent, returns `this`) and `boolean isListedOnly()`. It has effect only when no weblog is set.

- [ ] **Step 1: Rewrite the tests that pin the old rule, and add the new ones**

  - `ReaderVisibilityTest.aBlogIsVisibleWhenActiveAndPublic` becomes `aBlogIsVisibleWhenPublicWhetherListedOrNot`: `(active=false, visible=true)` is visible; `(active=true, visible=false)` and `(visible=null)` are not.
  - `CommentServiceTest.anEntryOfADeactivatedBlogIsNotFoundAndStoresNothing` becomes `anEntryOfAnUnlistedBlogTakesAComment`: with `setActive(a, false)`, `post(reader, ea, BODY).refusal()` is null, `whyNot` is null and `countOn(a)` is 1. Add `anEntryOfAHiddenBlogIsNotFoundAndStoresNothing`: the same three assertions as the old test, with `visible=false` set through a `setVisible(a, false)` helper written like `setActive`.
  - `CommentsControllerTest.theSessionAnswers404ForAnEntryOfADeactivatedBlog` becomes `theSessionAnswers200ForAnEntryOfAnUnlistedBlog` (same body, expects 200).
  - `ReaderStateServiceTest`: add `aFollowAndASaveOnAnUnlistedBlogStayListed`: follow a blog and save one of its entries, set `active=false`, assert the following list and the saved list still hold them and `isFollowing` is true.
  - `PublishedEntriesInBoxTest` (it has the helpers `weblog(handle, edit)` and `post(weblog, anchor, status, edit)`; build a listed blog with a plain and a `noindex` post, an inactive blog with a published and a SCHEDULED post, and a post in the site space; `anchorsOf(criteria)` maps `getWeblogEntries` to anchors): add

    ```java
    @Test
    void theListedOnlySiteListLeavesOutUnlistedBlogsTheSiteSpaceAndNoindexPosts() throws Exception {
        // listed blog: one plain post, one noindex post; inactive blog: one post; site space: one post
        List<String> anchors = anchorsOf(new WeblogEntrySearchCriteria().status(PubStatus.PUBLISHED).listedOnly());
        assertTrue(anchors.contains(plainAnchor));
        assertFalse(anchors.contains(noindexAnchor));
        assertFalse(anchors.contains(inactiveAnchor));
        assertFalse(anchors.contains(siteSpaceAnchor));
    }

    @Test
    void withoutListedOnlyTheSiteQueryStillSeesAnUnlistedBlog() throws Exception {
        // what ScheduledEntriesTask relies on
        List<String> anchors = anchorsOf(new WeblogEntrySearchCriteria().status(PubStatus.SCHEDULED).until(inAnHour));
        assertTrue(anchors.contains(scheduledOnInactiveAnchor));
    }
    ```
  - `WeblogEntriesListPagerTest`: add `withNoWeblogThePagerAsksForListedEntriesOnly`: capture the criteria passed to `getWeblogEntries` for a pager built with a null weblog and assert `isListedOnly()`; with a weblog, assert it is false.

- [ ] **Step 2: Run them and watch them fail**

  Run each class with `-Dtest=`. Expected: the reader and comment tests fail on `NOT_FOUND`/404/empty lists; the two list tests fail to compile (`listedOnly` undefined).

- [ ] **Step 3: Drop `active` from the reader rule**

  `ReaderVisibility.isVisible(Weblog)` checks `visible` only; its javadoc and the class javadoc say "publicly visible (listed or not)". In `ReaderStore`, remove `w.isactive = true AND ` from `VISIBLE`, `FOLLOWING` and `IS_FOLLOWING`.

- [ ] **Step 4: Add the listed-only criterion**

  `WeblogEntrySearchCriteria`: field `listedOnly`, `listedOnly()`, `isListedOnly()`. In `JPAWeblogEntryManagerImpl.getWeblogEntries`, in the no-weblog branch and only when `isListedOnly()`, append after the `visible` predicate (bound through `params`, as `DISCOVERY_CANDIDATES` at line 1073 states the same rule):

  ```
   AND e.website.active = TRUE AND e.website.siteSpace = FALSE AND (e.noindex IS NULL OR e.noindex = FALSE)
  ```

  `WeblogEntriesListPager` calls `wesc.listedOnly()` when its weblog is null.

- [ ] **Step 5: Run the six test classes; all pass**

- [ ] **Step 6: Docs**

  `docs/dev/discovery.md`: a short section "What `active` means" stating the spec's ruling and the list of places that honour it (discovery, site search, `SeoController` sitemap, the listed-only site list). `docs/dev/comments.md`: a blog's `visible` flag, not `active`, decides whether comments are taken. Reader spec line 219: "on a weblog that is publicly visible (amended 2026-12-15, DR-1)".

- [ ] **Step 7: Commit** `fix: an unlisted blog takes comments and follows, and stays out of the site-wide feed (DR-1)`

---

### Task 2: Feeds stay well-formed whatever a title holds (DR-2)

**Files:**
- Modify: `ui/rendering/model/UtilitiesModel.java:437`
- Test: `ui/rendering/model/UtilitiesModelTest.java`, `ui/rendering/servlets/FeedServletRenderingTest.java`

- [ ] **Step 1: Write the failing tests**

  ```java
  // UtilitiesModelTest
  @Test
  void escapeXmlDropsWhatXml10Forbids() {
      assertEquals("abcd", model.escapeXML("a\u0008b\u000Bc\u0001d"));
      assertEquals("a\tb\nc\rd", model.escapeXML("a\tb\nc\rd"));
      assertEquals("ab", model.escapeXML("a\uD83Db"));           // unpaired surrogate
      assertEquals("&lt;a&gt; &amp; &quot;b&quot;", model.escapeXML("<a> & \"b\""));
  }
  ```

  `FeedServletRenderingTest.aFeedWithAControlCharacterInATitleIsWellFormed`: publish an entry titled `"Deck\u000Bview"`, fetch the Atom entries feed and parse the body with the DOM parser the neighbouring `aFeedWhoseSelfLinkCarriesTwoParametersIsWellFormed` uses; assert the entry's `<title>` text is `Deckview`.

- [ ] **Step 2: Run; expect `a&#8;b&#11;c&#1;d` and a `SAXParseException`**

- [ ] **Step 3: `escapeXML` calls `StringEscapeUtils.escapeXml10`**; its javadoc says why (the feeds declare XML 1.0).

- [ ] **Step 4: Run both classes; pass**

- [ ] **Step 5: Commit** `fix: a control character in a title no longer makes the feed invalid XML (DR-2)`

---

### Task 3: "Publish now" means now (DR-3)

**Files:**
- Modify: `pojos/WeblogEntry.java:770-778`, the comment at `business/jpa/JPAWeblogEntryManagerImpl.java:429-431`
- Test: `pojos/WeblogEntryTransitionsTest.java`

- [ ] **Step 1: Write the failing tests**

  `publishedWithinAMinuteStaysPublished` becomes:

  ```java
  @Test
  void publishedWithinAMinuteIsPublishedNow() {
      WeblogEntry e = new WeblogEntry();
      e.setStatus(PubStatus.PUBLISHED);
      e.setPubTime(new Timestamp(NOW.getTime() + 59_000L));
      e.scheduleIfFuture(NOW);
      assertEquals(PubStatus.PUBLISHED, e.getStatus());
      assertEquals(NOW, e.getPubTime());
  }

  @Test
  void aPastPubTimeIsNotMoved() {
      WeblogEntry e = new WeblogEntry();
      e.setStatus(PubStatus.PUBLISHED);
      Timestamp past = new Timestamp(NOW.getTime() - 86_400_000L);
      e.setPubTime(past);
      e.scheduleIfFuture(NOW);
      assertEquals(past, e.getPubTime());
  }
  ```

  Add to `aDraftInTheFutureStaysADraft`: its `pubTime` is unchanged.

- [ ] **Step 2: Run; `publishedWithinAMinuteIsPublishedNow` fails on the pubTime**

- [ ] **Step 3: In `scheduleIfFuture(Timestamp now)`**, a PUBLISHED entry whose `pubTime` is after `now` but not more than `MIN_IN_MS` ahead gets `pubTime = new Timestamp(now.getTime())`. Javadoc and the manager's comment state both halves and the reason (listings ask for `pubTime <= now`, and nothing expires a cached page when the time comes).

- [ ] **Step 4: Run; pass.** Also run `-Dtest=EntriesApi*Test` once: any test that posts a near-future `pubTime` and reads it back now sees the clamped value; fix the expectation, not the rule.

- [ ] **Step 5: Commit** `fix: a post published a few seconds ahead appears at once in lists and feeds (DR-3)`

---

### Task 4: `[faq]` renders Markdown (DR-4)

**Files:**
- Modify: `business/shortcodes/BlockMarkup.java`, `business/shortcodes/FaqBlocks.java`, `business/shortcodes/FaqShortcode.java`, `business/jsonld/EntryJsonLd.java:293-295`
- Modify if needed: `app/src/main/webapp/themes/{journal,travel,portfolio}/*-custom.css` (`.faq dd` rules), `docs/dev/content-features.md`
- Test: `business/shortcodes/FaqShortcodeTest.java`, `business/shortcodes/BlockMarkupTest.java`, `business/jsonld/EntryJsonLdTest.java`

**Interfaces:**
- Produces: `static String BlockMarkup.inlineBody(String body)`: `body(body)`, with the wrapping `<p>`..`</p>` removed when the result is exactly one paragraph. `FaqBlocks.Qa.questionHtml()` and `answerHtml()` (public): `BlockMarkup.inlineBody` of each side.

- [ ] **Step 1: Write the failing tests**

  ```java
  // BlockMarkupTest
  @Test
  void inlineBodyUnwrapsOneParagraphAndKeepsTwo() {
      assertEquals("<strong>Yes</strong>, in June.", BlockMarkup.inlineBody("**Yes**, in June."));
      assertEquals("<p>One.</p>\n<p>Two.</p>", BlockMarkup.inlineBody("One.\n\nTwo."));
      assertEquals("", BlockMarkup.inlineBody(" "));
  }

  // FaqShortcodeTest
  @Test
  void questionsAndAnswersRenderAsMarkdown() {
      String html = render("[q]Is it *ok*?[/q][a]**Yes**, see [docs](https://x.y/z).[/a]");
      assertTrue(html.contains("<dt>Is it <em>ok</em>?</dt>"), html);
      assertTrue(html.contains("<dd><strong>Yes</strong>, see <a href=\"https://x.y/z\">docs</a>.</dd>"), html);
  }

  @Test
  void aTwoParagraphAnswerStaysInsideItsDdThroughTheOuterMarkdownPass() {
      String html = MarkdownRenderer.render(render("[q]Q?[/q][a]First.\n\nSecond with `code`.[/a]"));
      assertTrue(html.contains("<dd><p>First.</p>"), html);
      assertTrue(html.contains("<p>Second with <code>code</code>.</p></dd>"), html);
      assertFalse(html.contains("</dd></p>"), html);
  }
  ```

  Update `rendersPairsAsADefinitionList` to the new exact string: the same `<dl class="faq">` with one `<dt>`/`<dd>` per pair, wrapped as `BlockMarkup.finish` wraps it (blank line before and after). `answerHtmlIsEmittedVerbatimForTheDownstreamSanitizer` keeps its assertion (inline HTML passes through Markdown unchanged). In `EntryJsonLdTest` add `faqStructuredDataCarriesRenderedWordsNotMarkup`: an entry whose text is the first FAQ above yields `name` = `Is it ok?` and `text` = `Yes, see docs.`.

- [ ] **Step 2: Run the three classes; the new tests fail** (literal `*ok*`, `</dd></p>`, `**Yes**`, and `inlineBody` undefined).

- [ ] **Step 3: Implement**

  - `BlockMarkup`: add `dl`, `dt`, `dd` to `ELEMENTS`; add `inlineBody`.
  - `FaqBlocks.Qa`: add `questionHtml()` and `answerHtml()`.
  - `FaqShortcode.render`: `BlockMarkup.finish(BlockMarkup.tag("dl", "faq", ...))`, each pair one `BlockMarkup.tag("dt", null, pair.questionHtml())` and `tag("dd", null, pair.answerHtml())`, a line break between elements. Remove the `@SuppressFBWarnings` if SpotBugs no longer reports the method; update the class javadoc.
  - `EntryJsonLd.questionsOf`: `plainText(pair.questionHtml())`, `plainText(pair.answerHtml())`.

- [ ] **Step 4: Run the three classes plus `-Dtest=*Shortcode*Test,HTMLSanitizer*Test`; pass.** A test that pins `BlockMarkup`'s element list against the sanitizer's allow-list is updated to include the three elements, which the sanitizer already allows.

- [ ] **Step 5: Check the themes.** With `./pressroom dev`, view a post holding a one-paragraph and a two-paragraph FAQ in the journal, travel and portfolio themes. If the two-paragraph `<dd>` shows a gap above its first line, add `.faq dd > p:first-child { margin-top: 0 }` and `.faq dd > p:last-child { margin-bottom: 0 }` beside each theme's `.faq dd` rule.

- [ ] **Step 6: Docs and commit.** `docs/dev/content-features.md`: the `[faq]` paragraph says both sides are Markdown. Commit `fix: [faq] questions and answers render Markdown, and a blank line no longer breaks the list (DR-4)`

---

### Task 5: Text without spaces (DR-5)

**Files:**
- Modify: `business/search/lucene/Snippets.java` (`WindowFormatter.format`), `pojos/wrapper/WeblogEntryWrapper.java:340-351`
- Test: `business/search/lucene/SnippetsTest.java`, `pojos/wrapper/WeblogEntryWrapperTest.java`

**Interfaces:**
- Produces: `static int WeblogEntryWrapper.readingMinutes(String plainText)` (package-private, pure); `getReadingMinutes()` delegates to it. `static final int UNSPACED_CHARS_PER_MINUTE = 500`.

- [ ] **Step 1: Write the failing tests**

  ```java
  // SnippetsTest
  private static String unmarked(String html) {
      return html.replace("<mark>", "").replace("</mark>", "");
  }

  @Test
  void aMatchInTextWithoutSpacesStillGetsAWindow() throws Exception {
      String text = "漢字".repeat(200) + "quokka" + "漢字".repeat(200);
      String html = html(text, "quokka", 160);
      assertTrue(html.contains("<mark>quokka</mark>"), html);
      int length = unmarked(html).length();
      assertTrue(length >= 120 && length <= 170, "window of about 160, was " + length);
  }

  @Test
  void aWindowNeverCutsASurrogatePair() throws Exception {
      String html = html("😀".repeat(150) + "quokka" + "😀".repeat(150), "quokka", 161);
      String plain = unmarked(html);
      assertTrue(Character.isHighSurrogate(plain.charAt(0)) || plain.startsWith("quokka"), plain);
      assertFalse(Character.isHighSurrogate(plain.charAt(plain.length() - 1)), plain);
  }

  @Test
  void aMatchAtTheStartAndAtTheEndOfUnspacedTextIsShown() throws Exception {
      assertTrue(html("quokka" + "漢字".repeat(200), "quokka", 160).startsWith("<mark>quokka</mark>"));
      assertTrue(html("漢字".repeat(200) + "quokka", "quokka", 160).endsWith("<mark>quokka</mark>"));
  }

  // WeblogEntryWrapperTest
  @Test
  void readingMinutesCountUnspacedScriptsByCharacter() {
      assertEquals(2, WeblogEntryWrapper.readingMinutes("字".repeat(501)));
      assertEquals(1, WeblogEntryWrapper.readingMinutes("字".repeat(500)));
      assertEquals(2, WeblogEntryWrapper.readingMinutes("word ".repeat(230) + "ก".repeat(10)));
      assertEquals(1, WeblogEntryWrapper.readingMinutes("word ".repeat(115) + "かな".repeat(125)));
      assertEquals(2, WeblogEntryWrapper.readingMinutes("word\n".repeat(231)));
      assertEquals(1, WeblogEntryWrapper.readingMinutes(null));
  }
  ```

- [ ] **Step 2: Run; the window test fails with a length of 6, the reading test fails to compile**

- [ ] **Step 3: Implement**

  - `WindowFormatter.format`: keep the first cut positions (`firstStart - maxChars / 4`, and `from + maxChars`). When the walk to a word boundary reaches the match itself without meeting whitespace, use the first cut instead, moved off the second half of a surrogate pair (start: forward one; end: back one).
  - `readingMinutes`: walk code points; one in `Character.UnicodeScript` HAN, HIRAGANA, KATAKANA, THAI, LAO, KHMER or MYANMAR counts as a character and ends a word; any other run of non-whitespace is one word. Result: `max(1, ceil(words / 230.0 + chars / 500.0))`.

- [ ] **Step 4: Run both classes; pass** (the existing 230-word assertions included).

- [ ] **Step 5: Commit** `fix: search snippets and reading time work for text written without spaces (DR-5)`

---

### Task 6: Day archive neighbours (DR-6)

**Files:**
- Modify: `ui/rendering/pagers/WeblogEntriesPeriodPager.java:49,59`
- Test: create `ui/rendering/pagers/WeblogEntriesPeriodPagerTest.java`

- [ ] **Step 1: Write the failing test**

  ```java
  class WeblogEntriesPeriodPagerTest {
      private static final TimeZone NEW_YORK = TimeZone.getTimeZone("America/New_York");

      private static Calendar at(int day, int hour, int minute, int second) {
          Calendar cal = Calendar.getInstance(NEW_YORK);
          cal.clear();
          cal.set(2026, Calendar.DECEMBER, day, hour, minute, second);
          return cal;
      }

      @Test
      void theDayBeforeAnAfternoonEndsAtOneSecondToMidnight() {
          Date prev = WeblogEntriesPeriodPager.Period.DAY.prev(at(15, 15, 30, 0).getTime(), Calendar.getInstance(NEW_YORK));
          assertEquals(at(14, 23, 59, 59).getTime(), prev);
      }

      @Test
      void theDayAfterAnAfternoonStartsAtMidnight() {
          Date next = WeblogEntriesPeriodPager.Period.DAY.next(at(15, 15, 30, 0).getTime(), Calendar.getInstance(NEW_YORK));
          assertEquals(at(16, 0, 0, 0).getTime(), next);
      }
  }
  ```

  Compare to the second (the pager does not clear milliseconds): build the input with `cal.clear()` as above, so both sides hold zero milliseconds.

- [ ] **Step 2: Run; expect `prev` = Dec 15 11:59:59 and `next` = Dec 16 12:00:00**

- [ ] **Step 3: `Calendar.HOUR` becomes `Calendar.HOUR_OF_DAY` on both lines.** `grep -rn "Calendar.HOUR\b" app/src/main/java` must then be empty.

- [ ] **Step 4: Run the new class and `-Dtest=WeblogEntries*PagerTest`; pass**

- [ ] **Step 5: Commit** `fix: a day archive's previous and next links use the 24-hour clock (DR-6)`

---

### Task 7: Every setting a template reads expires cached pages (DR-7)

**Files:**
- Modify: `ui/controllers/SiteSettingsEffects.java:36-44`
- Test: `ui/controllers/SiteSettingsEffectsTest.java`; create `ui/controllers/RenderedPageInputsRatchetTest.java`

- [ ] **Step 1: Write the failing tests**

  ```java
  // SiteSettingsEffectsTest
  @Test
  void theSettingsATemplateCanReadExpireCachedPages() {
      assertTrue(SiteSettingsEffects.RENDERED_PAGE_INPUTS.containsAll(
              List.of("user.hideUserNames", "site.adminemail", "site.frontpage.weblog.aggregated")));
  }
  ```

  `RenderedPageInputsRatchetTest.everyRuntimeSettingAModelOrWrapperReadsIsARenderedPageInput`: read every `.java` file under `app/src/main/java/com/wikantik/pressroom/ui/rendering/model` and `.../pojos/wrapper`; collect group 1 of `WebloggerRuntimeConfig\.get\w*Property\("([^"]+)"\)`, and in `ConfigModel.java` also of `\bget(?:Int|Boolean)?Property\("([^"]+)"\)`; assert the set minus `RENDERED_PAGE_INPUTS` is `Set.of()`, with the offending names in the failure message. Its javadoc says a new name goes into `RENDERED_PAGE_INPUTS`, never into the expected set.

- [ ] **Step 2: Run; both fail naming `user.hideUserNames` and `site.adminemail`**

- [ ] **Step 3: Add the three names to `RENDERED_PAGE_INPUTS`**; the constant's javadoc names what each new one feeds (author names, `$config.siteEmail`, the aggregated front-page blog).

- [ ] **Step 4: Run both classes; pass.** `aChangeToEachRenderedPageInputMovesEveryWeblogAndTheSiteSpaceAndClearsTheCache` covers the new names by its loop.

- [ ] **Step 5: Commit** `fix: changing "hide user names" and two more site settings expires cached pages (DR-7)`

---

### Task 8: Photo locations are kept; the strip setting goes (DR-8)

**Files:**
- Modify: `business/jpa/ImageDerivatives.java:124-153`
- Modify: `app/src/main/resources/com/wikantik/pressroom/config/runtimeConfigDefs.xml:241-244` (remove the `property-def`), `app/src/main/resources/ApplicationResources.properties:155` (remove `configForm.stripGpsData`; also from any `ApplicationResources_*.properties` that carries it)
- Create: `bin/db/migrations/V068__drop_strip_gps_setting.sql`
- Modify (comments and docs that name the setting): `pojos/MediaFile.java:559,572`, `pojos/wrapper/MediaFileWrapper.java:283`, `business/shortcodes/MapShortcode.java:56,305`, `docs/dev/media.md:15-17`
- Test: `business/MediaFileTest.java:1485-1525`, `business/shortcodes/MapShortcodeTest.java:360`, `ui/rendering/servlets/TravelShortcodeRenderingTest.java:149`

- [ ] **Step 1: Rewrite the tests**

  In `MediaFileTest`, the pair of tests around line 1491 that upload a GPS-bearing fixture with the setting on and off become one, `anUploadKeepsItsGpsCoordinates`: no config override, and the stored `MediaFile` has the fixture's latitude and longitude (the values the "strip off" test asserts today). Add `regeneratingRenditionsFillsInCoordinatesMissingFromAnOlderUpload`: null both columns on the stored file, call `regenerateRenditions(weblog)`, assert they are back. Delete the helper that sets `uploads.exif.stripGps`. In `MapShortcodeTest` and `TravelShortcodeRenderingTest`, drop the workaround the comments at the lines above describe (setting coordinates by hand or switching the setting) where an upload now provides them; keep the test that a private directory yields no pins, and the one for a directory whose photos carry no GPS.

- [ ] **Step 2: Run `-Dtest=MediaFileTest`; `anUploadKeepsItsGpsCoordinates` fails with null coordinates**

- [ ] **Step 3: Implement**

  - `ImageDerivatives.extractExif`: set `exif.gpsLatitude` and `exif.gpsLongitude` unconditionally; drop the `WebloggerRuntimeConfig` read and rewrite the javadoc.
  - Remove the `property-def` and the message key. Run `grep -rn "stripGps" app/src docs/dev docs/api` until only the migration and the release notes of earlier versions remain; fix each comment to say what is true now.
  - `V068__drop_strip_gps_setting.sql`:

    ```sql
    -- The uploads.exif.stripGps site setting is gone (DR-8): an upload's GPS
    -- coordinates are always recorded. Idempotent.
    DELETE FROM pressroom_properties WHERE name = 'uploads.exif.stripGps';
    ```

- [ ] **Step 4: Run** `-Dtest=MediaFileTest,MapShortcodeTest,TravelShortcodeRenderingTest,MessageKeyTest,*Migration*Test,*RuntimeConfig*Test,*ConfigApi*Test`; pass. A test that lists the config definitions or the admin config API's property names is updated to the list without the setting.

- [ ] **Step 5: Regenerate the API schema if it lists config property names** (`grep -n stripGps app/frontend/src/admin/api/openapi.json docs/api/README.md`; both are empty today, so expect nothing to do).

- [ ] **Step 6: Docs and commit.** `docs/dev/media.md`: upload records EXIF and GPS coordinates; the original is never modified; a private directory's photos never reach a public map. Commit `fix: photo locations are kept; the setting that claimed to strip them is removed (DR-8)`

---

### Task 9: Close the wave

**Files:**
- Modify: `docs/releases/` (the next release's notes, in the form of `docs/releases/0.22.6.md`), the spec's status line

- [ ] **Step 1: Release notes.** One line per DR in the words a blog owner would use. Under upgrade notes: (a) "Weblog is active" now only controls listings, and comments on an unlisted blog work again; (b) the "Strip GPS" site setting is gone; to fill in the coordinates of photos uploaded before, run "Regenerate renditions" for each blog once after deploying (the originals still hold them).

- [ ] **Step 2: Full build and gates**

  Run: `flock /tmp/claude-1000/pressroom-build.lock mvn clean install`
  Expected: BUILD SUCCESS, zero PMD/CPD/SpotBugs violations, JaCoCo floors met. Then `bin/check-diff-coverage.sh` over the wave's commits: at or above the threshold.

- [ ] **Step 3: Browser suite**, because Task 1 changes what a reader may do and Task 4 changes rendered markup: `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit`. Expected: green at `/`.

- [ ] **Step 4: Mark the spec** "Status: implemented, unreleased", delete this plan file, and commit `docs: defect repairs DR-1..8, release notes`. Do not push, tag or deploy.
