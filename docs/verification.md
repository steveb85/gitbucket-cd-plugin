# Verification

This document records the automated and smoke-test coverage for `gitbucket-cd-plugin`. The README
stays focused on installation and usage; details of individual verification runs live here.

## Automated tests

- Unit/H2 suite: **87 tests** (`sbt test`). The CI plugin fork has 47 tests, 1 canceled. Test
  dependencies use Testcontainers 1.21.4 (Docker API 1.44-compatible) with `testcontainers-scala`
  0.43.0.
- Container-backed `MigrationSpec` MySQL/PostgreSQL tests require Docker. Skip them with:

  ```bash
  sbt "testOnly * -- -l ExternalDBTest"
  ```

- GitHub Actions (`.github/workflows/build.yml`) runs `sbt test` and `sbt assembly` on Java 17 and
  Java 25, and uploads the resulting `target/scala-2.13/*.jar` artifacts.

## Smoke tests

Smoke environment: GitBucket **4.48.0**, GitBucket CI plugin **1.13.5** + CD plugin **0.4.12**,
native `git 2.34.1` in the GitBucket image, `-Xmx1g`, `allow_anonymous_access=false`.

### 0.4.12

- **Manual action redirect smoke (14 checks):** submitting the target page's Promote form posts to
  `/root/smoke/deployments/core-be/actions` and returns `302` with `Location` pointing to the new
  `/root/smoke/deployments/runs/4` page; the run page shows the queued operation flash message
  (`Operation web-promote-run4 queued for production (run #4)`), then runs and succeeds with
  `manual_state_reported=ok`. All 0.4.10/0.4.11 UI, environment-drift, cross-target isolation,
  token-cleanup and worker checks continue to pass.
- Unit suite remains **87 tests** passing.

### 0.4.11

- **Comparison performance smoke (14 checks):** the existing 0.4.10 smoke suite (overview/target
  wording, cross-target isolation, manual promotion, run/token lifecycle, workers) passes with the
  native-git comparison session/cache. The smoke container has native `git 2.34.1`, so the fast
  path is exercised on page render.
- **Comparison tests (87 total):** shared cache reuses fixed commit pairs across sessions, moving
  the branch resolves to a new OID and recomputes, equal commits short-circuit without a graph
  computation; native-git tests pass in the `gitbucket-cd-smoke:git` image and JGit-fallback tests
  pass in the no-git `eclipse-temurin:17-jdk-jammy` image.
- No schema, API or UI changes in this release.

### 0.4.10

- **Drift/wording + isolation + token regression smoke (14 checks):** overview renders
  `Newest artifact`, `Newest artifact rollout` and `Environment drift` headers; explicit branch
  drift text (`Matches branch staging`, `1 commit behind branch staging`) with tooltips; explicit
  verification label (`Verified`) in the newest-artifact column; `Environment drift` shows
  `Production is 1 commit behind Sandpit` before promotion and `Production matches Sandpit` after
  manual promotion; FE shows `Not comparable` + `Production has no reported commit`.
- Rollout detail wording: `Production is on v2.0.4`, `Production has no reported state`, and after
  promotion `All environments` + `Deployed to sandpit and production`; FE remains `Sandpit only` +
  `Production has no reported state`; target pages show `State reported`, branch drift and
  environment drift; cross-target isolation from 0.4.9 still passes.
- Unit tests (86 total) cover branch labels, `CDCompare.Diverged`, memoized compare invocation
  counts, same-SHA/different-artifact-ID matching, ahead/behind/diverged/not-comparable environment
  drift, newest unverified vs older verified artifact behavior, and the SQL projection for the
  deployment logs list omitting `LOG_OUTPUT` (verified via Slick statement SQL); run/worker/token
  checks continue to pass.

### 0.4.9

- **Cross-target isolation + rollout wording smoke (14 checks):** with two targets sharing
  `sandpit`/`production` (`core-be` and `core-fe`, where `core-be` sorts first), the `core-fe`
  target detail page shows only its own `fe-v1`/`fe-core-fe-1` artifact in sandpit and
  `no deployment state reported` in production; it contains no `v2.0.5`, `v2.0.4` or `bae506bb`
  state leaked from `core-be`.
- Overview header is `Latest artifact rollout` (no old `<th>Status</th>`); `core-be` shows
  `Production on v2.0.4` before promotion, `core-fe` shows `Production not reported`, and after
  manual promotion `core-be` becomes `All environments` while `core-fe` remains `Sandpit only` +
  `Production not reported`.
- Run/token regression checks continue to pass (failed/success/cancel/manual run tokens deleted,
  active token accepted while running, manual token survives until revoked, workers alive).
- Unit tests cover target-scoped detail state isolation, rollout detail wording (`Production on
  v2.0.2`, `Production not reported`, `Production failed`, `Not reported in any environment`),
  info styling for partial rollout and tooltip titles.

### 0.4.8

- **UI clarity + token regression smoke (12 checks):** overview renders compact `Sandpit only`
  status before promotion and `All environments` after it, octicons for check/heart/verified/compare,
  `<time datetime>` absolute+relative timestamps, collapsed `How to read this`, and tooltips for
  health/checks/drift instead of verbose badge labels/prefixes.
- Target page renders fact icons with accessible tooltips, artifact verification `42 passed`,
  verified/build-7 candidate details, `Reported here`, `<time>` timestamps, no
  `verification record(s)` wording, and no latest recorded operation before a manual action. After
  a manual promote of `v2.0.5` to production (run #4), the production card shows **Latest recorded
  operation** (`Promote v2.0.5`, `Run #4`) and the operations table anchors; overview shows
  `All environments`.
- Runs page shows trigger icons (`octicon-git-commit`, `octicon-rocket`), commit subjects and
  authors, queued `<time>` timestamps, retry provenance and collapsed help. Run #2 shows retry
  provenance, commit subject/author, queued/started/finished timeline with absolute+relative times,
  duration and dark log. Run #4 shows the human summary
  `Promote core-be → production — UI smoke promotion`, reason, target/env links and artifact.
- Token regression: failed, successful-retry, canceled and manual runs delete their `run:` tokens
  (`401` after completion, no `run:` rows in **Admin → CD Tokens**); an active held run's token is
  accepted while running; manual token remains valid until revoked. Both `gitbucket-cd-worker-*`
  threads remain alive.
- Unit tests add icon/color-class/tooltip mapping helpers, compact target status mapping with full
  tooltip title, and run helpers (commit subject, truncation, human event summaries, ISO instant).

### 0.4.7

- **Token lifecycle smoke (8 checks):** a manual token labelled `run:root/smoke#999` is rejected;
  a manual `smoke-manual` token is accepted (`200`). A failed run captures its `CD_REPORT_TOKEN`,
  which is rejected (`401`) after failure and leaves no `run:` row in **Admin → CD Tokens**. The
  successful retry's token works during execution (`reporting_api_http=200`, reported artifacts and
  state) then is rejected (`401`) and absent from the admin table; the manual token remains
  accepted. A held running run's token is visible as `Active` in the admin table and accepted by
  the API while running; after cancellation its token is rejected (`401`) and removed from the
  table. The manual token can still be revoked and remains listed as `Revoked` (`401`); both
  `gitbucket-cd-worker-*` threads are alive.
- **Upgrade smoke (3 checks):** starting 0.4.6 data containing legacy revoked `run:root/smoke#1`
  and `run:root/smoke#2` rows plus a manual token, then upgrading to 0.4.7, the migration leaves
  no `run:` rows, preserves the manual token (still accepted with `200`), and existing run history
  remains available.
- Unit/H2 tests cover `CDValidation.validateServiceTokenLabel` (reserved prefix, trimming,
  empty/length) and `MigrationSpec` verifies 0.4.7 removes active and revoked `run:` rows while
  keeping manual tokens including one containing `run:` mid-label.

### 0.4.6

- **Deployment logs menu smoke (10 checks):** repository side nav renders both **Deployments**
  (`/deployments`) and **Deployment logs** (`/deployments/runs`); rendered HTML confirms the
  active class moves from `Deployments` on overview/target pages to `Deployment logs` on runs and
  run detail pages.
- Runs page title/heading is `Deployment logs`; run detail breadcrumb is
  `Deployment logs > #N` with `All logs`; overview/target button says `Deployment logs`.
- Badge/naming, compact IDs, collapsed evidence, checkout/retry/token/worker checks from 0.4.5
  continue to pass.

### 0.4.5

- **UI badge/naming smoke (10 checks):** settings page title is `Deployments settings`, with
  radio **CD script / CD file** fields and no executor dropdown; runs/run pages use
  `Deployments` breadcrumbs and Build-style badges/dark log.
- Overview shows per-environment badges: `v2.0.5` sandpit is `Deployed`, `Health: Healthy`,
  `Checks: Verified`, `vs staging: Matches staging`; `v2.0.4` production is `Deployed`,
  `Health: Healthy`, `Checks: Verified`, `vs staging: 1 behind staging`; no ambiguous `Current`
  badge or `Current with staging` label.
- Target page cards show `Deployed artifact`, the four badges, observed commit/time, previous
  artifact, candidate chooser, Promote/Rollback and collapsed verification evidence. Full long
  artifact IDs are absent from visible text (compact IDs shown; full IDs remain in tooltips).
- Shared-alternates checkout, failed-run retry, temporary-token API read and both
  `gitbucket-cd-worker-*` threads continue to pass.

### 0.4.4

- **UI/config smoke (13 checks):** the CD settings page shows radio **CD script / CD file** fields
  (no executor dropdown), saves/renders the selected file field, and writes **CD** titles/tabs
  (historical 0.4.4 UI; 0.4.5 restored **Deployments** navigation and replaced the `Current` badge
  with separate state/health/checks/drift badges).
- Target page renders environment cards (current `v2.0.5` / previous `v2.0.4`), compact
  `sha256:11111111…` / `sha256:22222222…` IDs without showing full IDs in visible text, candidate
  chooser and collapsed evidence.
- CD overview shows release label/compact ID and `Current`; run/run log pages use Build-style
  badges, dark log and CD breadcrumbs.
- Checkout, retry, temporary-token and worker checks continue to pass.

### 0.4.3

- Native checkout uses `git clone --shared` alternates; in-pod Azure Files CIFS does not support
  `link()`, avoiding the `--local` hardlink error previously seen on run #9 (`Operation not
  supported`).
- Local smoke confirms shared clone/checkout of the exact SHA, a clean workspace, the retry flow,
  a temporary report-token API read returning `200`, and both `gitbucket-cd-worker-*` threads alive.

### 0.4.2

- A transient script failure records run #1 as failure. **Retry** from the web action creates run #2
  with `Retry of run #1 requested by root`, the same SHA, and a successful `gitbucket-cd` status/log.
  Run #1 stays unchanged and run #2 links back to #1.
- Retrying a successful run is rejected with the policy message.
- Temporary `CD_REPORT_TOKEN` API read returns `200`; both `gitbucket-cd-worker-*` threads are alive
  after runs.
- Upgrade smoke from a 0.4.1 data directory applies `0.4.2.xml` and preserves existing run/log data.

### 0.4.1 authentication

- `X-CD-Token`-only requests reach the API (`200`); missing or invalid tokens get JSON `401` (not
  GitBucket's empty `text/html` 401); Basic auth still works.
- A temporary `CD_REPORT_TOKEN` reports artifact/verification/state.
- Service tokens still get `403` on manual actions.
- With `allow_anonymous_access=true`, public anonymous reads work and anonymous writes are rejected
  with JSON `401`.

### 0.4.0 / 0.4.1 functional coverage

- Push waits for `gitbucket-ci` and posts `gitbucket-cd` pending/success.
- A failed `gitbucket-ci` marks the CD run failed with no script execution.
- A waiting run can be canceled.
- Release runs work in both plugin load orders with CI 1.13.5.
- PR open triggers PR-context runs.
- Manual Promote/Rollback creates an operation and run, receives target/environment/artifact
  variables, reports state via the temporary token, and releases the environment lock.

### Release listener load orders

Smoke-tested with both load orders (CI 1.13.5 + CD 0.4.1, and a higher-version CD test JAR loaded
before CI): both CI's release build and CD's release run triggered each time. Failures are logged
and never break release creation. Standalone installs of either plugin work through their own
release controller.
