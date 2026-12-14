# Admin UI robustness and completeness wave (0.22.5)

Status: shipped in 0.22.5 (approved by Jake 2026-12-14: all five stages, in
sequence; rail grouping Write / Appearance / Site / Admin with Trash off the
rail; release pushed and deployed to docker1 once the whole set passed end to
end).

Deviations decided during the work: the media library, media upload, media
file and entries list routes are guarded at `edit_draft`, not their rail
level, because contributors use them (read-only library, own drafts, media
writes the API allows); the trash stays `post`. The version check of 3.3 is
read-then-write without the row lock the entry/page guard takes (follow-up).
Emptying a strand while unticking it still sends the parts first (the API
refuses `strand:false` while parts remain).

Source: a read-only audit of `app/frontend/src/admin` on 2026-12-14 (robustness,
completeness against `openapi.json`, simplification). Paths below are relative to
`app/frontend/src/admin` unless they start with `app/`, `docs/` or `bin/`.

## Ground rules for every stage

- Stages run **one after another on `master`**, each ending in its own local
  commit(s). No worktrees, no push.
- **Test first** (CLAUDE.md): each criterion below gets a Vitest (or JUnit for
  server work) test that is seen to fail before the code that passes it.
- **No full runs until the end.** During the stages run only the touched
  Vitest files (`npx vitest run <file>` in `app/frontend`), `npx tsc --noEmit`,
  `npx eslint <files>`, and single JUnit classes (`mvn -pl app test
  -Dtest=Class`, behind the busy check in CLAUDE.md). The full suite, the gates
  and the browser suite at both context paths run once, in stage 6.
- Keep every `Routes`-pinned CSS marker and every id/class an IT selects on
  (`it-selenium/.../support/Routes.java`, `it/support/*.java`). A screen that
  moves files keeps its markup.
- New message keys go into all eight bundles (English until translated).
- Quiet-instrument design (`docs/design/design-system.md`): weight not size,
  caps-label section heads, no new visual language.

## Stage 1: cleanup (no behaviour change except where stated)

1.1 One definition each of `useWeblogOptions`, `useAllWeblogs` and
    `useCategories`, one query key each; the duplicates in
    `screens/people/queries.ts` and `editor/queries.ts` are gone and their callers
    import the survivor. Test: a source scan (Vitest) fails if any of the three
    names is exported from more than one module.
1.2 Migration residue removed: `RailEntry.path` is required; `entryTarget` has
    no `.rol` branch; `Home.tsx`'s `authoring()` fallback and the `legacy` kind of
    `LinkTarget`/`AppLink` are gone except where a real server page is the target
    (sign-in, sign-out); `CHROME_LINKS` keeps only what is live; stale comments
    ("until screens land", "wave by wave", `BaseController.SWITCHER_ACTIONS`)
    are reworded. `rail.test.ts` (the XML drift test) stays.
1.3 Misfiled code moved: `Inbox`, `Members` to `screens/weblog/`; `Templates`,
    `TemplateEdit`, `Stylesheet` to `screens/design/`; `people/useAction.ts` to
    `lib/useAction.ts`; `people/queries.ts` to `api/`. Imports and tests follow.

## Stage 2: robustness foundations, adopted everywhere

2.1 **Leave prompt.** `lib/useLeavePrompt(dirty)` blocks in-app navigation
    (`useBlocker`) with a `ConfirmDialog` ("Leave without saving?", Stay /
    Leave) and sets `beforeunload` while `dirty`. Mounted on every edit screen:
    EntryEditor, PageEditor, Menu, WeblogSettings (with SiteLook), ThemeEdit,
    GlobalConfig, BusinessEdit, UserEdit, Profile, AgentPage, MediaEdit,
    TemplateEdit, Stylesheet. A successful save, or a navigation the screen
    itself starts after saving, is never blocked. Tests: per screen, edit then
    click a rail link shows the dialog; Stay keeps the edit; a clean screen
    navigates without a dialog. The three hand-rolled `beforeunload` effects are
    replaced.
2.2 **Loading, error and retry.** `components/QueryBoundary` renders a quiet
    loading line while a query is pending, `ProblemBanner` with a Retry button
    (`onRetry` → `refetch`) on error, and the screen once data is there.
    `ProblemBanner` gains the optional `onRetry`. Every screen whose primary query
    rendered blank while pending uses it, and `RequireLevel` shows the loading
    line instead of nothing. Tests: pending shows the line; error shows Retry and
    Retry refetches.
2.3 **Cache invalidation helpers.** `api/invalidate.ts` exports
    `invalidateEntries(qc, handle)`, `invalidatePages(qc, handle)` (both
    `['pages', handle]` and `['weblogPages', handle]`), `invalidateMedia`,
    `invalidateComments`, and the counts (`['me','weblogs']`). Every mutating
    path calls the matching helper instead of inline keys. Tests: an entry
    saved in the editor shows its new title in the Entries list without a
    reload; a page created in the page editor appears in the Menu page picker
    and the Settings front-page picker.
2.4 **Route guards from one table.** Every `weblogs/:handle/*` route is wrapped
    in `RequireRouteLevel` at the level its rail entry requires (editor routes at
    `edit_draft`); screens drop their own duplicate guards. A test walks
    `appRoutes` and fails if a weblog route is unguarded or guarded below its rail
    entry's level. A member below the level, by URL, sees the not-found
    treatment and no API call is made.
2.5 **No double submit.** Every row action and dialog confirm is disabled while
    its call runs (Entries trash, Trash restore/delete/empty, Categories edit and
    delete, PagesList and PagesTrash row actions, UserWeblogs, SiteTokens
    revoke). `ConfirmDialog` and `FormDialog` take `pending` and disable their
    confirm button. Test: a second click while the first call is pending sends no
    second request.
2.6 **No silent failures.** A failed clipboard copy and a failed draft write
    (storage full or disabled) show a one-line note in place. Media edit: a
    refused metadata PATCH after a successful file replace still refreshes the
    file, and the crop result merges into the current draft (functional update),
    not the draft captured before the crop.

## Stage 3: conflicts

3.1 **Entry and page "changed elsewhere".** A 409 `entry-changed` /
    `page-changed` on save shows a `components/ConflictPanel` in place of the
    generic banner: "This was changed elsewhere since you opened it", with
    **Load theirs** (discard mine, reload), **Compare** (the server's current
    text against mine, using the existing diff view) and **Save mine anyway**
    (re-send with `expectedContentHash = currentContentHash`). Tests for each
    action.
3.2 **Strand parts after the page.** PageEditor sends the parts `PUT` only after
    the page `PATCH` succeeded; a refused PATCH leaves the parts unchanged. Test.
3.3 **Version check on whole-object saves (API change).** `GET` of a weblog,
    its menu, a template and the stylesheet answer a `version` (an opaque hash of
    exactly the fields that write replaces, computed on the server). The
    matching `PATCH`/`PUT` take an optional `expectedVersion`; when given and not
    current the write stores nothing and answers 409 with new problem codes
    `weblog.changed`, `menu.changed`, `template.changed`, `stylesheet.changed`
    (type `conflict`, extension `currentVersion`). Omitted, the write behaves as
    today (agents and MCP unchanged). A weblog's `version` must NOT change when an
    entry is published (it is not `lastModified`). JUnit per endpoint: match
    saves, mismatch 409 and stores nothing, omitted saves. API docs
    (`docs/api/README.md` sections and the problem table), OpenAPI snapshot,
    `@Schema` descriptions, matrix rows. The admin screens send `expectedVersion`
    and show `ConflictPanel` (Load theirs / Save mine anyway) on the 409.
    WeblogSettings also sends only the fields that changed.

## Stage 4: completeness

4.1 **Redirects screen** `/weblogs/:handle/redirects` (rail: Site group,
    weblog admin): list rules with source, target, hit count, last hit; add a rule
    (source, target) with the server's refusals on their fields; delete behind
    `ConfirmDialog`. `SLUG_HISTORY` rules are labelled as made by a rename.
    `Routes` pins a marker; `LegacyAdminRedirects`/menu XML rows only if the rail
    drift test requires them.
4.2 **Audit screen** `/weblogs/:handle/audit` (rail: Write group, post level):
    SEO tab lists `audit/seo` entries with their gaps in words and a link to each
    entry's editor, with `counts` as a summary and the pager; Images tab lists
    `audit/media` items missing alt text, each linking to its media edit screen.
    Entry editor: an "SEO checks" section in the rail runs
    `audit/seo/entries/{id}` for a saved entry on demand and lists each finding's
    message and severity.
4.3 **Tag suggestions.** The entry editor's tags field suggests existing tags
    from `GET .../tags` as the writer types (prefix match, keyboard selectable);
    free text still allowed.
4.4 **Import from a URL.** The media upload screen has an "Import from a URL"
    form posting `media/imports` (url, name, folder) with refusals in place and
    the imported file shown like an upload.
4.5 **Blog overview** at `/weblogs/:handle` replaces the placeholder: the
    counts Home shows (pending comments, new inquiries, drafts, scheduled), the
    blog's address, and links to the screens its level allows. **Site admin
    overview** at `/admin` replaces the placeholder: discovery, analytics and
    revision status (the hooks Maintenance uses), the `/v1/meta` feature states
    (mail, search, uploads, analytics, reader sign-in) with a sentence for each
    that is off saying it is set in the server's configuration, and links to every
    admin screen. `screens/Placeholders.tsx` is deleted.

## Stage 5: structure

5.1 **Rail regrouping.** Groups `Write` (New entry, Entries, Pages, Media,
    Comments, Inbox, Categories, Audit), `Appearance` (Theme, Stylesheet,
    Templates, Menu), `Site` (Settings, Members, Redirects, Traffic), `Admin`
    unchanged. Trash leaves the rail; Entries links to its trash and Pages to the
    page trash (both already exist as routes). `editor-menu.xml` changes with it
    (the Velocity author menu follows), `rail.test.ts` stays green, new group
    keys in all eight bundles, the old `tabbedmenu.trash` key removed if unused.
5.2 **Shared list pieces.** `lib/useFeedback` (messages, errors, problem,
    `run(fn)`) replaces the hand-rolled state in Trash, Comments, CommentQueue,
    Entries, Categories; `lib/usePagedParams` (offset + `hrefFor`) serves Entries,
    Comments, CommentQueue and Inbox; Trash and PagesTrash share a `TrashTable`;
    Comments and CommentQueue share `useCommentActions` and a `CommentTable`.
5.3 **Shared revisions.** One `components/revisions/` (list, diff modal using
    `useModal`, keep, restore) serves the entry and page editors; inline diff
    styles move to CSS classes.
5.4 **Smaller editors.** WeblogSettings splits into section components over one
    form object; EntryEditor and PageEditor share an editor shell (header, save
    bar, revisions, draft, leave prompt, conflict panel), leaving each with its
    own fields. Behaviour unchanged; existing tests stay green.

## Stage 6: end to end and release

6.1 `mvn clean install` (unit suite, Vitest, every gate) and `mvn verify -Pit`
    at `/` and `-Dit.context.path=pressroom`, through `bin/release.sh 0.22.5`.
    Failures are fixed, not excluded.
6.2 `docs/releases/0.22.5.md`, `docs/dev/admin-ui.md` updated (new shared
    pieces, rail groups, screens), this spec's status set to shipped.
6.3 Push master and `v0.22.5`, watch the Release workflow, deploy to docker1
    with `bin/deploy-host.sh`, smoke-test the admin.
