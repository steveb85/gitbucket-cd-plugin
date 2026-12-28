# gitbucket-cd-plugin [![build](https://github.com/steveb85/gitbucket-cd-plugin/actions/workflows/build.yml/badge.svg)](https://github.com/steveb85/gitbucket-cd-plugin/actions/workflows/build.yml)

A separate GitBucket plugin that adds deployment runs, logs, deployment status and manual
**Promote / Rollback** actions to repositories. It is deliberately shaped like a sibling of
[gitbucket-ci-plugin](https://github.com/takezoe/gitbucket-ci-plugin): one configured script/file,
the same GitBucket hooks and commit-status integration, plus a deployment view and manual actions.

The plugin is generic: it knows nothing about Kubernetes, ACR, Azure Blob or any specific project.
The configured script/file does all deployment lifting. Studio Assistant uses it for Kubernetes
backend rollouts from ACR images and versioned frontend bundle deployment to Azure Blob, but any
GitBucket user can configure their own deployment script.

![Deployments overview](docs/images/deployments.png)

![Deployment logs](docs/images/deployment-runs.png)

## Why this exists

`gitbucket-ci-plugin` builds and tests pushes and pull requests and publishes commit statuses.
This plugin covers what happens after those checks pass:

- deploy from GitBucket by running one configured script/file per repository;
- gate deployment runs on required commit statuses (by default `gitbucket-ci`), so a failed CI run
  never executes the deployment script;
- keep the run history, exit codes and logs for every deployment;
- track what artifact is observed in each target environment and compare it with the integration
  ref;
- let authorized users safely **Promote** or **Rollback** a verified, retained artifact with an
  explicit confirmation and environment lock — without adding a separate deployment tool.

## Installation

Requirements:

- GitBucket **4.48.x** (verified with 4.48.0)
- Java **17** or newer (CI also tests Java 25)
- native `git` available on `PATH` in the GitBucket runtime (verified with git 2.34.1); CD
  workspaces are checked out with a native `git` process rather than JGit
- Optional: [gitbucket-ci-plugin 1.13.5 fork](https://github.com/steveb85/gitbucket-ci-plugin) for
  CI builds and the default `gitbucket-ci` required status context. CD has no compile-time
  dependency on the CI plugin and also works standalone.

Install:

1. Download `gitbucket-cd-plugin-0.4.12.jar` from
   [the releases page](https://github.com/steveb85/gitbucket-cd-plugin/releases).
2. Copy the JAR into `GITBUCKET_HOME/plugins/`. If using the CI plugin too, copy
   `gitbucket-ci-plugin-1.13.5.jar` alongside it.
3. Restart GitBucket. Liquibase migrations run automatically on load.
4. Enable CD per repository in **Settings → Deployments**.

> **Security:** Like the CI plugin, this plugin executes arbitrary configured scripts/files on
> the GitBucket host. Do not expose it in an untrusted public environment; keep repository and
> settings access restricted. Fork pull request runs are disabled by default and manual actions
> are restricted to site administrators by default. See [Design boundaries](#design-boundaries).

### Quick start

1. Open the repository's **Settings → Deployments** tab, tick **Enable CD**, and choose the **CD script**
   (inline shell) or **CD file** (script in your repository) radio option.
2. Optionally set **Required status checks** (default `gitbucket-ci`) to gate hook-triggered runs
   on commit statuses.
3. Optionally add **Targets** and environments for the Deployments overview and manual actions.
4. Push, open/update or merge a pull request, or create a release (when enabled) to queue a run.
   Use the repository's **Deployments** menu for state/actions and **Deployment logs** for run
   history and logs.

## Compatibility

| Plugin version | GitBucket version | Notes |
|----------------|-------------------|-------|
| 0.4.x (current 0.4.12) | 4.48.x (verified 4.48.0) | Scala 2.13.18, sbt 1.12.15, Java 17+ (CI also tests Java 25), native `git` required |

See [CHANGELOG.md](CHANGELOG.md) for release history and [docs/verification.md](docs/verification.md)
for the test/smoke coverage recorded for each release.

## How it works

- **One configuration per repository** (Settings → Deployments):
  - **Enable CD** — while disabled there are no CD hooks or manual actions.
  - **CD script / CD file** — radio choice matching the CI plugin's Build script / Build file
    layout; both fields are shown and the selected one is used. CD script runs inline shell
    commands, CD file runs a script path relative to the repository.
  - **Required status checks** — comma-separated GitBucket commit status contexts (default
    `gitbucket-ci`). Hook-triggered runs wait until every required context is `success` on the
    commit before executing the script; a failed required context fails the run without executing
    it. Leave empty to run immediately.
  - **When to deploy** — **Run on release creation** (default on), **Run on pull requests from
    forks** (default off), **Skip direct branch pushes**.
  - **Manual actions** — **Restrict manual Promote/Rollback/cancel to site administrators**
    (default on; when unchecked repository writers/collaborators can also use manual actions).
- **Hooks (same events as the CI plugin):**
  - push to a branch (skipped for unprotected branches when "Skip direct branch pushes" is enabled;
    protected branches still run; push to an open PR branch runs once in PR context)
  - pull request opened / reopened / updated (pushed commits)
  - pull request merged (one run on the target branch)
  - release created (when enabled)
- **Commit status integration (`gitbucket-cd`):**
  - every hook-triggered run posts a `gitbucket-cd` commit status (`pending` while waiting for
    required checks or queued/running, then `success`/`failure`), so GitBucket's PR checks UI shows
    it naturally next to `gitbucket-ci`;
  - required status contexts can be configured per repository; there is no compile-time dependency
    on the CI plugin — any tool posting GitBucket commit statuses can gate CD;
  - manual actions do not post commit statuses.
- **Runner:** prepares the workspace with native git (`git clone --shared --no-checkout` then
  `git checkout --detach <sha>`) rather than a JGit full clone, so large repository packs are read
  by the native git process instead of filling GitBucket's JVM heap. `--shared` uses alternates
  (`.git/objects/info/alternates`) rather than hardlinks, so it works on Azure Files CIFS where
  `link()` is unsupported and avoids copying large packs on every run. Git checkout has a 5 minute
  timeout and honors cancellation; checkout output/errors go into the run log. The plugin then
  prepares the inline script (as `cd-run.sh`) or executes the repository file (`./<path>`), captures
  output and exit code, enforces a 60 minute timeout and supports cancellation. Runs are stored with
  status (`waiting`, `queued`, `running`, `success`, `failure`, `canceled`) and logs.
- **Failure resilience:** `OutOfMemoryError` is recorded in the run log (instead of leaving an
  empty log) and the run is completed as failed with commit status/operation cleanup still applied.
  Worker threads are named `gitbucket-cd-worker-N`; if a worker terminates unexpectedly a
  replacement is started automatically, keeping the two-worker pool available.
- **Retry:** failed automated runs (`push`, `pull_request`, `pull_request_merged`, `release`) show a
  **Retry** action on the run page and runs list. Retry creates a new run for the same exact SHA
  and trigger/PR/release context using the current CD configuration and normal status gating; the
  failed run and its log stay unchanged, and the new run links back via `RETRY_OF_RUN_NUMBER`.
  Failed `manual` runs do not get a one-click retry — the run page links to the target page's
  Promote/Rollback flow so confirmation, artifact policy and the environment lock are re-applied.
- **Manual actions:** on a target detail page (Deployments → target), each environment has a state card
  showing the deployed/previous artifact, source commit, health and observed time. An authorized
  user selects a verified retained artifact from the candidate list (release label primary, compact
  digest/commit, verification/build info) and clicks **Promote** or **Rollback**. Submitting the
  form redirects to the new run's deployment log page so its queued/running state and live output
  are immediately visible; validation errors remain on the target page. The plugin validates
  policy, locks the target+environment, creates a `pending` operation, queues a manual CD run of the
  same configured script, and updates the operation when the run finishes. A second operation is
  rejected while one is active. Active runs/operations can be canceled.
- **Deployments view:** target/environment overview matrix using release labels first and compact
  IDs. Each environment shows separate badges: reported **state** (`Deployed`/`Pending`/`Failed`/
  `Rolled back`/`Unknown`), reported **health** (`Health: Healthy` etc), artifact **checks**
  (`Checks: Verified`/`Failed`/`Pending`/`Unknown`) and **commit drift vs the integration ref**
  (`Matches sandpit`, `1 behind sandpit`, `N ahead of sandpit`). The target detail page has
  per-environment cards, verified candidate choices, compact artifact/verification history (evidence
  collapsed per artifact) and compact operation history with links to deployment runs. Run history
  and run logs use the CI Build history/output styling (badges, dark log panel) and support
  retry/cancel.
- **Reporting API + service tokens:** scripts can report artifacts, verification evidence, observed
  environment state and operations through `/api/cd/v1` using a repository-scoped `report` token
  (or a site administrator). A temporary report token is injected into every CD run as
  `CD_REPORT_TOKEN` and revoked when the run finishes.
- **Release listener compatibility (order-independent):** GitBucket 4.48 has no release hook, so CI
  and CD each override GitBucket's release routes as a fallback. Whichever controller is registered
  first handles the release event and notifies the other plugin through an optional ServletContext
  listener (`gitbucket-cd-release-listener` / `gitbucket-ci-release-listener`). CI plugin `1.13.5`
  registers `CIReleaseListener` (`CIReleaseTrigger`) and notifies CD's listener; CD's fallback
  controller also notifies CI's listener if CD happens to load first. Failures are logged and never
  break release creation. Both load orders are covered by smoke tests; standalone installs of
  either plugin work through their own release controller.

## Settings → Deployments

Per repository owners configure:

1. **CD configuration** — enable, radio **CD script / CD file**, required status contexts and the
   switches above (grouped in **CD**, **When to deploy** and **Manual actions** panels).
2. **Targets** — lightweight deployment status metadata and options for manual actions:

| Target | Integration ref | Environments |
|--------|-----------------|--------------|
| `core-be` | `staging` | `sandpit`, `production` |
| `core-fe` | `staging` | `sandpit`, `production` |
| `spotify` | `staging` | `sandpit`, `production` |
| `belmont` | `staging` | `sandpit`, `production` |

Target keys and environment keys use lowercase letters, digits, hyphens and underscores. The
single configured CD script decides what each target/environment means and reports the observed
state back through the reporting API.

![Deployments settings](docs/images/settings.png)

## Environment variables exposed to the CD script

**Run / context**

- `CD=true`
- `HOME`, `CD_BUILD_DIR` (run directory), `CD_WORKSPACE` (checked-out workspace)
- `CD_RUN_NUMBER`
- `CD_TRIGGER` — `push`, `pull_request`, `pull_request_merged`, `release`, `manual`
- `CD_ACTION` — `deploy` (hook-triggered) or `promote` / `rollback` / `deploy` (manual)
- `CD_REPO_SLUG` — `owner/repository`
- `CD_SERVER_URL`, `CD_API_URL` — GitBucket base URL
- `CD_REPORT_TOKEN` — temporary `report`-scope token for the reporting API, revoked at run end
- `CD_ACTOR` — user who triggered the run (pusher, PR opener/merger, releaser or manual actor)

**Commit / branch**

- `CD_BRANCH` — branch name, PR branch, or release tag
- `CD_COMMIT_ID`, `CD_COMMIT_SHORT_SHA`, `CD_COMMIT_BEFORE_SHA`
- `CD_COMMIT_MESSAGE`, `CD_COMMIT_AUTHOR`, `CD_COMMIT_AUTHOR_EMAIL`

**Pull request**

- `CD_PULL_REQUEST` — pull request id or `false`
- `CD_PULL_REQUEST_SLUG` — source `owner/repository` (fork aware)
- `CD_PULL_REQUEST_TITLE`
- `CD_PULL_REQUEST_TARGET_BRANCH`

**Release**

- `CD_RELEASE_TAG`, `CD_RELEASE_NAME`

**Manual actions**

- `CD_TARGET`, `CD_ENVIRONMENT`
- `CD_ARTIFACT_ID`, `CD_PRIOR_ARTIFACT_ID`
- `CD_SOURCE_SHA`, `CD_ARTIFACT_SHA` (artifact source commit when known)
- `CD_OPERATION_ID`, `CD_REASON`

Example script:

```bash
#!/bin/sh
set -eu
echo "trigger=$CD_TRIGGER action=$CD_ACTION branch=$CD_BRANCH target=$CD_TARGET env=$CD_ENVIRONMENT"

if [ -n "${CD_TARGET:-}" ] && [ -n "${CD_ENVIRONMENT:-}" ] && [ -n "${CD_ARTIFACT_ID:-}" ]; then
  # Example: report observed state after a successful manual action
  curl -fsS -X PUT -H "X-CD-Token: $CD_REPORT_TOKEN" -H "Content-Type: application/json" \
    -d "{\"status\":\"current\",\"artifactId\":\"$CD_ARTIFACT_ID\"}" \
    "$CD_API_URL/api/cd/v1/repos/$CD_REPO_SLUG/targets/$CD_TARGET/environments/$CD_ENVIRONMENT/state"
elif [ -n "${CD_RELEASE_TAG:-}" ]; then
  deploy_production "$CD_RELEASE_TAG"
elif [ "$CD_BRANCH" = "staging" ]; then
  deploy_sandpit
fi
```

## Deployments UI

The repository side menu has two entries: **Deployments** (`/deployments`, overview and target
detail) and **Deployment logs** (`/deployments/runs`, run history and logs). Each page highlights
its own menu entry.

- `/:owner/:repository/deployments` — **Deployments** overview matrix: release labels primary,
  compact artifact IDs/commits, reported state pills plus colored Octicon fact icons (health,
  checks) with tooltips/accessible labels, visible **branch drift** text (`Matches branch staging`,
  `1 commit behind branch staging`), and an **Environment drift** comparison between the last and
  first configured environments by source commit (`Production matches Sandpit`,
  `Production is N commits behind Sandpit`, `Production is N commits ahead of Sandpit`,
  `Production and Sandpit diverged`, or `Not comparable` with the reason). **Newest artifact**
  shows the newest registered artifact regardless of verification (verification is a visible text
  label: Verified/Failed/Pending), and **Newest artifact rollout** shows a compact badge plus
  detail such as `Production is on v2.0.2`, `Production has no reported state`, or
  `Deployed to sandpit and production`. Explanations and the legend live under a collapsed
  **“How to read this”** block.
- `/:owner/:repository/deployments/:target` — target/environment cards showing only that target's
  own environment state, with deployed/previous artifact, fact icons, visible branch drift,
  environment drift summary in the header, **State reported** commit/time, latest recorded
  operation (with run link when present), candidate artifact chooser showing text verification
  label/summary/verified time/build link, Promote/Rollback actions, compact artifact/verification
  history with collapsed evidence, and compact operation history.
- `/:owner/:repository/deployments/runs` — **Deployment logs** page: Build-style run history with
  status/trigger icons, badges, commit subject and author, branch/PR title/release name, target
  links, artifact/reason context, absolute+relative timestamps, duration, logs/cancel/retry and
  `retry of #N`.
- `/:owner/:repository/deployments/runs/:runNumber` — human-readable run summary (trigger event,
  PR title/target branch, release or manual action reason), commit subject/author, target and
  history links, queued/started/finished timeline with absolute+relative timestamps and duration,
  dark deployment log with live polling while waiting/queued/running, cancel for active authorized
  users, Retry for failed automated runs, and a link to Promote/Rollback for failed manual runs.
  Breadcrumb is `Deployment logs > #N`.

Timestamps use `<time datetime="...">` with the full date/time plus relative age; icons always have
a `title`/`aria-label` and screen-reader text so color is not the only signal. Run context uses
only data already stored on the run (commit message/author, PR id/title/target branch, release
tag/name, target/environment/artifact, manual reason); PR bodies/comments are not captured.

![Run detail and log](docs/images/run-log.png)

![Target detail and manual actions](docs/images/target-detail.png)

## Data model

Migrations: `update/gitbucket-cd_0.1.0.xml` (targets/artifacts/etc.), `0.3.0.xml` (service tokens +
environment locks), `0.4.0.xml` (CD config, runs, operation run link; drops old adapter/claim
columns), `0.4.2.xml` (adds nullable `CD_RUN_DETAIL.RETRY_OF_RUN_NUMBER`), `0.4.7.xml` (removes
legacy temporary `run:` tokens from `CD_SERVICE_TOKEN`; no schema change).

| Table | Meaning |
|-------|---------|
| `CD_CONFIG` | Per-repository CD settings: executor type/value, fork PRs, skip branch pushes, run on releases, manual admin restriction, required status contexts |
| `CD_RUN` | Core run record: run number, trigger, action, status, source repo, branch, SHA/commit metadata, PR/release refs, target/env/artifact refs, actor |
| `CD_RUN_DETAIL` | Run details: PR title/target branch, release name, reason, executor snapshot, required contexts, post-status flag, timestamps, exit code, log output, retry-of run number |
| `CD_TARGET` | Deployable target metadata: key, display name, integration ref, description, position, timestamps |
| `CD_TARGET_ENVIRONMENT` | Ordered environment keys for a target |
| `CD_ARTIFACT` | Immutable artifact identity per target + source SHA, release label, build link, aggregate verification, availability |
| `CD_VERIFICATION` | Individual verification evidence records (suite, status, summary, build link, timestamps) |
| `CD_ENVIRONMENT_STATE` | Observed state per target/environment: artifact, observed SHA, status, health, previous artifact, checked SHA, observation time, note |
| `CD_OPERATION` | Manual action audit: kind, status, requested/prior artifact, actor, reason, timestamps, linked run number |
| `CD_SERVICE_TOKEN` | Repository-scoped reporting token metadata: long-lived manual service tokens until revoked, plus temporary per-run tokens that exist only while their run is active (SHA-256 hash, scopes, creator, timestamps, revocation) |
| `CD_ENVIRONMENT_LOCK` | One active manual operation lock per target + environment |

## Reporting API (`/api/cd/v1`)

All paths are under `/api/cd/v1/repos/:owner/:repository`.

### Authentication

- **Site administrator** (session, GitBucket PAT/basic) can use all endpoints and manual actions.
- **Service tokens** (`X-CD-Token: cdp_...`) are created/revoked in **Admin → CD Tokens**
  (`/admin/cd`), are bound to one repository, and currently grant the `report` scope:
  - register/update artifacts, record verification evidence, report environment state and operation
    records;
  - service tokens cannot request/cancel manual actions or manage tokens.
  - labels starting with `run:` are reserved and rejected for manually created tokens.
- Temporary run tokens are created when a run starts executing with the same `report` scope and
  label `run:owner/repo#runNumber`, injected as `CD_REPORT_TOKEN`, and **deleted** when the run
  finishes — whether it succeeds, fails, times out, is canceled or is recovered as interrupted.
  They appear in **Admin → CD Tokens** only while active; long-lived manual service tokens remain
  in the table until manually revoked.
- The plugin declares `/api/cd/v1` in `Plugin.anonymousAccessiblePaths` so GitBucket's global
  `PreProcessController` lets token-bearing requests reach `CDApiController` when
  `allow_anonymous_access=false`. The controller enforces its own authentication: invalid or
  revoked service tokens get a JSON `401`, and anonymous requests without a token are rejected with
  a JSON `401` while `allow_anonymous_access=false` (including reads of public repositories). With
  `allow_anonymous_access=true`, anonymous reads of publicly readable repositories work as before.
- Read endpoints follow GitBucket repository visibility (or a scoped service token for its repo).
- Write endpoints require `Content-Type: application/json`; bodies limited to 256 KiB.

### Register artifact

`POST .../targets/:target/artifacts`

```json
{
  "artifactId": "sha256:...",
  "sourceSha": "4dcec2dd23d9ed49b8e58697fb6329a3d807df24",
  "releaseLabel": "v2.0.4",
  "buildId": "build-7",
  "buildUrl": "https://ci.example.com/builds/7",
  "available": true
}
```

- New artifacts start as `unknown`; same `artifactId` + `sourceSha` merges optional fields (`200`);
  different source SHA is `409`. Immutable identity.

### Record verification evidence

`POST .../targets/:target/verifications`

```json
{
  "artifactId": "sha256:...",
  "verificationId": "unit-2026-12-21",
  "status": "verified",
  "sourceSha": "4dcec2dd23d9ed49b8e58697fb6329a3d807df24",
  "suite": "unit",
  "summary": "42 passed",
  "buildId": "job-42",
  "completedAt": "2026-12-21T17:30:00Z"
}
```

- `status`: `verified` | `failed` | `pending`; `completedAt` is not allowed for `pending`.
- Idempotent per artifact + verification ID (same evidence `200`, different evidence `409`).
- Aggregate is conservative: latest per suite wins, failure dominates, then pending; `verified` only
  when every latest suite result is verified.

### Report observed environment state

`PUT .../targets/:target/environments/:environment/state`

```json
{
  "status": "current",
  "artifactId": "sha256:...",
  "observedSha": "4dcec2dd23d9ed49b8e58697fb6329a3d807df24",
  "healthStatus": "healthy",
  "previousArtifactId": "sha256:old...",
  "checkedSha": "4c23b546251ccd69cf9aaf1975ced0c8910bcee1",
  "observedAt": "2026-12-21T17:40:00Z",
  "note": "rollout verified"
}
```

- `status`: `current` | `deployed` | `pending` | `failed` | `rolled_back` | `unknown`.
- Environment/artifact must belong to the target; observed SHA must match the artifact when supplied;
  previous artifact is tracked automatically on change.

### Record operation history

`POST .../targets/:target/operations` records/updates operation rows (`operationId`, `environment`,
`kind`, `status`, `requestedArtifactId`, `priorArtifactId`, `reason`, `logUrl`, timestamps). Manual
actions create and complete these automatically via the runner.

### Manual action API

`POST .../targets/:target/environments/:environment/actions`

```json
{
  "kind": "promote",
  "artifactId": "sha256:...",
  "expectedCurrentArtifactId": "sha256:old...",
  "confirmed": true,
  "reason": "promote verified candidate"
}
```

- Requires a site administrator, or a repo writer when **Restrict manual actions to site
  administrators** is unchecked. Service tokens cannot request actions.
- `kind`: `promote` | `rollback` | `deploy`.
- Artifact must be registered for the target, available and `verified`; `expectedCurrentArtifactId`
  must match the observed environment artifact (`null`/empty when unknown) or `409` stale;
  `confirmed` must be `true`.
- `operationId` body field or `Idempotency-Key` header is used for idempotency; replaying the same
  operation returns `200`; reusing for another operation returns `409`.
- Creates a pending operation + environment lock, queues a manual CD run of the configured script
  with target/environment/artifact context, and returns `201` operation JSON including `runNumber`.

`POST .../targets/:target/operations/:operationId/cancel` cancels the operation and linked run (if
any) and releases the environment lock.

### Read endpoints

- `GET .../targets` — targets with environments.
- `GET .../targets/:target` — target metadata, environment states, artifacts with verification
  evidence and operations.

### Helper script (`scripts/cd-report.sh`)

The repository includes a small `curl`/`jq` helper for the reporting API. It needs `curl` and `jq`
installed.

Connection and target settings:

- `CD_URL` — GitBucket base URL (default `http://localhost:8080`)
- `CD_SERVICE_TOKEN` — repository-scoped CD service token, sent as `X-CD-Token`
- or `CD_TOKEN` — GitBucket access token, sent as `Authorization: token ...`
- or `CD_USER` / `CD_PASS` — basic authentication (default `root` / `root`)
- `CD_REPO` — `owner/repository` (required)
- `CD_TARGET` — target key (required)

Commands:

| Command | Required variables | Optional variables |
|---------|--------------------|-------------------|
| `artifact` | `ARTIFACT_ID`, `SOURCE_SHA` | `RELEASE_LABEL`, `BUILD_ID`, `BUILD_URL`, `AVAILABLE` |
| `verification` | `ARTIFACT_ID`, `VERIFICATION_ID`, `STATUS`, `SOURCE_SHA` | `SUITE`, `SUMMARY`, `BUILD_ID`, `BUILD_URL`, `COMPLETED_AT` |
| `state` | `ENVIRONMENT`, `STATUS` | `ARTIFACT_ID`, `OBSERVED_SHA`, `HEALTH_STATUS`, `PREVIOUS_ARTIFACT_ID`, `CHECKED_SHA`, `OBSERVED_AT`, `NOTE` |
| `operation` | `OPERATION_ID`, `ENVIRONMENT`, `KIND`, `STATUS` | `REQUESTED_ARTIFACT_ID`, `PRIOR_ARTIFACT_ID`, `REASON`, `LOG_URL`, `REQUESTED_AT`, `STARTED_AT`, `FINISHED_AT` |
| `show` | — | — (fetches the target detail JSON) |

Example:

```bash
CD_REPO=root/smoke CD_TARGET=core-be \
  ARTIFACT_ID=sha256:4dcec2dd SOURCE_SHA=$(git rev-parse HEAD) \
  RELEASE_LABEL=v1.2.3 ./scripts/cd-report.sh artifact

CD_REPO=root/smoke CD_TARGET=core-be ./scripts/cd-report.sh show
```

Inside a CD run the helper can use the injected token directly:

```bash
CD_URL="$CD_API_URL" CD_SERVICE_TOKEN="$CD_REPORT_TOKEN" \
  CD_REPO="$CD_REPO_SLUG" CD_TARGET="$CD_TARGET" ./scripts/cd-report.sh show
```

## Coexistence with the CI plugin

| | CI plugin (1.13.5) | CD plugin (0.4.12) |
|-|--------------------|-------------------|
| Plugin ID | `ci` | `cd` |
| Scala package | `io.github.gitbucket.ci` | `io.github.gitbucket.cd` |
| JAR | `gitbucket-ci-plugin-1.13.5.jar` | `gitbucket-cd-plugin-0.4.12.jar` |
| Tables | `CI_*` | `CD_*` |
| Repository menu | Build (`/build`) | Deployments (`/deployments`), Deployment logs (`/deployments/runs`) |
| Settings tab | Build (`settings/build`) | Deployments (`settings/deployments`) |
| Admin page | Build (`/admin/build`) | CD Tokens (`/admin/cd`) |
| API prefix | `/api/circleci/v1.1/*`, `/api/v3/*` guards | `/api/cd/v1/*` |
| Commit status context | `gitbucket-ci` | `gitbucket-cd` |

Both can be installed side by side. With both installed, CI runs first as the required status
context; CD waits for `gitbucket-ci` success before executing its script. CI plugin `1.13.5` also
notifies CD about created releases through an optional ServletContext listener (`releaseCreated`);
CD has a fallback release controller when installed alone. CD uses no compile-time dependency on CI.

## Build and test

Targets GitBucket **4.48.x** with Scala 2.13.18, sbt 1.12.15 and Java 17 (CI also tests Java 25).
Native `git` must be installed in the GitBucket runtime (`git` on `PATH`; verified with git 2.34.1)
because CD workspaces are checked out with a native `git` process rather than JGit.

```bash
sbt test
sbt assembly
# -> target/scala-2.13/gitbucket-cd-plugin-0.4.12.jar
```

Container-backed `MigrationSpec` MySQL/PostgreSQL tests require Docker; skip them with:

```bash
sbt "testOnly * -- -l ExternalDBTest"
```

GitHub Actions runs `sbt test` and `sbt assembly` on Java 17 and 25. See
[docs/verification.md](docs/verification.md) for the unit/H2 suite, smoke tests and upgrade checks.

## Release notes

See [CHANGELOG.md](CHANGELOG.md).

- **0.4.12** — manual **Promote / Rollback / Deploy** form submissions now redirect to the new
  deployment run's log page (matching Retry), so queued/running status and live logs are
  immediately visible with the confirmation flash message. Errors and replayed operations without
  a run remain on the target page.
- **0.4.11** — deployment overview performance: `CDCompare` now uses fast native `git
  merge-base`/`rev-list --left-right --count` (15s timeout, JGit fallback) instead of repeated
  full-history JGit walks, resolves each commit/ref once per page, and caches immutable comparison
  results in a bounded process-wide cache keyed by repository + resolved commit OIDs; equal
  commits short-circuit without a walk. No schema, API or UI changes.
- **0.4.10** — readable drift and artifact wording: explicit branch drift
  (`1 commit behind branch staging`), new **Environment drift** comparison using source commits
  (`Production matches Sandpit`, behind/ahead/diverged/not comparable), **Newest artifact**
  column with text verification label and explicit rollout wording; timestamps labeled
  **State reported**. Performance: `CDCompare` results memoized per page and the deployment logs
  list query excludes `LOG_OUTPUT` (single run loads the full log). No schema or API changes.
- **0.4.9** — fix target detail pages showing another target's environment state when targets
  share environment names (states are now scoped by target key); rename overview **Status** to
  **Latest artifact rollout** with detail lines such as `Production on v2.0.2` versus
  `Production not reported`; use info styling for partial rollouts. No schema or API changes.
- **0.4.8** — UI clarity pass: colored Octicon fact icons with tooltips replace repeated
  health/checks/drift text badges, explanatory text moves into collapsed **How to read this**
  blocks, timestamps show absolute date/time plus relative age, run list/detail show commit subject
  and author, PR title/target branch, release name, manual reason, trigger icons and a
  queued/started/finished timeline, and target cards show the latest recorded operation with run
  link plus richer candidate artifact details. No schema or API changes.
- **0.4.7** — temporary per-run report tokens are deleted when the run ends (success, failure,
  cancel or recovery) instead of remaining as `Revoked` rows; manual service tokens are unchanged.
  `run:` token labels are reserved, and the 0.4.7 migration clears legacy run tokens.
- **0.4.6** — add a second repository side-menu entry **Deployment logs** (`/deployments/runs`)
  for direct access to Build-style run history and logs, with independent menu highlighting from
  **Deployments**; run detail breadcrumb is `Deployment logs > #N`.
- **0.4.5** — UI clarity: restored **Deployments** navigation; separated environment state
  (`Deployed`/`Failed`/...), **Health**, **Checks** and **vs integration ref** drift badges;
  renamed reported state `Current` to `Deployed`; removed the misleading row-level integration
  comparison; added `Matches <ref>` drift wording. CI fix: Testcontainers 1.21.4 for current Docker
  API compatibility.
- **0.4.4** — UI refresh: Build-style radio **CD script / CD file**
  settings layout, release labels primary with compact artifact/operation IDs, per-environment
  cards and candidate chooser on target pages, and Build-style run history/log pages.
- **0.4.3** — native workspace clone uses `git --shared` alternates instead of `--local` hardlinks,
  so Azure Files CIFS (where `link()` is unsupported) works.
- **0.4.2** — native git checkout, `OutOfMemoryError` logging/worker recovery and **Retry** for
  failed automated runs.
- **0.4.1** — allow CD API token authentication when `allow_anonymous_access=false`.
- **0.4.0** — per-repository CD configuration, deployment runs and operation run links.

## Design boundaries

- Like the CI plugin, this plugin executes arbitrary configured scripts/files on the GitBucket host.
  Do not expose it in an untrusted public environment; keep repository/settings access restricted.
- Fork pull request runs are disabled by default; fork PRs never run the deploy script unless the
  repository owner explicitly enables it. Hook-triggered runs are gated on required commit statuses
  (default `gitbucket-ci`).
- Manual actions are restricted to site administrators by default, require explicit confirmation,
  a verified retained artifact and the currently observed environment artifact. The plugin never
  executes deployment commands itself beyond the configured repository script/file.
- No Kubernetes/ACR/Azure/Cloudflare/Prisma-specific logic in the plugin; that lives in the
  configured script and external tooling.
- Still future: environment-scoped roles/leases, global all-repository view, retention/cleanup policy,
  richer trigger filters (branch/path), built-in artifact registry integrations.

## License and attribution

Apache License 2.0 (see `LICENSE`). The plugin follows the structure and GitBucket integration
patterns of `gitbucket-ci-plugin` (Apache 2.0); see `NOTICE`.
