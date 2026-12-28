# Changelog

All notable changes to `gitbucket-cd-plugin` are recorded here. Version numbers match the plugin
version and `build.sbt`.

## [0.4.12] - 2026-12-28

### Changed

- Submitting **Promote**, **Rollback** or **Deploy** from the target page now redirects to the
  newly queued deployment run's log page (like Retry already did), keeping the queued operation
  flash message visible so the user immediately sees queued/running status and live log output.
  Validation errors, permission errors and replayed operations without a run still redirect back to
  the target page. API behavior is unchanged.

## [0.4.11] - 2026-12-28

### Performance

- Reworked `CDCompare` to avoid full-history JGit walks on the Deployments overview:
  - Fast native-git path (`git merge-base` + `git rev-list --left-right --count`, 15s timeout,
    safe argument-list `ProcessBuilder`) with an optimized JGit fallback when git is unavailable
    or fails.
  - Equal resolved commits short-circuit to `Counts(0, 0)` without a walk.
  - Optimized JGit fallback uses `RevWalk.setRetainBody(false)`, ancestry checks
    (`isMergedInto`), and `MERGE_BASE` filtering instead of building a full-history `HashSet`.
- Added `CDCompare.session(repositoryDir)` for per-page use: opens the repo and resolves each
  SHA/ref once per page, memoizes page results, and closes the repository.
- Added a bounded process-wide commit-graph cache keyed by repository path + resolved commit OIDs
  (so branch moves produce a new key automatically). Reopening the overview page reuses prior
  comparison results instead of re-walking history.
- No schema, API or UI changes.

### Tests

- Added shared-cache test: fixed commits reuse cached results across sessions, moving the branch
  recomputes, and equal commits bypass graph computation. Native git path verified in the
  `gitbucket-cd-smoke:git` image (git 2.34.1) and JGit fallback verified in the no-git test image;
  both pass the 87-test suite.

## [0.4.10] - 2026-12-28

### Added

- Overview **Environment drift** column and target detail header summary comparing the last
  configured environment with the first (e.g. production vs sandpit) using resolved source commits
  rather than artifact IDs: `Production matches Sandpit`, `Production is N commits behind Sandpit`,
  `Production is N commits ahead of Sandpit`, `Production and Sandpit diverged`, or
  `Not comparable` with the reason (missing state/commit, fewer than two environments).
- Environment drift handles both ahead+behind divergence and unrelated histories (`CDCompare.Diverged`).

### Changed

- Branch drift is explicit and visible as text: `Matches branch X`, `N commits behind branch X`,
  `N commits ahead of branch X`, `N commits ahead, M commits behind branch X`, or
  `Diverged from branch X` (tooltips remain available).
- Overview artifact column renamed **Newest artifact** with a visible text verification label
  (`Verified`/`Failed`/`Pending`); rollout column renamed **Newest artifact rollout** and uses
  explicit wording such as `Production is on v2.0.2`, `Production has no reported state`,
  `Deployed to sandpit and production`. Rollout matching now also considers matching source SHAs
  (not only artifact IDs), and an unverified newest artifact does not borrow an older verified
  artifact's rollout.
- Timestamps clarify their source: overview/target cards say **State reported**, operations table
  says **Requested**, run list says **Queued**; artifact/run timeline labels remain explicit.
- Target detail/verification/candidate bubbles show verification text labels alongside icons.

### Performance

- `CDCompare` results are memoized per rendered page/request in `CDController` (branch drift,
  environment drift and row comparisons share the cache).
- Deployment logs list (`loadCDRuns`) uses a lightweight `CD_RUN_DETAIL` projection excluding
  `LOG_OUTPUT`; single-run pages still load the full log. `CDRunNumberGenerator` now queries only
  `CD_RUN.RUN_NUMBER` instead of loading full runs.

### Tests

- Added tests for same source SHA with different artifact IDs, ahead/behind/diverged/not-comparable
  environment drift, newest unverified vs older verified artifact behavior, branch drift labels,
  memoized compare invocation counts and SQL projection omitting `LOG_OUTPUT`.
- No database migration or API changes.

## [0.4.9] - 2026-12-28

### Fixed

- Target detail pages now scope environment state rows to the requested `targetKey`. Previously they
  found the first repository state matching only the environment name, so targets sharing
  `sandpit`/`production` could display another target's artifact, note and health/drift values on
  their detail page (while the overview and API were already target-scoped).

### Changed

- Overview's last column is renamed **Latest artifact rollout** and partial rollouts use info
  styling plus a detail line explaining other configured environments:
  - `Sandpit only` + `Production on v2.0.2` when production is deployed on an older artifact;
  - `Sandpit only` + `Production not reported` when production has no reported state;
  - `Production failed` / `Production pending` when that environment's state says so;
  - `All environments` (green) only when every configured environment is on the latest artifact;
  - `Verified candidate` + `Not reported in any environment` when nowhere is on it yet.
- No database migration or API changes.

## [0.4.8] - 2026-12-28

### Changed

- UI clarity pass (no schema or API changes):
  - Replaced repeated `Health:`/`Checks:`/`vs <ref>:` text badges with colored Octicon fact icons
    and tooltips/accessible labels on the overview and target pages; state pills and target status
    labels also carry icons and compact labels (full wording remains in tooltips).
  - Moved long explanatory text and legends into collapsed **How to read this** blocks.
  - Standardized timestamps to `<time datetime="...">` with full absolute date/time plus relative
    age on overview cells, target cards, artifact/operation rows, runs and run detail; run detail
    adds a queued/started/finished timeline and duration.
  - Run list and run detail now show commit subject/author, PR title and target branch, release
    name, manual reason, trigger icons, target/environment links and artifact context; target cards
    show the latest recorded operation with run link, and candidate artifact rows show verification
    summary, verified timestamp and build link.

## [0.4.7] - 2026-12-23

### Changed

- Temporary per-run report tokens (`run:<owner>/<repository>#<runNumber>`) are now **deleted** when
  the run reaches any terminal outcome — success, failure, timeout, OOM, manual cancel or startup
  recovery — instead of remaining permanently as `Revoked` rows. They appear in **Admin → CD
  Tokens** only while the run is active. Manually created service tokens are unchanged and manual
  revocation still keeps the row as `Revoked`.
- `run:` is reserved for temporary run-token labels; manual token creation rejects labels starting
  with `run:` (case-insensitive), and the Admin → CD Tokens page explains the lifecycle.
- Run worker now creates the token inside the guarded execution block so setup failures after a
  run is claimed still finish the run and clean up its token.

### Database

- Added migration `update/gitbucket-cd_0.4.7.xml`, deleting legacy `run:%` rows (active and
  revoked) from `CD_SERVICE_TOKEN`. No schema changes.

## [0.4.6] - 2026-12-21

### Added

- Added a second repository side-nav entry **Deployment logs** (`/deployments/runs`, key
  `deployment-logs`) alongside **Deployments** (`/deployments`), giving direct access to the
  Build-style run history and logs. Run list and run detail pages highlight **Deployment logs**;
  overview and target detail highlight **Deployments**.
- Renamed the runs page title/heading to **Deployment logs**; run detail breadcrumb is
  `Deployment logs > #N` with an `All logs` button; overview/target link button renamed to
  **Deployment logs**.
- No database migration (version-only plugin update).

## [0.4.5] - 2026-12-21

### Changed

- Restored **Deployments** naming for the repository side-nav menu, settings tab and page
  breadcrumbs (0.4.4's **CD** label was less clear in navigation; URLs remain `/deployments...`).
- Overview and target environment cards now show separate fact badges:
  - **State** — reported environment state (`Deployed`, `Pending`, `Failed`, `Rolled back`,
    `Unknown`); the reported `current` state is displayed as `Deployed` rather than `Current` so it
    is not confused with branch drift or health.
  - **Health** — script-reported health (`Healthy`, `Degraded`, `Unhealthy`, `Unknown`).
  - **Checks** — verification status of the deployed artifact (`Verified`, `Failed`, `Pending`,
    `Unknown`).
  - **vs `<integrationRef>`** — commit-graph drift (`Matches <ref>`, `N behind <ref>`,
    `N ahead of <ref>`, `Unknown`).
- Removed the misleading row-level “vs integration” overview column (which used one latest
  deployed SHA); each environment now shows its own drift badge. Target summary labels no longer
  use `Current`: `Latest artifact deployed to all environments`,
  `Latest artifact deployed to <env> only`, `Verified candidate available`, etc.
- Target cards label the deployed artifact as **Deployed artifact** and use `Observed artifact`
  in the manual action chooser.
- Build fix: Testcontainers test dependencies upgraded to **1.21.4** (override for
  `testcontainers`, `jdbc`, `mysql`, `postgresql`) so GitHub Actions' Docker daemon accepts the
  client API version (1.21.3 defaulted to Docker API 1.32; daemons now require ≥1.40).
- No database migration (version-only plugin update).

## [0.4.4] - 2026-12-21

### Changed

- Refreshed the CD UI to match the CI plugin's Build pages:
  - **CD** repository menu and settings tab labels, Build-style radio **CD script / CD file** fields
    with grouped **CD**, **When to deploy** and **Manual actions** panels.
  - Release labels shown first with compact artifact/operation IDs; full IDs remain in
    tooltips/details.
  - Target pages use per-environment state cards, a verified candidate artifact chooser and
    collapsed verification evidence.
  - CD overview uses release labels/compact IDs and current status; run history and run log pages
    use Build-style badges, breadcrumbs and a dark log panel.
- No database migration (version-only plugin update).

## [0.4.3] - 2026-12-21

### Changed

- Native workspace checkout now uses `git clone --shared --no-checkout` with alternates
  (`.git/objects/info/alternates`) instead of `--local` hardlinks. This works on Azure Files CIFS,
  where `link()` is unsupported, and still avoids copying large packs on every run.

## [0.4.2] - 2026-12-21

### Added

- Native git workspace checkout (`git clone --local --no-checkout` followed by detached checkout)
  so large repository packs are read by the native git process instead of filling GitBucket's JVM
  heap. Checkout has a 5 minute timeout and honors cancellation. Replaced by `--shared` alternates
  in 0.4.3 for CIFS compatibility.
- **Retry** action for failed automated runs (`push`, `pull_request`, `pull_request_merged`,
  `release`). Retry creates a new run for the same SHA and trigger/PR/release context using the
  current CD configuration and normal status gating; the failed run and log remain unchanged and
  the new run links back via `RETRY_OF_RUN_NUMBER`.
- `OutOfMemoryError` handling in the runner: OOM is recorded in the run log, the run completes as
  failed, and commit-status/operation cleanup is still applied. Unexpected worker termination now
  starts a replacement worker (`gitbucket-cd-worker-N`) so the two-worker pool stays available.

### Database

- Added migration `update/gitbucket-cd_0.4.2.xml`, adding nullable
  `CD_RUN_DETAIL.RETRY_OF_RUN_NUMBER`.

## [0.4.1] - 2026-12-21

### Fixed

- CD API token authentication now works when GitBucket's `allow_anonymous_access=false`. `/api/cd/v1`
  is declared in `Plugin.anonymousAccessiblePaths` so token-bearing requests reach `CDApiController`,
  which enforces its own authentication: invalid/revoked tokens receive JSON `401`, anonymous
  requests without a token are rejected with JSON `401` while anonymous access is disabled, and
  service tokens still receive `403` on manual actions. Anonymous reads of public repositories keep
  working when `allow_anonymous_access=true`.

## [0.4.0] - 2026-12-21

### Added

- Per-repository CD configuration (executor script/file, required status contexts, run on releases,
  fork PRs, skip branch pushes, manual-action restriction).
- Deployment runs and the bounded worker pool (`CDRunManager`) with run gate polling of required
  commit status contexts, run logs/statuses, cancellation and `gitbucket-cd` commit statuses.
- Operation-to-run links for manual Promote/Rollback actions and targets/environments.

### Database

- Added migration `update/gitbucket-cd_0.4.0.xml` (CD config, runs and operation run link; drops
  old adapter/claim columns).

## [0.3.0] - 2026-12-21

### Added

- Repository-scoped CD service tokens (hashed metadata, scopes, creation/revocation UI).
- Environment locks and operation cancellation for manual actions.

### Database

- Added migration `update/gitbucket-cd_0.3.0.xml` (service tokens and environment locks).

## [0.2.0] - 2026-12-21

### Changed

- Version checkpoint; no schema migration.

## [0.1.0] - 2026-12-21

### Added

- Initial target, artifact, verification, environment-state and operation data model and reporting
  API scaffolding.

### Database

- Added migration `update/gitbucket-cd_0.1.0.xml`.
