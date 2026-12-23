# Admin UI

The admin is a React app (`app/frontend/src/admin`) served by one JSP shell. Spec:
`docs/superpowers/specs/2026-11-25-react-admin-migration-design.md`. Every admin screen is React; what is still
server-rendered is listed under "What stays JSP, and why".

## Admin UI

### Structure

- **The shell** is `WEB-INF/jsps/app/Shell.jsp`, served by `AppShellController` for any path under
  `/pressroom-ui/app/` (so a React route needs no server mapping). It loads the stylesheets in this order:
  Bootstrap, Bootstrap Icons, `pressroom-tokens.css`, `pressroom.css`, then `pressroom-editor.css` (the editor
  surface's layout, which the JSP-era `head.jsp` loaded only on the editor screens; the shell is one page for all of
  them, and `AppShellJspTest` pins the order), one JSON bootstrap block (`AppBootstrap`, escaped for a script
  element in Java) and `pressroom-ui/app/admin.js?v=<version>`. No Bootstrap JS: dropdowns, collapses and modals are
  React state.
- **Source layout** (`app/frontend/src/admin`): `router.tsx` (the route table, `createBrowserRouter` under
  `appBasename(contextPath)`, so no code assumes a context path), `routes/` (`railTable.ts`, `visibility.ts`,
  `RequireAdmin`, `siteRoutes.tsx`), `frame/` (banner, rail, footer, flash and session-expiry bars), `screens/`
  (one file or folder per screen; `people/`, `pages/`, `media/`, `traffic/` are groups), `components/` (shared
  widgets), `editor/` (the writing surface), `api/` (the typed client and TanStack Query hooks; `schema.d.ts` is
  generated from `openapi.json`), `lib/`, `forms/`, `i18n/`, `session/`.
- **Routes** (all under `/pressroom-ui/app`): `/` (main menu), `/profile`, `/profile/tokens`, `/weblogs/new`,
  `/weblogs/:handle` (the blog overview, `#weblog-overview`), `/admin` (the site admin overview, `#admin-overview`),
  `/weblogs/:handle/{entries,entries/new,entries/:id,trash,comments,categories,media,media/upload,media/:id,pages,
  pages/new,pages/trash,pages/:id,settings,menu,theme,remove,templates,templates/:id,stylesheet,members,inbox,traffic,redirects,
  audit}`
  and `/admin/{config,setup,businesses,businesses/new,businesses/:id,maintenance,traffic,users,users/new,
  users/:userName,agents/new,agents/:userName,tokens}`. The site space is `weblogs/site-space/{pages,media,theme}`.
  Scopes (`none`, `weblog`, `admin`) say what the frame loads and shows.
- **One route table for the rail**: `routes/railTable.ts` holds the groups and entries (copied from
  `editor-menu.xml` / `admin-menu.xml`; `rail.test.ts` parses the XML and fails on drift, so the XML stays while the
  Velocity theme API `showAuthorMenu` / `MenuModel` still reads it). `routes/visibility.ts` applies the menu rules
  from `/v1/me` (`globalAdmin`, membership level) and `/v1/meta` (`features`). The weblog rail has three groups:
  **Write** (New entry, Entries, Pages, Media files, Comments, Inquiries, Categories, Audit; edit_draft), **Appearance**
  (Theme, Stylesheet, Templates, Menu; weblog admin) and **Site** (Settings, Members, Redirects, Traffic; weblog admin),
  then the global **Server admin** group. The entry trash has no rail row: Entries links to it (post and up), and it lives
  in `OFF_RAIL_ROUTES` (its level, `switchable`, and the rail entry, Entries, that stays marked while it is open), so
  the route guard, the weblog switcher and the highlight still know it. The page trash is linked from Pages.
- **Not on `/api`, so in the bootstrap block**: `site.name`, `site.shortName`, `site.siteSpaceHandle` (the API never
  serves the site space; on that handle the frame fetches no weblog and the rail shows only Pages, Media files and
  Theme), `sessionTimeoutSeconds` and `colophon` (what `footer.jsp` prints, from `Colophon.of`).
- **`t(key, ...args)`** (`i18n/`): no arguments returns the value verbatim, arguments run MessageFormat, exactly
  like the server's `alwaysUseMessageFormat=false`. Bundle values may carry HTML entities (a value like
  `Create &amp; edit`): decode with `plainText`. New message keys go into all eight bundles (English until
  translated); a key composed at run time is listed whole in a header comment of its file (`MessageKeyTest`).
- **Drafts** live under `pressroom.appdraft.v1:`; signing out clears them (`clearAllDrafts`, and the
  `pressroom.js` logout handler for the pages that stay JSP).
- `dangerouslySetInnerHTML` is lint-forbidden outside `DANGEROUS_HTML_ALLOWLIST` (`eslint.config.js`, empty).

### Shared pieces (use these, do not re-derive)

- **`components/Markup`**: the one renderer of a bundle message that carries its own light markup (`b`, `i`,
  `span`, `p`, and `a` with an http(s) or path `href`; everything else is text). No `dangerouslySetInnerHTML`; a
  `<script>` in an argument stays text. Escaping is therefore the renderer's job, not the caller's.
- **`session/flash`** (`useFlash`, `flashState`): a screen hands the next one a one-line message through router
  state (`navigate(to, { state: flashState('...') })`); the receiving screen shows `useFlash()`.
- **`lib/bulk`** (`runBulk`, `BULK_CONCURRENCY = 4`): a bulk action is one API call per item, four at a time,
  never stopping at a failure; the failures come back with their errors so the screen says which and why in place.
  `components/BulkProgress` and `components/SelectionBar` are its UI (the `.selection-bar` grammar: hidden until a
  row is checked, the header checkbox excluded from the count).
- **`lib/permission`** (`useWeblogRights`, `RequireLevel`) and **`routes/RequireAdmin`**: what the server's
  `requiredWeblogPermissionActions` / `requiredGlobalPermissionActions` did for the JSP controllers. A screen needing
  a weblog level wraps itself in `RequireLevel level handle`; a site-admin screen sits behind `RequireAdmin`. Both
  render the not-found treatment (or nothing and fetch nothing) for anyone else, as the API answers 404 for what the
  caller may not see. The server is still the authority; this is what the person is shown.
- **A refused form**: say each problem once, beside its control. `forms/useFieldErrors` marks and focuses the fields a
  problem names, `forms/FormProblem` is the banner for what no control shows (nothing when all are shown: list in
  `controls` only fields that have a `FieldFeedback id={controlId}`), `forms/formWords` gives the form's own sentences:
  `requiredProblem` before the call, `inFormWords` for the API's answer. **Memoise an error built in a render**: a new
  `ApiError` each time takes the focus back at every key press.
- **`lib/reveal`** (`useReveal`): a refusal is brought into the window, never animated; a success out of sight is pinned to
  the top of it (`usePinned`), so Ctrl+S never moves the author. `ProblemBanner` and `ConflictPanel` do it by themselves; `still` marks a banner that answers nothing done on this screen. A success
  line shows again for each new `messages` array, so pass the array a state holds, not one built in the JSX.
- **`frame/ScrollMemory`**: a new screen starts at its top, Back returns to where it was left, a change of the query
  alone moves nothing. The frame answers an unknown weblog with `NotFound` in place of the screen.
- **`components/`**: `ConfirmDialog` and `FormDialog` (every confirmation; there is no `confirm()`), `ProblemBanner`
  (an API problem in place), `EmptyState`
  (`.empty-state`: one sentence, at most one primary action), `StatusPill` (`.status-pill.status-<state>`, the one
  pill for every entry and page state, plus the `unsaved` state of a new entry), `DateTime`, `Pager`,
  `PasswordFields` (show/hide and the "match" line).
- **`screens/media/MediaChooser`**: `<MediaChooser handle imagesOnly? kinds? hideCaptions? onSelect(choice) onCancel />`,
  `choice = {id, name, url, isImage, contentType, file}`; `imagesOnly` lists images outside private folders (what
  featured and share images accept). `kinds` (`image`, `video`, `audio`, `captions`) lists one kind of file, outside
  private folders (a player's files are public): the list API narrows by video, audio or other, and the chooser keeps
  what `mediaKindOf` (`screens/media/shared.ts`, a hand mirror of `MediaKinds.kindOf`) says is of the kind, so a stored
  text/html named .mp4 is never offered. `hideCaptions` is for the insert choosers (a `.vtt` is not insertable alone).
  It does not close itself; the host unmounts it in `onSelect` or `onCancel`.
- **`editor/CodeMirrorField` + `editor/EditorSurface`**: the Markdown surface the entry and page editors share
  (`kind="page"` picks the page preview routes and shell, and `title` is shown above a page's preview): toolbar, the
  preview's place (off, side, full) and width (fit, the default, phone, desktop) with the weblog's theme in the frame, media
  insert, shortcodes (`shortcodeCards.ts`), word count and reading time. The surface fills the window under the
  page's header (`useSurfaceTop`). The preview, its two stored settings, the source marks and the messages between
  the editor and the frame: entries.md, Entry editing, "Live preview". A page has one save, so Ctrl+S and
  Ctrl+Enter both save.
- **`editor/InsertMenu`**: the toolbar's Insert menu (`#shortcodeInsertMenu`, button `#shortcodeInsertButton`),
  `<InsertMenu commands onPick disabled? />`: `commands` are `EditorCommand`s from `editor/rich/commandRegistry`, and it only
  reports the picked command (the host calls its `run`). Two labelled groups, page blocks then content (`editor.insert.group.*`),
  each command in the group its own `group` names, in the order `INSERT_ORDER` (`shortcodeCards.ts`) gives (`inInsertOrder`; a card's
  `group` is derived from it). A command not named in `INSERT_ORDER` goes at the end of its group, never dropped, and
  `shortcodeCards.test.ts` fails until the order names it. It closes like a menu: on Escape (focus back on the button), a mousedown outside,
  focus leaving it, the window losing focus (a click into the preview frame sends no mousedown here), a pick, or the toolbar being disabled (Full preview); arrow keys move between items and open it
  from the button. It only reports the pick: the host inserts the snippet or opens the block form. `CodeMirrorField` wraps `src/editor.js`, which also builds the highlighter; there is no
  separate editor bundle any more. **Test seams** the browser suite names (`it/support/Editor.java`):
  `window.pressroomGetEntryText`, `window.pressroomSetEntryText` (`CodeMirrorField`) and
  `window.pressroomUploadImages` (`EditorSurface`). They are production code; do not remove or rename them.
- **`editor/useDropdown`**: open/close, focus and arrow keys for every toolbar menu (`InsertMenu`, `ToolbarMenu`). `lib/entryTitle`
  is what a list calls an entry with no title.
- **`editor/rich/commandRegistry`**: the one list of editor commands (`editorCommands()`, `commandsIn(group)`; groups
  `format`, `blocks`, `content`). The toolbar's tools, `InsertMenu` and the Rich slash menu are all drawn from it, so a
  new block is one `SHORTCODE_CARDS` entry and shows up in all three. `ToolbarMenu` (More and Preview) is the toolbar's
  small menu; the Preview menu panel stays in the document while closed. Details: entries.md, "Rich write mode".
- **Tables on a narrow screen**: `CommentTable` becomes blocks where its box is under 680px (a container query on
  `.comment-table-box`, because the rail takes a quarter of the window), and the entry list (`.entries-table`) becomes a
  grid under 760px, the status under the title. Both state their table roles in the markup, since `display` drops them;
  a cell added to either needs its `role`. Above that the entry list drops Updated under 1400px, Published under
  1200px and Category and views under 992px (Bootstrap's `d-none d-*-table-cell`); the line under
  the title then says the publish date (for a draft, when it was updated) and the category.
- **`api/upload`**: one multipart XHR per file (fetch has no upload progress), two at a time, each with its own
  progress bar and its own refusal.

### Writing a screen

- **The server says what the screen shows**: the weblog address is `WeblogView.absoluteUrl` (never site url +
  handle), page addresses come from the page view, the front-door note from `frontDoor`. A gap the API cannot
  fill is an ordinary API change (test, OpenAPI snapshot, matrix row, MCP decision or `Exclusion`,
  `docs/api/README.md`), never a `.rol` call.
- **Test first, in Vitest** (MSW + the real bundle; `test/admin/support.tsx`, and for the people screens the one
  harness `test/admin/people/harness.tsx`): each action's success path, its refused path (problem in place), and
  one test per role difference. Vitest runs jsdom at the app's own origin (`vitest.config.ts`).
- **A session read of `/api` needs no CSRF header, a write does** (the client sets it). An unauthenticated call is
  a 401 the session-expired bar handles; the signed-in session's warning bar (`#sessionExpiringBar`) appears two
  minutes before the container's timeout and never for a session of three minutes or less.
  When the 401 is `session.limited`, the staff unlock is over: the bar's link opens the page again, which unlocks it
  (`context.tsx`; `sso.md`, "What a session may do").
- **A token's secret lives in component state only** (`people/tokens.tsx`, `TokenReveal`); writes go through
  `useAction`, not a TanStack mutation (whose result stays in the cache for minutes). Tests assert the secret is in
  no storage and no cache after Done.
- **Never restyle by renaming a selector.** Every route's content must keep emitting the CSS marker `Routes` pins
  for it (`it-selenium/.../support/Routes.java`); `RouteSweepIT` asserts it on every route. Update both in one
  commit.
- **Design system**: `docs/design/design-system.md` ("Quiet Instrument"). Tokens live in
  `pressroom-ui/styles/pressroom-tokens.css` (light under `:root`, dark under `prefers-color-scheme`, self-hosted
  IBM Plex), loaded after Bootstrap and before `pressroom.css`; `DesignTokenTest` enforces the ordering, that every
  hex literal traces to the spec's values, and that light and dark define the same tokens.
  Buttons theme through Bootstrap's `--bs-btn-*` custom properties, never our own `:hover`/`:active` rules.
  `.form-stacked` on a form puts labels above the fields. Sidebar blocks are `.sidebar-group` with a
  `.sidebar-label`, not a Bootstrap card.

### Cutover checklist (migrating a screen)

1. **Read the old screen, its controller and view model first.** The React screen keeps the ids, classes and
   message keys of the markup it replaces (ITs, CSS and `Routes` select on them). Logic the view model did
   server-side is ported to a pure TS module with unit tests (`screens/traffic/model.ts`).
2. **Test first in Vitest**, then the route (`router.tsx`, scope) and the rail entry's `path` in `railTable.ts`.
3. **`LegacyAdminRedirects`**: add a row for each old GET route (legacy path, React route under
   `/pressroom-ui/app`, `{placeholder}` to request-parameter map, carried query parameters; `old>new` renames one;
   `otherwise` gives the route when a path parameter is missing) and a test per row in `LegacyAdminRedirectsTest`.
   `LegacyAdminRedirectFilter` (order 74, after Spring Security) answers 302, so a signed-out bookmark signs in and
   arrives at the new screen. **These rows stay for good: old bookmarks, emails and the legacy `.rol` links keep
   working.** A route is redirected or handled by a controller, never both
   (`noRedirectedRouteIsStillHandledByAController`).
4. **Delete after grepping every reference** (JSPs, Java, `.vm` under `themes` and `WEB-INF/velocity`, tests, CSS
   comments): the JSP, controller, view model, `PressroomViewResolver` definitions, `view-definitions.golden`
   blocks, JSP-scanning tests, and the message keys `MessageKeyTest` reports.
5. **Browser ITs at both context paths**: add the screen to `Routes.APP` (a marker only the screen emits), remove
   the old `.rol` entries (`RouteCoverageTest` demands it), port the ITs that drove the old screen, extend
   `LegacyAdminRedirectIT`, run `RouteSweepIT` and the touched classes at `/` and with
   `-Dit.context.path=pressroom` (`docs/dev/browser-its.md`).

### LegacyAdminRedirects

`ui/core/filters/LegacyAdminRedirects` (the table), `LegacyAdminRedirectFilter` (the 302), `MenuHelper.appPath`
(reads the same table). Covers every former admin `.rol` GET. The redirect carries the query parameters
the table names and drops the rest (the old `page` number is dropped: first page).

### What stays JSP, and why

Login, forgot/reset password, the installer and database pages (`InstallStart`, `CreateDatabase`,
`UpgradeDatabase`, `Bootstrap`, `DatabaseError`: they run before the business tier exists, so there is no API to
call), `GenericError`, `SiteDirectory` (public), the reader `Account` page (a signed-in reader holds no admin
authority, so the admin API refuses them), `AdminLocked` (why the staff sign-in did not open the admin area, for a
session just as limited), the shell, and the tiles they render with: `.tiles-loginpage`,
`.tiles-installpage`, `.tiles-errorpage`, `.tiles-simplepage` and the fragments `head`, `bannerStatus`,
`bannerInstallation`, `messages`, `footer`, `empty`, `passwordFields`. `PressroomViewResolver` registers exactly
those. `theme/scripts/pressroom.js` keeps the cookie helpers the sign-in page uses, the `data-confirm` handler the
Account page uses, and the sign-out draft clear. The rules that apply to them are in `CLAUDE.md` (escaping,
`data-confirm`, undeclared taglib prefixes) and in `JspConsistencyTest`, `AdminJspHygieneTest` and
`MessageArgumentEscapingTest`, which scan the JSPs that remain.

**Password fields** (sign-in, reset, installer; the React `PasswordFields` does the same for the admin): a field
opts in by markup, `data-reveal` on the input (it needs an `id`; on `<form:password>` write
`data-reveal="true"`, as Spring drops an empty dynamic attribute), a confirm field adds
`data-match="<id of the new-password field>"`, and the page includes `tiles/passwordFields.jsp`, the one place
`theme/scripts/pressroom-password.js` and its four `passwordField.*` labels are written. Wrap the input in
`<div class="input-group">`; the script never moves it (moving it drops focus). A revealed field goes back to
`type="password"` on submit. The button is a Bootstrap Icons eye (`bi-eye`, `bi-eye-slash` while the password
shows), about as wide as the field is tall: its name, in `aria-label` and `title`, says what a press does, and
because the name changes it carries no `aria-pressed`. Tests: `AdminJspHygieneTest`,
`frontend/test/password-fields.test.mjs`, `components.test.tsx`, `PasswordFieldsIT` (which also measures the
button and checks the icon font loaded).

### Rules that outlived the JSPs

- **Ownership-check every id.** The permission interceptor only vouches for the *action* weblog, so a global by-id
  lookup lets any editor rewrite any weblog's data. Every by-id lookup goes through `WeblogOwnership` (`entry`,
  `page`, `trashedPage`, `template`, `comment`, `formSubmission`, `mediaFile` (a file's weblog is its directory's),
  `publicImage`) or the API's base-class lookups; a blank id is absent, a lookup
  that throws reads as absent, and the raw id is never logged. A foreign `moveTo` or `targetCategoryId` re-files
  entries into someone else's blog, so it needs the check too.
- **An admin cannot lock themselves out**: on their own account the person editor refuses unticking Administrator
  (`userAdmin.cantChangeOwnRole`) and Enabled (`userAdmin.error.cantDisableSelf`), checked in `AdminApi.patchUser`
  (`AccountRules.selfLockoutProblems`) before anything on the form is applied.
- **Admin > Users answers "who can do what"** (`screens/people/UserList.tsx` over `GET /v1/admin/accounts`, one read
  with a fixed number of queries, filtered in the browser). Accounts are grouped by what they can do: site
  administrators, authors, agents, readers (the first 50, the rest behind a button). The wording is decided in
  `accounts.ts`, which has no text of its own: how an account signs in, what it can manage (an agent reaches what its
  live tokens reach, not what the agent may do) and what needs a look (`notesOn`). An account's page opens with the
  same facts (`AccountSummary`). No endpoint may let a non-admin list every account.
- **There is no "super administrator" role, on purpose.** A site administrator already has every right on every
  weblog (`GlobalPermission.ADMIN`); no further account type would add any. A membership on top of that decides two
  things only: the weblog is in the person's main menu, and they get its comment mail
  (`MailCommentNotifier.adminAddresses`). Gathering the weblogs under one person is therefore a matter of
  memberships: the **Weblogs tab** (`/admin/users?view=weblogs`, `account=<name>` preselects the person,
  `WeblogAccess.tsx`) lists who runs each weblog and hands any number of them over in one call
  (`userWeblogsTakeOver`), the other administrators staying, becoming authors or leaving. The question before it names
  every account that gains or loses a role. Only an enabled person who may hold a role is offered: an agent or a
  disabled account could not run a weblog. `weblog.creator` is not changed; no screen shows it.
- **Global Config validates `site.privacy.page`** as a page reference (`PageReference`): `slug` is a published site
  page, `handle/slug` a published page on that blog. Checked by `SiteSettingsRules` (shared with
  `PATCH /api/v1/admin/config`) only when the value changed; an unknown or draft page, or a lookup that throws,
  refuses the save (fail closed). A page unpublished later never blocks an unrelated save. A change to the slug,
  the front door, the privacy page or `site.absoluteurl` touches every weblog and the site space and clears the
  site-wide cache (`themes-and-templates.md`).
- **The front-page select** (`site.frontpage.weblog.handle`) offers the site directory (empty), an optgroup of
  published site pages (`page:<slug>`, stored as `site.frontpage.page`, blanking the handle) and the blogs (never
  the site space). With no published site page it shows a hint linking the site space's React Pages route. Setting
  both is refused (`configForm.error.frontpage.bothSet`).
- **Site settings rules live in `ui.controllers`**: `SiteSettingsRules` judges values (type and range via
  `PropertyType.check`, the front door, the privacy page) and returns `RuleViolation`s; `SiteSettingsEffects.afterSave`
  touches every weblog when a `RENDERED_PAGE_INPUTS` value changed. Error order is pinned by
  `AdminConfigCharacterisationTest`.
- **The Site section (global admins only).** `GET /v1/me/weblogs` returns `siteSpace`, creating the hidden
  `site-space` weblog on first read (absent for everyone else); the main menu shows a Site row with Pages, Media and
  Theme, the only three screens that accept the site space. `UISecurityEnforced.allowsSiteSpace()` is false by
  default and true on `PagesApi` and the media API; `PressroomHandlerInterceptor.siteSpaceOffered` clears the action
  weblog for anything else, so a refusal looks exactly like an unknown handle (API 404). It offers the site space
  only to a **global admin's interactive session** (form login, remember-me or reader SSO: `Caller.Kind.SESSION`),
  reads and writes alike, never to a token, a password caller, an anonymous or an unrecognised caller.
  `SharedThemeRules.offered` gives it `journal`, `portfolio`, `travel` and `frontpage`, never a custom theme. The
  React Theme screen reaches it through `GET`/`PUT /v1/admin/site-theme` (session only), Global Config reads its
  pages through `GET /v1/admin/site-pages` (admin-scoped, token-readable, read-only), its traffic through
  `GET /v1/admin/traffic/{handle}`. Covered by `SiteSpaceAccessTest`, `AdminSiteThemeApiTest`, `SitePagesIT`.
- **A message argument reaches the reader UNESCAPED on the JSPs that remain**: `tiles/messages.jsp` renders the
  message bare, so the controller is the escaping boundary (`escapeHtml4` on every user-typed
  argument; `MessageArgumentEscapingTest` is the ratchet). The React screens render messages through `Markup`,
  which escapes.
- **Businesses** (`/admin/businesses`): list, create/edit (`/new`, `/:id`) and delete behind a confirmation
  (refused with `business.inUse` while any weblog uses it); `Routes` pins `#businesses-list-marker` and the create
  form's `#bean_name`. Blog owners choose a business in Settings, section `#settings-business`. Saving a business
  touches `lastModified` of every weblog using it (content-features.md).
- **Menu** (`/weblogs/:handle/menu`, rail entry `weblogMenu` under the Appearance group, admin only, not offered on
  the site space): the blog's navigation items over `GET`/`PUT /v1/weblogs/{handle}/menu` (api.md, "A weblog's
  menu"). Add, edit, up/down and drag reorder (`lib/reorder.ts`), remove behind `ConfirmDialog`; Save sends the
  whole list. Only the grip (`.menu-handle`) is draggable, never the row: a draggable `<li>` turns a press in its
  text fields into a drag and loses the caret and selection; the row is the drop target and carries `is-dragging`
  while it moves. The screen checks what the API checks (50 items, label 80, `http`/`https`/`mailto` only, required
  targets) and shows each refusal, the server's `items[i].field` ones included, on its own row. A row whose page is
  in the trash (accepted at save, skipped at render) keeps its stored page as a marked option
  (`weblogMenu.pageTrashed`), never "Choose…"; the Settings privacy select does the same for a trashed privacy page
  (`weblogSettings.privacyPage.trashed`; a draft shows its title, marked), never the raw id. The rail row has a
  `LegacyAdminRedirects` entry only so `MenuHelper.appPath` can find the route. `Routes` pins `#menu-screen`.
- **Page hierarchy** (sites phase 6; spec `docs/superpowers/specs/2026-11-28-sites-phase6-page-hierarchy-design.md`).
  `screens/pages/pageTree.ts` is the pure model: `buildTree` (pre-order rows, `depth` 0/1, a `mark` for a child of a
  trashed or draft parent; a child of a trashed parent is listed at the top level), `moveSibling` (siblings only; a top-level
  page takes its children), `preorderRenumber` (the changed pages only: `navOrder` stays one 0-based sequence per blog),
  `validParents` (top-level, not itself, none when the page has children), `childCount`. `PagesList` moves rows by
  buttons (disabled at the ends of a group) or drag; a drop onto another group is refused (`page-drop-refused`, no
  `preventDefault`). Selectors are added (`data-page-depth`, `.page-child`), `#pages-list-marker` is unchanged.
  `PageEditor` has a "Parent page" select (`#page_bean_parent`) in the Navigation box, the address line
  (`#page_parent_address`, parent `path` + slug) and the server's `parent.invalid`/`parent.tooDeep` on the field;
  `writeOf` sends `parent` (or `clear: ["parent"]`) only when it changed. `Menu` shows "Show its subpages as a dropdown"
  on a PAGE row whose page has children (default on for an added row; `children` is sent only for such a page).
  Above `MENU_CHILDREN_HINT_ABOVE` (10) children both screens say the dropdown is long (`pages.subpages.many`).
- **Copyright**: Settings carries a per-blog `copyright` (V038, plain text, 255 max, blank stored as null so the
  footer falls back to "(c) year blog name"); `WeblogSettingsRules` bounds it; `/api/v1` mirrors `tagline`.
- **Footer (colophon)**: `tiles/footer.jsp` (and the React frame) render one `Colophon.of(...)` record (holder =
  `site.name` on admin screens): `div.colophon` > `p.colophon-copyright`, `p.colophon-meta` (privacy link,
  `Pressroom <version> (<revision>)`, `released <date>`, each a span, each omitted when null).
- **Maintenance** is a Global Admin screen: its three per-weblog actions (flush cache, rebuild index, regenerate
  renditions) pick a weblog; Rebuild index is absent while `search.enabled` is off (`/v1/meta`
  `features.searchEnabled`).
- **`URLUtilities.getQueryString` URL-encodes both key and value**; every caller passes RAW values (pre-encoding
  double-encodes).

### Per-wave notes

Current facts about screens, by area.

- **Entries, editor, trash, comments, categories**: `/weblogs/:handle/entries` filters `status category tags text
  startDate endDate sortBy offset`; `entries/new?mediaId=` seeds an entry from media files; comments take
  `?status=PENDING|PUBLISHED|HIDDEN`, `?entry=<id>`, `offset`, and `GET .../comments` returns `total` and takes
  `topLevel=true`. Emptying the publish time sends `clear: ["pubTime"]`. The category dialogs are one
  `CategoryDialog` (POST or PATCH) and `RemoveDialog` (a category in use needs a `moveTo`). `editor.preview.*` labels
  are composed; the keys are listed in `EditorSurface.tsx`'s header.
- **Overviews**: `WeblogOverview` (`/weblogs/:handle`, guarded at `edit_draft`) shows the address, what waits (the counts Home
  shows, from `/v1/me/weblogs`) and the screens `visibleGroups('weblog', ...)` gives the member, so it cannot disagree with the
  rail; on the site space only its three screens. `AdminOverview` (`/admin`) shows discovery, revision and analytics status through
  `components/siteStatus.tsx` (the same `*Facts` pieces Maintenance renders around its buttons), the `/v1/meta` features with a
  sentence each when off (`overview.feature.*.off`: set in the server's configuration), and a link to every admin rail entry.
  `Placeholders.tsx` is gone. The frame tests stub the two pages (`test/admin/frame/pageStubs.tsx`) so their links stay out of
  rail queries.
- **Tag suggestions and import**: the entry editor's tags field is `editor/TagsField` (combobox over a listbox, `GET .../tags`
  asked only once the writer types, prefix of the tag after the last space or comma, Arrow/Enter/Tab/Escape; id
  `entry_bean_tagsAsString` unchanged; `invalidateEntries` also drops `['tags', handle]`). The media upload screen's
  `ImportForm` (`#mediaImportForm`) posts `media/imports` (url, optional name, the upload's folder choice), shows a refusal
  on its field, and adds the file to the same results list as an upload, each with an Edit link.
- **Pages and media**: the strand "Add posts" control is a search over the entries `text` search (20 results); the
  page trash shows the retention from `meta.pageTrashRetentionDays`; uploads share description, copyright and tags
  by PATCH afterwards; search sends `q`, `type`, `largerThan` (bytes), `tags`; Delete folder is offered for an
  empty, non-default folder; Replace file (`PUT .../media/{id}/content`) is sent first on Save; Crop loads the
  Cropper.js v2 webjar on demand (`crop.ts`). The page editor's rail links every saved page, draft or published, to
  its full preview (`#pageFullPreview`, `?previewPage=<id>` on the authoring preview route, the saved text: entries.md,
  "Full preview of a saved page") and a published one to its address (`#pageViewLink`, `pageEdit.viewPage`). The
  Navigation box has no nav-order field, and with a menu `#pageNavMenuLine` (`pageEdit.nav.menuDecides`, then a link
  to the Menu screen, `pageEdit.nav.menuLink`) replaces "Show in navigation"; the Pages list orders by row and drops its flag column then
  (entries.md, "Nav order").
- **Settings, create, theme, templates, stylesheet, members, inbox, remove**: `subscribeForm` is
  `on`/`offNoList`/`offNotConfigured`, `customDomainOutsideCertZone` is the "no wildcard certificate" warning,
  `GET /v1/meta` carries `maxEntriesPerPage`; create-weblog prefills from `GET /v1/me/profile`. The theme preview is
  not an admin screen and stays (`/pressroom-ui/authoring/preview/{handle}?theme=`, `ServletRegistrationConfigTest`).
  Template action labels are `ComponentType`'s names copied into `Templates.tsx` (`TemplateActionNamesDriftTest`).
- **People and site screens**: `RequireAdmin` guards the admin routes; `UserView` carries `weblogCount` and
  `lastActive`; the create form offers the emailed link only while `features.mailConfigured`; Profile hides the
  password fields for a single-sign-on account (`ProfileView.sso`), and its section "Connected sign-in"
  (`people/ConnectedSignIn.tsx`) connects and disconnects a provider's, saying before a disconnect which other sign-in
  goes with it (`sso.md`, "Connecting a sign-in to a password account"); Global Config saves only the keys that changed;
  Setup counts users and weblogs over every page of the list routes; the ITs reach Global Config through
  `PressroomIT.openGlobalConfig` and `clickAndAwaitSavedMessage` (a React save is an API call, so the barrier is the
  success message, not a new page).
- **Site look** (`screens/SiteLook.tsx`, a section of the settings screen between General and Language): five
  selects and the logo row (`MediaChooser` with `imagesOnly`; Remove sends `clear: ["siteLogo"]`) and, beneath it, the favicon row (the same chooser, images only; Remove
  sends `clear: ["favicon"]`; its refusal shows on its own control), shown on
  every theme with a note and a Theme-screen link when the blog is not on `site` (the settings are kept). The
  labels are `siteLookLabels.ts`, a `Record` keyed on the generated schema's string unions for each field, so a
  value added to an enum on the server is a tsc error until it has a label (the label-union trick; the bundle
  side is `SiteLookMessageKeysTest`). An unknown value from the server shows as the default.
- The shell loads `pressroom-editor.css` (see "Structure").

## Block forms (page blocks in the editor)

Insert on a page block (`hasForm` on its card in `shortcodeCards.ts`) opens
`BlockFormDialog` instead of pasting a snippet; **Edit block** (toolbar,
`data-cmd="editBlock"`) opens the same form on the innermost block or child
around the caret. Save writes only that block's text.

- **Pieces** (`app/frontend/src/admin/editor/`): `shortcodeParser.ts` (the
  expander's grammar in TypeScript), `blockSchemas.ts` (hand mirror of
  `block-schemas.json`, drift-tested), `blockIcons.ts` (mirror of
  `block-icons.txt`), `blockModel.ts` (a tag to a form model and back:
  `modelFromTag`, `serializeBlock`, `validateBlock`), `blockLocate.ts` (the
  block around a caret), `BlockFormDialog.tsx` (built on `FormDialog`; media
  fields use `MediaChooser`; containers list their children with Edit, move,
  remove and Add).
- **The edit contract.** Nothing the form does not model is lost: unknown
  attributes, text between children and unknown child tags are kept byte for
  byte (`extras`, each child's `lead`, the `tail`); an empty value means the
  attribute is omitted; a body with a newline is written on its own lines,
  a one-line body inline; a section body is opaque and kept verbatim (and never
  validated: Insert writes the snippet's placeholder line, since a blank
  section renders as text). A `[/name]` or a `[name ...]` opener typed in a
  body is written as its `[[...]]` escape, so the server ends the block where
  the form did. Children are read only inside their container's body, as
  `BlockChildren` reads them; a caret right after a tag's last bracket is inside
  it. A value holding both quote
  kinds cannot be written, so the form refuses it (`blockForm.error.bothQuotes`)
  and writes nothing. A block that does not parse (a container or `hero` with no
  closer), a caret outside any block, or text changed under the open form leaves
  the text untouched with a notice (`blockForm.unparsable`, `.notBlock`,
  `.textChanged`). Validation keys are
  `block.error.required|choice|range|href|icon`: an `href` must be a shape
  `BlockLinks` keeps (page slug with at most one leading slash, http(s),
  `mailto:`, `#fragment`; `tel:` is refused, the sanitizer would strip it) and
  carries a hint (`blockForm.hint.href`); an icon must be one of
  `BLOCK_ICON_NAMES`. A container with no children is refused
  (`blockForm.error.noItems`), and one with text between its items shows
  `blockForm.between.notice` with a one-click remove, because either renders as
  literal text. A failed Save focuses the first `[aria-invalid]` control and
  says `blockForm.error.summary` in a live region; media buttons, a child's
  Edit and Add carry `aria-invalid`/`aria-describedby`.
- **Labels.** Field labels are `block.<block>.<field>` and
  `block.<block>.<child>.<field>`; composed keys are listed in the header
  comment of `BlockFormDialog.tsx` for `MessageKeyTest`. Choice options show
  `block.<block>.<field>.<value>` (a hand-written value outside the list shows
  as written).
- **Shared fixtures.** `app/src/test/resources/shortcodes/block-forms.json` holds
  twelve cases (field list in content-features.md, "Shared test fixtures"):
  `blockModel.test.ts` and `blockForms.test.tsx` check that the form writes
  that text and that Edit reopens it with every value;
  `BlockFormFixturesTest` checks the text renders its block. Add a case there
  for every new block or form rule. A form-written container with prose between
  children is kept by the editor but left as written text by the server.
  `BlockFormsIT` inserts a section and cards through the forms in a browser and
  reads them in the preview.
- **The `file` block** (Sites phase 4, "Document download" in the Insert
  menu): two fields, `id` (a media field with `imagesOnly: false`, so its
  chooser lists every file, not only images) and an optional `title`; no body.
  `blockForms.test.tsx` drives its Insert form, `FileBlockIT` does it in a
  browser and reads the card in the preview.
- **The `video` and `audio` blocks** (Sites phase 5): `chooserKindOf(block, field)` (`blockSchemas.ts`) says which
  chooser a media field opens (video `id` video files, `poster` images, `captions` `.vtt` files, audio `id` audio
  files). The video form takes a file (`id`) or a YouTube or Vimeo `url`; `validateBlock` refuses a video with neither
  (`block.video.error.source`). The `caption` field is the embed's caption (the `url` form reads only the `caption`
  attribute); the markdown body is the caption of a file. Hints under the url and captions fields and a line at the top
  of the form say so; the captions hint nudges and never blocks. Once a file is chosen the empty `caption` field is
  hidden, once an address is given the empty body is (`irrelevantCaption`); a caption already written stays in sight.
  A video or audio block with no caption is written as the bare tag (`[video id="m1"]`, `BARE_WHEN_EMPTY` in
  `blockModel.ts`), as the chooser's insert writes it; every other block keeps the closer of an empty body.
- **The captions chooser** asks `GET .../media?type=captions` (the stored `text/vtt` files, narrowed before paging), so
  documents cannot crowd caption files out.
- **The upload screen** shows the limit of the files chosen (`limits.uploadFileBytes` for images, documents and
  captions, `limits.uploadAvBytes` for video and audio, from `/v1/meta`; nothing is shown or enforced when the meta names
  none) and refuses a file over it before sending, naming the limit and the local-network route.
- **`mediaInsertText`** (`editor/mediaInsert.ts`) is the one place that turns a
  chosen media file into text: `[image id=".."]` for an image, `[video id=".."]` /
  `[audio id=".."]` for those files (by stored type, the name only when the type says nothing), null for a `.vtt`
  (not insertable alone), `[file id=".."]` for anything else. The toolbar's media chooser (entries and pages) and
  "new entry from media" (`?mediaId=`) both go through it; none of them writes
  a hand-built link or `<img>` any more (the old `markdownLink` is gone). An id
  holding a quote or bracket throws: ids are server-generated.
- **A new block** needs: schema JSON and TS mirror, card, labels in the bundle,
  a fixture, and a handler (content-features.md).
- **In Rich the card is the way in.** A block drawn as a card opens the same form: its Edit button and Enter on the
  focused card call `RichHost.editCard` (`EditorSurface.openCardForm`), and the form saves through `applyChanges` as
  its own undo step. A preview click only focuses the card (`usePreviewWiring.findSource`, then `focusCardAt`); it
  opens nothing. Insert from the toolbar, the Insert menu or the slash menu opens
  the form via the registry's `openForm`; a slash choice leaves the typed `/query` in the text until the form saves
  and a cancel leaves the document unchanged. A refused save (IME, read-only) keeps the form open and says so
  (`editor.card.saveRefused`; `BlockFormDialog.onSubmit` may return a message), for a new block's form as for an
  edit. A card with no form is Edit as text.
  `richCardForms.test.tsx` opens every fixture block through its card, the section ones through the band's Edit.

## Agent accounts and API tokens

Cards `docs/design/tables/tables-users.html`, `forms/forms-agent-page.html`, `forms/forms-token-reveal.html`.

- **The agent page** (`/pressroom-ui/app/admin/agents/:userName`): details, one confirmed Disable/Enable, the
  Weblogs section and the token section. No password field and no set-password link; the person page sends an agent
  there, and the API refuses a person-only change on one (`user.notAPerson`).
- **The Weblogs section** (`screens/people/UserWeblogs.tsx` over `UserWeblogsApi`) is on a person's page and an
  agent's page alike: every weblog with the account's level, one Save for all of them (`userWeblogsChangeAll`, all or
  nothing). It has the Members page's rules: a weblog keeps one Admin, nothing is granted while `groupblogging.enabled`
  is off (the section says so), a reader is never granted. A router holds one leave prompt, so the section reports
  unsaved levels to its page (`onDirty`) and the page's prompt covers both. The token form's weblog field is `pin`: a
  field named `weblog` is read by `PressroomHandlerInterceptor` as the action weblog.
- **Both membership screens share `Memberships`**: the Members page (React, over `MembersApi`) accepts only
  `Memberships.LEVELS` (Admin, Author, Limited; `-1` removes) from `perm-<id>` and `permissionString`, refusing the
  whole save otherwise (`userWeblogs.error.level`), and records `membership.granted|changed|removed` through
  `AdminLog` exactly as `UserWeblogsApi` does. A permission row whose account no longer resolves (deleted or
  disabled) is skipped, not an NPE that fails every other change. A missing `level` on grant/change answers
  `userWeblogs.error.level`.
- **The membership decisions live in `Memberships`**: `levelProblem(value, removalAllowed)` (`REMOVE` is `-1`),
  `mayHold(users, account)` (a reader holds no login action), `groupBloggingOff()`, `selfChangeProblem` (Members
  page) and `leavesNoAdmin` in two shapes: the Members table's posted levels (a row that posted nothing is not
  counted) and one change on a person's page (counts from the store only when the change takes Admin from an admin;
  a count that throws refuses). They answer in message keys and booleans, each screen keeping its own wording
  (`memberPermissions.error.groupBloggingDisabled` vs `userWeblogs.groupBloggingOff`). Neither controller counts
  admins itself.
- **The account rules live in `AccountRules`**: username (present, 255, `username.allowedChars`, taken in any case:
  `userNameTaken`, which the person and agent create endpoints in `AdminApi` and `AgentsApi` call), email (`EmailValidator`, trimmed, 255; `EmailUse`
  REQUIRED / REPLACEMENT / OPTIONAL), screen name (not blank, 255) and the password key (`PasswordRules`). The API
  endpoints turn each `RuleViolation` into a field problem with `RuleProblems.add`. The agent's name/notes
  checks stay in `AgentsApi`.
- **Column limits on the create screens**: the new-person and new-agent forms refuse a username, screen name or
  email over 255 characters on its own field (`personForm.error.userNameTooLong`, `screenNameTooLong`,
  `emailTooLong`), as the API does; the username's length is judged before its characters.
- **Category, folder and file names**: a category name that is blank or over 255 characters is refused on
  `category_bean_name` (`categoryForm.error.invalidName`, `categoryForm.error.nameTooLong`); a description over 255
  on `category_bean_description` (`categoryForm.error.descriptionTooLong`, `CategoryRules.descriptionProblem`). A
  folder name is trimmed and loses one leading slash, then `default` (`mediaFile.error.view.dirNameReserved`), over
  255 (`dirNameTooLong`) and whitespace-only (`mediaFile.error.view.dirNameEmpty`) are refused on
  `newDirectoryName`; an inner slash and a taken name keep their unmarked messages. A file rename that is blank or
  over 255 is refused on `mfedit_bean_name` (`MediaFile.error.nameBlank`, `nameTooLong`); a taken name keeps
  `MediaFile.error.duplicateName`, unmarked. Rules run in order blank, length, characters, taken (a name over 255
  holding `&` answers `nameTooLong`). The refused characters are `CategoryRules.REFUSED`: `& < > "` (markup) and
  `+ % ; \` (the `/category/<name>` page is decoded twice and Spring's firewall refuses an encoded `%`, `;` or `\`,
  so such a category could be saved but never reached). An apostrophe and accented letters are allowed; an
  `escapeHtml4` comparison refused accents until 0.22.3.
  A category edit that sends back the stored name is not judged again (`CategoryRules.keepsItsName`, the same
  predicate as the API's PATCH), so an old name holding `&` stays editable; a changed name, a case-only change
  included, meets every rule. An edit of an id this weblog does not own answers `categoryForm.error.notFound`
  before the name is judged. New keys go into the bundles that carry their neighbours.
- **A category name in a flash is escaped** (`escapeHtml4`): `tiles/messages.jsp` renders messages bare, and
  `WeblogCategory.setName` strips whole tags but keeps a `<` never closed, so a stored `<img src=x onerror=alert(1) `
  became an image with a handler in the "deleted" banner. A valid name is a fixed point of `escapeHtml4`;
  `MessageArgumentEscapingTest` does not allowlist `category.getName()`. The set-password-link banner escapes the
  stored address the same way.
- **Page slugs**: the page editor refuses a slug a live page of the same weblog holds on `page_bean_slug`
  (`pageEdit.error.slugTaken`) and one over 255 (`pageEdit.error.slugTooLong`); a slug held by a trashed page keeps
  `slugInTrash`. The slug is judged before the save, so a bad slug beside another field error shows both.
- **The token form, reveal and revoke are `screens/people/tokens.tsx`**, shared by the agent page, Profile -> API
  tokens and (the list only) Admin -> API tokens. The secret is a prop of the reveal component and lives in
  component state alone: no URL, no flash, no storage, no query cache (the mint runs through `useAction`, not a
  TanStack mutation); Done, navigating away or a reload forgets it. The API's JSON mint response body is the secret
  itself and Spring would write it at DEBUG: keep `org.springframework` at INFO in production.
- **`revokeToken` answers a `RevokeOutcome`, never a boolean**: `REVOKED` (now, or already was), `NOT_FOUND` (an
  unknown id, or a token outside the required owner) and `FAILED` (the store threw). Revoke is the safety action,
  so a store failure is never reported as "no such token": the admin is told to check the logs while the token may
  still be live. A new caller keeps the three cases apart.
- **The last sign-in** is stamped by `LastLoginRecorder`, an `InteractiveAuthenticationSuccessEvent` listener: form
  login, remember-me and SSO publish that event and HTTP Basic does not, so an API call is not a sign-in. An
  agent's "last active" is its newest token use instead.
- **New message keys go into all eight bundles** (English until translated); `AgentAccountMessagesTest` checks the
  `userList.`, `personForm.`, `userWeblogs.`, `apiTokens.` and `agent.` prefixes.

## Needs-attention counts

`GET /v1/me/weblogs` rows carry `pendingComments`, `newInquiries`, `drafts`, `scheduled` and `lastPublished`. The home
(`Home.tsx`, ordered by `homeOrder.ts`) and the rail badges (`Frame` hands `Rail` the row for the current handle; no
extra request, same `['me','weblogs']` cache entry) read them. Whatever changes a count invalidates that key:
comment moderation (`Comments.tsx` `refresh`) and `useMarkSubmissionsRead`. The inbox marks the page's unread rows
read on load (shared `read_at`) and invalidates only `['me','weblogs']`, never the open list, so the "New" pills stay
until the next visit. A test that renders `Frame` must stub `/v1/me/weblogs` (the people harness does).

### The comment queue

`/comments` (`CommentQueue.tsx`, scope `none`, `HomeSidebar`) lists PENDING comments across every blog the caller may
moderate (`GET /v1/me/comments`, session-only; `useCommentQueue`, key `['commentQueue', status, offset]`). Each row
names its blog and acts through the per-blog `PATCH`/`DELETE` with `weblog.handle`; afterwards it invalidates
`['commentQueue']`, `['comments', handle]` and `['me','weblogs']`. `Routes` pins `#comment-queue-marker`. The home
sidebar's Comments link and the home summary line's "Review all" lead here; the sidebar link shows only when some
row has `canModerate`. Approve, Hide and Delete are per row (no bulk, no reply: those stay on the blog's own screen).
