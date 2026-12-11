# Bug hunt, December 2026

An aggressive pass over the whole system, admin and reader alike, to find
defects and fix them. It uses mutation testing, SpotBugs beyond the gate's
settings, an audit of how well the test suite really tests, and hands-on
abuse of a running instance.

## Areas and owners

Each area is one agent in its own worktree, pinned to the same base. The
areas are drawn so that their fixes rarely touch the same files.

| Area | Covers |
|---|---|
| Mutation | PIT over the server-side logic packages; triage the surviving mutants |
| Static | SpotBugs with sb-contrib, tests included, the exclude filter re-examined; the test-efficacy audit (tests that cannot fail) |
| Admin UI | The React admin, the JSP pages that remain and the admin REST endpoints behind them, in code and in a headless browser |
| Reader UI | Themes, Velocity templates, reader JSPs, feeds, sitemaps, search, comments, SEO and JSON-LD, virtual hosts, both context paths |
| Robustness | `/api/v1`, MCP, authentication and ownership, CSRF and sessions, uploads, malformed and hostile input, concurrent requests |

## What a finding is

A finding is something the system does wrong that a user, reader, agent or
attacker could reach, or a test that cannot fail. Each one is written to
`reports/bughunt/<area>.md` (untracked) with its evidence and one status:

- **fixed**: names the commit;
- **not a bug**: says why (for example an equivalent mutant);
- **Jake decides**: it touches a product decision, a standing ruling or a
  cross-repo contract, so it is reported, not changed.

## Acceptance criteria

1. Every fixed bug has a test that was seen to fail for the reason expected
   before the fix, and passes after it.
2. Every mutant PIT leaves alive in a package it ran over is either killed
   by a new test that asserts behaviour, recorded as equivalent, or recorded
   as unreachable, with the reason.
3. SpotBugs with sb-contrib at threshold Low, run over main and test code,
   ends with each report either fixed or listed as not a defect with the
   reason. The build's own gate stays at zero violations.
4. No test is weakened, deleted or loosened to make a fix pass. No gate
   floor is lowered and no exclusion widened.
5. After all areas merge, `mvn clean install` passes on master, and the
   browser suite passes at `/` and at `-Dit.context.path=pressroom`.
6. Nothing is pushed, released or deployed as part of the hunt.
