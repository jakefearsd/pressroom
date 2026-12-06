# Quality gates

Developer notes moved out of `CLAUDE.md`; read when changing this area.
Section names are stable: code and `CLAUDE.md` quote them.

## Coverage gates

- JaCoCo `check` runs at `verify` with floors in the parent `pom.xml`
  (`jacoco.line.minimum` / `jacoco.branch.minimum`, plus a PACKAGE rule for
  `ui.rendering.*` and one for the security boundary). Floors only move up;
  "raise" means where there is slack, not all three.
- Current floors: **LINE 0.9720 / BRANCH 0.9260**. Security-boundary rule
  (`ui.core.security.sso`, `business.comments`, `ui.restapi.auth`,
  `ui.restapi.v1`, `ui.restapi.mcp`) LINE 0.96 (sso binds) / BRANCH 0.90 (mcp
  binds). Rendering rule LINE 0.90 (servlets binds) / BRANCH 0.82 (velocity
  binds). The React admin's Vitest floors (`app/frontend/vitest.config.ts`):
  lines 98.2 / branches 91.3 / functions 95.8 / statements 98.0.
- Set a floor a few tenths under measured, never at it: the margin separates
  a ratchet from a tripwire an unrelated change sets off.
- **Ratchet from a clean build's (or CI's) figure, never from an incremental
  `-pl app verify`**: the latter measured BRANCH 0.9321 where CI's clean build
  measured 0.9286, and failed a release on a 0.9290 floor.
- **Measure without `cwebp` on `PATH`** (three WebP tests skip without it, so
  it measures differently): a floor raised from a CI number can pass CI and
  fail a laptop with no `cwebp`.
- A PACKAGE rule's binding package is whatever its `<includes>` names, not the
  lowest number in the report (`ui.rendering.filters` measures lower but is
  not included, and at 18 lines one line is 5.6 points). In small packages one
  branch is a point or more. New work's coverage is the diff gate's job.
- Changed lines need ~90% coverage: `bin/check-diff-coverage.sh [base-ref]`
  (default `HEAD~1`; needs `pip install diff_cover` and a fresh
  `mvn -pl app jacoco:report`). CI enforces it on every push/PR. Measure
  against the range you will push, not per commit: CI takes its base from
  `github.event.before`, so a batch is judged as one diff.
- **A large mechanical sweep fails this gate for a reason that is not real,
  and that is expected.** Changing `log.debug("x " + y)` to
  `log.debug("x {}", y)` re-marks a long-uncovered error-path line as new
  (the JCL->SLF4J sweep measured 83% over 1,199 lines). Accept the one red
  run and say so; do not fix it: tests for error-path log statements are
  assertion-free coverage theatre the static-analysis spec bans ("Policy:
  defensive branches and the diff-coverage gate"), and exempting a category
  of line buys a permanent hole for a one-off.
- **Three i18n ratchets guard the message bundle**, each answering a question
  the others cannot. `MessageKeyTest`: a JSP arm (every `<spring:message
  code>` resolves), a Java arm (every key in a `getText`/`addError`/
  `addMessage` literal exists), and an orphan arm matching on a word boundary
  (`error` is not "used" because `error.upload` exists).
  `MessagePlaceholderContractTest` pins arity: a value's highest `{n}` must
  match what every call site passes (else a literal `{1}` renders).
  `MessageFormatRegressionTest` runs both apostrophe directions over every
  translation: a value with a placeholder may not carry a bare `'`, one
  without may not carry `''`. All three assert against `Set.of()`; a ratchet
  with a populated offender set is green and means nothing, so empty the set
  rather than adding to it.
- Browser ITs run in CI (`mvn verify -Pit`); see `it-selenium/`.

## Compiler warnings

javac runs `-Xlint:all` with `failOnWarning` (parent pom,
`maven-compiler-plugin`), so a new warning fails `compile` and `test-compile`
in both modules: a deprecation, a removal, an unused try resource, a dangling
doc comment. Four lints are off, a closed set `QualityGatePomTest` pins, each
with its reason beside it in the pom:

- `options`, `processing`: advisory noise.
- `path`: classpath housekeeping. `it-selenium` has no main sources, so its
  `target/classes` never exists, and a clean `-Pit` build failed on "bad path
  element" before one browser test ran.
- `this-escape`: the javac twin of the excluded SpotBugs
  `MC_OVERRIDABLE_METHOD_CALL_IN_CONSTRUCTOR`. Template methods called from
  constructors are how the servlet and manager hierarchies are written, and
  JPA entities may not be final.

How to fix a warning:
- Move to the replacement API (`Locale.of`, commons-lang3 `Strings.CS`,
  `URI.toURL()` for the deprecated `new URL(String)`; that last is stricter: a
  raw space is refused as malformed).
- Suppress at the narrowest element, with a reason, only when no replacement
  exists or a framework contract requires the deprecated member.
- In tests, an unused try-with-resources variable is written `_`.

## Static-analysis gates

PMD, CPD and SpotBugs run at `verify` in the `app` module and fail the build
on **any** violation. Config: `config/pmd/ruleset.xml`,
`config/spotbugs/exclude.xml`; wiring in the parent `pluginManagement`,
executions in `app/pom.xml`. `bin/quality-report.sh` prints current counts and
sites; `bin/quality-report.sh <RuleName>` lists one rule's sites. It derives
the CPD token threshold from the pom, and `QualityGatePomTest` pins that.

**The PMD count is measured against the pinned PMD version (7.29.0), and the
pin is load-bearing.** The maven-pmd-plugin's bundled 7.17 measured 307 on the
same source and ruleset against 362 under 7.26.0 (`CloseResource` alone 13 ->
42 as the detector improved; five rules did not exist in 7.17). An unpinned
plugin drifts the count silently on a routine bump; the `pmd-core`/`pmd-java`
`7.29.0` override in the parent `pluginManagement` fixes it.

Zero tolerance is affordable only because the rule set is narrow: **a rule is
excluded only when violating it is systematically not a defect in this
architecture**, never because there are a lot of them. `UnnecessaryConstructor`
is the clearest case: JPA entities must declare a no-arg constructor. PMD's
`codestyle` category as a whole (format opinion) is not used; some of its rules
are, by name.

**Named rules** (beyond quickstart and `security`), each at zero, picked for the
defect class they catch; `QualityGatePomTest.pmdRulesetScopeIsPinned` pins the
list. Errorprone `SimpleDateFormatNeedsLocale`, `UseProperClassLoader`,
`MoreThanOneLogger`, `LongLiteralEndingWithLowercaseL`; bestpractices
`UnusedAssignment`, `UseTryWithResources`, `SystemPrintln`,
`ExhaustiveSwitchHasDefault`, `UnnecessaryVarargsArrayCreation`,
`UnnecessaryWarningSuppression`, `AvoidPrintStackTrace`,
`AvoidReassigningLoopVariables`, `OnDemandImport`, `EnumComparison`;
performance `AddEmptyString`, `UseStringBufferForStringAppends`,
`InefficientStringBuffering`, `AppendCharacterWithChar`,
`ConsecutiveLiteralAppends`, `ConsecutiveAppendsShouldReuse`,
`InsufficientStringBufferDeclaration`, `AvoidFileStream`,
`RedundantFieldInitializer`; codestyle `ModifierOrder`, `UnnecessaryCast`,
`UnnecessaryBoxing`, `UseDiamondOperator`, `CStyleArrayDeclaration`,
`UseUnderscoresInNumericLiterals`, `PrematureDeclaration`, `LinguisticNaming`;
design `CollapsibleIfStatements`, `MutableStaticState`,
`AvoidThrowingNullPointerException`, `ImmutableField`,
`AvoidReassigningParameters`, `AvoidThrowingRawExceptionTypes`,
`SignatureDeclareThrowsException`, `AvoidUncheckedExceptionsInSignatures`,
`ExceptionAsFlowControl`, `ArrayIsStoredDirectly`, `MethodReturnsInternalArray`,
`ImplicitFunctionalInterface`, `AvoidRethrowingException`; performance
`InefficientEmptyStringCheck` (both added 2026-12 at zero: a catch that only
rethrows hides what the method lets through, and `trim().isEmpty()` allocates
for a yes/no answer); plus `CognitiveComplexity` and
`AvoidDeeplyNestedIfStmts` (see "Complexity"). What they enforce:

- `UnusedAssignment` is the one that can find bugs (a value meant to be used
  and never read).
- `SimpleDateFormatNeedsLocale`: a wire format (permalink stamps, ISO-8601,
  feeds) takes `Locale.ROOT`, or `Locale.US` where English names are needed
  (a Thai default locale wrote Buddhist-calendar years into permalinks). A
  display format takes the weblog's or viewer's locale. `Locale.ROOT`
  abbreviates full month and day names (`MMMM` renders "Dec"), so use it only
  for numeric or abbreviated patterns.
- `ExhaustiveSwitchHasDefault`: an enum switch covering every constant is a
  switch expression with no `default`, so a new constant is a compile error (a
  switch statement is not checked; hence `EntryEditController.addStatusMessage`
  is an expression whose arms are lambdas, which also keeps each `addMessage`
  call scannable by `MessageArgumentEscapingTest`).
- `UnnecessaryWarningSuppression`: a `@SuppressWarnings("PMD.X")` that no
  longer suppresses anything fails the build.
- `AvoidFileStream`: open files with `Files.newInputStream(path)` /
  `Files.newOutputStream(path)`; they throw `NoSuchFileException`, not
  `FileNotFoundException`. find-sec-bugs does not flag
  `Files.newInputStream(Path.of(s))` as `PATH_TRAVERSAL_IN`, so a leftover
  suppression becomes `US_USELESS_SUPPRESSION`.
- `ImmutableField` is held on non-JPA classes only; a hit on a `pojos/` entity
  would mean the mapping is wrong, not that the field is final.
- `UseUnderscoresInNumericLiterals` runs with `acceptableDecimalLength` 7:
  integers are grouped (`86_400_000`), a published decimal constant (sRGB
  `0.0031308`) is left alone.
- `ConsecutiveAppendsShouldReuse` flags the FIRST of two consecutive appends,
  and `ConsecutiveLiteralAppends` also counts the constructor argument and a
  comment between appends. Write a long literal chain as one
  `append("a" + "b")` with the comments between the `+` lines.
- `EnumComparison` makes `entry.getStatus() == PubStatus.X` legal where
  `getStatus().equals(...)` threw on a null status.
- `AvoidReassigningParameters`: a parameter keeps the caller's value; a
  normalised copy gets its own name (reassignment hid real defects in
  `RegexUtil.obfuscateEmail` and `GenericThrottle`'s zero cache size).
- Exceptions: an unusable configuration throws `IllegalStateException`, an
  unreadable file `UncheckedIOException`; a signature names what it throws. The
  two Spring Security filter-chain beans keep `throws Exception`, suppressed at
  the method, because `HttpSecurity` declares it. Do not throw an exception
  inside a try only to reach the catch (the rendering servlets reach their 404
  with an `if` after the try). Resource loaders build a `Charset` instead of
  catching `UnsupportedEncodingException`. Four `@SuppressFBWarnings` remain
  for `THROWS_METHOD_THROWS_*` (the two beans; deliberate rethrows of a
  `RuntimeException` in `RemoteImageFetcher.exchange` and
  `WebloggerConfig.runAtClassLoad`).
- Arrays and interfaces: `PressroomMessage` copies its argument array in and
  out (null still means "no arguments"); `CachedContent` serves with
  `writeTo(OutputStream)` and `length()`, and `getContent()` returns a copy.
  Single-method interfaces are `@FunctionalInterface`; `UIActionPreparable` and
  `WeblogPinnedCredential` are roles found with `instanceof` and carry a
  reasoned suppression instead.

Considered and left out (opinion or noise here): `ReplaceJavaUtilDate` (JPA
pojos are `Date`-typed), `AvoidCatchingGenericException` (see "Generic
catches"), `UseConcurrentHashMap`, `AvoidLiteralsInIfCondition`,
`AvoidDuplicateLiterals`, `NullAssignment` (null means absent, or a buffer
dropped on close), `ConstructorCallsOverridableMethod` (the overrides reached
from a constructor return constants; `this-escape` is off for the same reason).
Tried and declined: `UseVarargs` (a Spring `@RequestParam` array and
template-reachable `UtilitiesModel`/`I18nMessages`/`PressroomMessages` methods
cannot be varargs); `EmptyMethodInAbstractClassShouldBeAbstract` (deliberate
no-op hooks on `BaseController` and the pager base);
`AvoidFieldNameMatchingMethodName` (the record idiom, and the lazily built
`throttle` fields are correct double-checked locking);
`AbstractClassWithoutAbstractMethod`; `PublicMemberInNonPublicType`
(`LazyExpiringRenderCache` methods its public subclasses expose).

Six PMD rules and five SpotBugs families are excluded, each with a reason
comment in the config file: three SpotBugs-core families and two find-sec-bugs
families (below). `QualityGatePomTest` fails the build if an exclusion lacks a
justification comment or the excluded set differs from the list it names (a
rule outside `PERMITTED_PMD_EXCLUSIONS`, a `<Match>` block beyond the three
families, a bug pattern outside `PERMITTED_SPOTBUGS_PATTERNS`), so widening
either set is a spec change, not an implementation decision.

Logging: everything is `org.slf4j` with parameterized `{}` logging. SLF4J only
formats when the level is enabled, so an
`if (log.isDebugEnabled()) { log.debug("x " + y); }` guard is ceremony.
`ProperLogger` is active with no exclusion. **`GuardLogStatement` is excluded
in `config/pmd/ruleset.xml` permanently**: PMD treats any non-trivial argument
(a method call, a ternary) as unprovably cheap, so it fires on the idiomatic
`{}` fed by `entry.getId()`; with parameterized SLF4J, violating it is
systematically not a defect. (A class-level suppression on 74 classes was
overruled: it silences future code, and one reason shared by many classes is a
family, which belongs in the config.) Still avoid eagerly building a
`StringBuilder`/`MessageFormat.format()` or `stream().collect()` to hand to a
log call. Full accounting: the Follow-up section of
`docs/superpowers/specs/2026-08-18-static-analysis-quality-gates-design.md`.

SpotBugs detectors added by a bump were fixed in code, not excluded:
`IAOM_DO_NOT_INCREASE_METHOD_ACCESSIBILITY` (`doGet`/`doPost`/`doRun`
overrides stay `protected` over a `protected` parent; test callers sit in the
same package) and `USO_UNSAFE_*_METHOD_SYNCHRONIZATION` (no `synchronized`
methods on publicly reachable objects; use private lock objects). A tool bump
that adds detectors is expected to find things; fix them or justify a
site-level suppression, never widen `exclude.xml`.

**find-sec-bugs 1.14.0 runs inside the SpotBugs gate** (the parent pom's
`<plugins>`, pinned by `findsecbugs.version`). `QualityGatePomTest` fails if
the plugin is removed or if the filter excludes by anything but pattern name.
Two of its families are excluded:

- **The seven source markers** (`SPRING_ENDPOINT`, `SERVLET_PARAMETER` and the
  `SERVLET_HEADER`/`SERVER_NAME`/`QUERY_STRING` kind). They only mark where
  untrusted input enters. The sink detectors are the gate.
- **`CRLF_INJECTION_LOGS`.** Fixed once, by `%encode{%m}{CRLF}` in
  `log4j2.xml` (see `docs/dev/configuration.md`); `QualityGatePomTest` refuses
  the exclusion without that pattern.

**`IMPROPER_UNICODE` is deliberately not excluded.**
- It fires on every case fold near an `equals`, every `equalsIgnoreCase` and
  every `Normalizer.normalize`, with `Locale.ROOT` or without. Its value is the
  prompt on the next new site: folding a person-typed name inside a security
  decision is the bug it caught in `DisplayNames` (and `AdminApi` storing
  "falſe" as a boolean config value).
- Each existing site carries a suppression saying why its fold is safe: ASCII
  by construction; Tomcat's ISO-8859-1 header decoding (no U+0080 to U+00FF
  character folds into ASCII); configuration; display or author-content
  parsing; the `DisplayNames` fold itself. `QualityGatePomTest` refuses the
  family in `exclude.xml`.
- For a new site: fold a person-typed name the way `DisplayNames.fold` does
  (NFKC, upper then lower in `Locale.ROOT`, NFKC again); check an ASCII token
  with an ASCII-only pattern (`CASE_INSENSITIVE` without `UNICODE_CASE`, as
  `AdminApi`'s boolean check does); otherwise suppress the site with its
  reason.

`QualityGatePomTest` also pins the ways findings could be dropped without
touching `exclude.xml`:
- The filter may contain only `<Match>` elements, each holding one
  `<Bug pattern=...>`. A `code=` attribute would widen a match (SpotBugs ORs
  it with the pattern).
- The plugin configuration may not set `omitVisitors`/`visitors`,
  `onlyAnalyze`, `excludeBugsFile`, `includeFilterFile`, `maxRank`, or a second
  `excludeFilterFile`, in either pom or `.mvn/`.

Findings other than the excluded families were traced source to sink; the
fixed ones stay as rules: a shortcode tag pattern must not overflow the stack
on long unclosed prose; the anonymous installer must not show the JDBC URL,
username or a stack trace while the database is down (its pages point at
`pressroom.log`; `SQLScriptRunner` reports by statement position); HTTP
methods are compared exactly, not case-insensitively; the admin API accepts
ASCII-only boolean config values; a commenter may not take a member's display
name in fullwidth or bold letters. The rest carry `@SuppressFBWarnings` at the
method holding the sink, with a reason saying why the input is not
attacker-controlled and where it is constrained.

**Triaging a new finding:**
- Trace it from source to sink. Fix it if the input can reach the sink;
  otherwise suppress it at the narrowest element, with that reason.
- Never add a pattern to `exclude.xml` for a version bump.
- A method-level suppression does not reach a lambda inside the method, and
  nothing can annotate a static initializer. Move such a sink into a named
  method. SpotBugs reports a suppression that matches nothing as
  `US_USELESS_SUPPRESSION_*`.

**On SLF4J's varargs form a `Throwable` must stay the LAST argument, and no
`{}` may consume it.** `log.error("x {}", a, e)` preserves the stack trace;
`log.error("x {} {}", a, e)` binds `e` to the second placeholder via
`String.valueOf(e)` and the trace is silently gone. There is no compiler
check; read the argument list.

CPD runs at **110 tokens**. The old 200 missed real duplicates across a
routing/parsing boundary (`isLocale` in `WeblogRequest` and
`WeblogRequestMapper`, now `LocaleSegment`; the `<rendition>` parser in
`ThemeMetadataParser`). Remaining blocks carry `CPD-OFF` with a stated reason;
two (the day/month pagers) are marked deferred rather than excused. The
threshold is part of the gate's spec: `QualityGatePomTest` pins it, and
changing it means updating the design doc and that test, not just the pom.
Below 110 the gate costs more than it returns; that is not a claim that such
duplication is fine.

**Editing `config/pmd/ruleset.xml` has two parse-time traps.** A literal `{}`
anywhere in the file, including inside a comment, breaks PMD's ruleset merge
(the file is run through `MessageFormat`). A bare `--` inside an XML comment is
illegal XML, so the ASCII dash convention cannot be used there; the same rule
bites `runtimeConfigDefs.xml`, where it fails silently.

One-off suppressions go at the call site (`@SuppressWarnings("PMD.Rule")`,
`@SuppressFBWarnings`, `// CPD-OFF`) **with a reason** that does more than
restate the rule name; the two config files are for whole families only. A
pattern repeating within one class may carry the suppression on the class
declaration; a pattern repeating across many classes is a family and belongs in
the config file.

Cost: PMD+CPD+SpotBugs add ~10 seconds to a warm `verify`. Proof the gate bites
(one seeded violation per tool): `docs/superpowers/specs/2026-08-18-static-analysis-quality-gates-design.md`.

## Complexity

PMD `CognitiveComplexity` at `reportLevel` 20 (a method at 20 or more fails)
and `AvoidDeeplyNestedIfStmts` at `problemDepth` 3 (4 until the 2026-12
refactoring pass cleared the last twelve ifs nested three deep).
`QualityGatePomTest.complexityThresholdsArePinned` pins both numbers: lowering
one is welcome, raising one is a decision for this section.

How to keep a method under the gate:

- **Pin first.** Before touching a method, pin its uncovered branches in JaCoCo
  with characterisation tests (javadoc says so; each run against the old code).
- **Guard clauses, then one job per method.** An early return for the refusal,
  the not-found and the nothing-to-do case; extract the rest as a method named
  for what it decides (`siteHostClaim`, `servableMediaFile`, `slashMisplaced`),
  never numbered fragments. Keep the order of checks in the routing and
  security paths (`WeblogRequestMapper`, the resource servlets,
  `WeblogPermission.implies`) exactly.
- **Repeated shapes become small helpers.** `JpqlParameters` (business/jpa)
  hands back each bound value's `?n` placeholder; `ServableResource` is the
  resource servlets' shared lookup and reply; `CacheKeys.appendPageSegments` is
  the page key both page caches build.
- **Flag arguments split.** `myValidate(bean, user, isAdd, ...)` became
  `validateNew` and `validateEdit`.

Not gated, on purpose: Cyclomatic and NPath count every branch a flat switch or
a linear run of "if the field is present, set it" adds (`EntryDtos.applyWrite`,
`AdminDtos.applyPatch`); GodClass flags managers and controllers whose size is
their scope. When a method trips the gate, refactor it; a suppression is for a
method genuinely clearer as one piece (a parser or a state machine), with that
reason.

An if nested three deep now fails the build. The usual fix is the one above:
an early return for the refusal or the not-found case, or the inner block
extracted as a method named for what it decides (`credentialProperties`,
`siteSpaceNamedTemplate`, `staticPageCanonicalUrl`, `loginSessionExpired`).

## Log-only catches

The rule stays in `CLAUDE.md` in short.

**A `catch` that logs and falls through is fine in a display path and a bug in
a decision path; the difference is what the caller does with the answer.** Most
are correct (a sidebar that cannot load renders empty). The wrong ones share a
shape:

```java
private void myValidate(...) {
    try {
        if (weblogManager.getTemplateByName(weblog, bean.getName()) != null) {
            addError(model, "pagesForm.error.alreadyExists", ...);
        }
    } catch (WebloggerException ex) {
        log.error("Error checking page name uniqueness", ex);   // <-- no error added
    }
}
// caller:
myValidate(bean, template, request, model);
if (!hasErrors(model)) { ...save... }
```

The caller reads an empty error list as "passed", so an unreachable store let
the save through unchecked. **A check that could not run is not a check that
passed.** `TemplatesApi` fails closed, and its tests pin it.

When adding a `catch` that only logs, ask what the caller does next; if it
proceeds as though nothing was wrong, fail closed. Two sweeps to repeat:
methods named `*validate*`/`check*` with a log-only catch, and `boolean`
methods that swallow (what matters is the value they fall through to; every one
today falls to `false`, i.e. deny or degrade; `PressroomHandlerInterceptor.preHandle`
is fail-closed because a swallowed weblog lookup leaves `actionWeblog` null and
`enforceSecurity` then refuses).

## Shared state

The multithreading rules are not gated: `UseConcurrentHashMap` fires on every
local `HashMap`; `AvoidSynchronizedAtMethodLevel` and
`AvoidSynchronizedStatement` push `ReentrantLock` to avoid pinning virtual
threads, which `synchronized` no longer does on Java 24+, and the blocks here
already lock private objects (SpotBugs `USO_*`). Read shared mutable state by
hand instead. Current invariants:

- `CacheManager`'s registries are a `ConcurrentHashMap` and a
  `CopyOnWriteArraySet`: a cache is built on first use (a throttle on its
  controller's first request) while another thread clears every cache or fans
  out an invalidation (`CacheManagerTest`, two re-entrant registration tests).
- `PluginManagerImpl` keeps its plugin registry in an instance field, never a
  static (`PluginManagerPluginsTest.aManagerSeesOnlyThePluginsItLoaded`).
- `ThemeManagerImpl` swaps a theme on a request thread when
  `themes.reload.mode` is on: a `ConcurrentHashMap` and one `put`, never
  `remove` then `put` (no deterministic test; a dev-mode-only race).

**PMD's `NonThreadSafeSingleton` (quickstart) throws on a record component in a
null check** and is then not applied to that file: 7.28's `shouldConsiderField`
asks for the component's `FieldDeclaration` ancestor with `firstOrThrow`, and a
record component has none. Go through the accessor (`handle() == null`, as in
`PageReference` and `ReaderClaims`). A processing error does not fail the
build, so read the PMD output for "Exception applying rule" after adding a
record.

## Generic catches

PMD's `AvoidCatchingGenericException` is not gated, and will not be: most sites
are boundaries where a broad catch is the design (a controller action that
answers "check the logs" rather than a 500; a servlet that answers 404 for any
request it cannot parse; a background task loop; a plugin or shortcode
callback; a best-effort side effect after a commit; a display path that must
render). Holding the rule would mean a suppression at well over a third of its
sites.

What is gated instead is SpotBugs `REC_CATCH_EXCEPTION` (zero in the
`exclude.xml` family). It flags a `catch (Exception)` whose try block throws no
`Exception` itself, so the catch silently takes runtime faults too. Say what is
caught:

- One failure mode: catch it (`Integer.parseInt` takes `NumberFormatException`,
  a session lookup `IllegalStateException`).
- Checked exceptions plus runtime faults on purpose: list them and write
  `RuntimeException` out, with a comment when the reason is not obvious (a
  parser of untrusted bytes such as metadata-extractor fails on a malformed
  file with whatever its parser hit; `catch (WebloggerException |
  RuntimeException e)` is the usual form).
- SpotBugs flags only some shapes; it is a floor, not a review.

**An `InterruptedException` inside a broad catch is a defect.** `waitFor`,
`sleep` and `Future.get` clear the interrupt flag when they throw, so a
`catch (Exception)` around them that does not call
`Thread.currentThread().interrupt()` loses the request to stop. Catch it on its
own, stop whatever the thread was waiting on, and restore the flag
(`CwebpEncoder.run`, pinned by `CwebpEncoderTest`).

**A broad catch in a decision path fails closed** (see "Log-only catches").
Every one in a `validate`/`check`/permission method falls to deny or skip
today: `PressroomHandlerInterceptor`, `ApiTokenAuthFilter`, `UtilitiesModel`'s
permission checks, `WeblogEditors` and the lease in `JPAThreadManagerImpl`.
