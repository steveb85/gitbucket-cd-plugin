gitbucket-cd-plugin
===================

A separate GitBucket plugin that adds deployment runs, logs, deployment status and manual
**Promote / Rollback** actions to repositories. It is deliberately shaped like a sibling of
[gitbucket-ci-plugin](https://github.com/takezoe/gitbucket-ci-plugin): one configured script/file,
the same GitBucket hooks and commit-status integration, plus a deployment view and manual actions.

The plugin is generic: it knows nothing about Kubernetes, ACR, Azure Blob or any specific project.
The configured script/file does all deployment lifting. Studio Assistant uses it for Kubernetes
backend rollouts from ACR images and versioned frontend bundle deployment to Azure Blob, but any
GitBucket user can configure their own deployment script.

> **Status:** `0.4.4` — CI-plugin-shaped deployment runner with hooks, commit-status gating, run
> logs/status, target/environment deployment view, manual promote/rollback and safe retry of failed
> automated runs. Verified with GitBucket 4.48.0 alongside CI plugin `1.13.5`. `0.4.4` refreshes
> the UI: **CD** menu/settings label, Build-style radio **CD script / CD file** settings layout,
> release labels primary with compact artifact/operation IDs, per-environment cards and candidate
> chooser on target pages, and Build-style run history/log pages. `0.4.3` added CIFS-safe
> `--shared` checkout; `0.4.2` native git checkout, OOM logging/worker recovery and Retry; `0.4.1`
> fixed service-token and `CD_REPORT_TOKEN` access when `allow_anonymous_access=false`.

## How it works

- **One configuration per repository** (Settings → CD):
  - **Enable CD** — while disabled there are no CD hooks or manual actions.
  - **CD script / CD file** — radio choice matching the CI plugin's Build script / Build file
    layout; both fields are shown and the selected one is used.
  - **Required status checks** — comma-separated GitBucket commit status contexts (default
    `gitbucket-ci`). Hook-triggered runs wait until every required context is `success` on the
    commit before executing the script; a failed required context fails the run without executing it.
    Leave empty to run immediately.
  - **When to deploy** — **Run on release creation** (default on), **Run on pull requests from forks**
    (default off), **Skip direct branch pushes**.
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
- **Manual actions:** on a target detail page (CD → target), each environment has a state card showing
  current/previous artifact, source commit, health and observed time. An authorized user selects a
  verified retained artifact from the candidate list (release label primary, compact digest/commit,
  verification/build info) and clicks **Promote** or **Rollback**. The plugin validates policy,
  locks the target+environment, creates a `pending` operation, queues a manual CD run of the same
  configured script, and updates the operation when the run finishes. A second operation is
  rejected while one is active. Active runs/operations can be canceled.
- **CD view:** target/environment overview matrix using release labels first and compact IDs,
  ahead/behind against the integration ref, per-environment cards and candidate choices, compact
  artifact/verification history (evidence collapsed per artifact), and compact operation history
  with links to deployment runs. Run history and run logs use the CI Build history/output styling
  (badges, dark log panel) and support retry/cancel.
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
  break release creation. Smoke-tested with both load orders (CI 1.13.5 + CD 0.4.1, and a higher
  version CD test JAR loaded before CI): both CI's release build and CD's release run triggered each
  time. Standalone installs of either plugin work through their own release controller.

## Settings → CD

Per repository owners configure:

1. **CD configuration** — enable, radio **CD script / CD file**, required status contexts and the
   switches above (grouped in CD, When to deploy, and Manual actions panels).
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

## Deployment runs UI

- `/:owner/:repository/deployments` — **CD** overview matrix: release labels primary, compact
  artifact IDs/commits, reported states per environment, latest reported artifact, ahead/behind and
  target status.
- `/:owner/:repository/deployments/:target` — target/environment cards with current/previous artifact,
  observed commit, health/time, candidate artifact chooser and Promote/Rollback actions, compact
  artifact/verification history with collapsed evidence, and compact operation history.
- `/:owner/:repository/deployments/runs` — Build-style run history with badges, trigger/action,
  branch/PR/release, commit, target/environment, actor, timing, logs/cancel/retry and `retry of #N`.
- `/:owner/:repository/deployments/runs/:runNumber` — Build-style run summary with badge and dark
  deployment log, live polling while waiting/queued/running, cancel for active authorized users,
  Retry for failed automated runs, and a link to Promote/Rollback for failed manual runs.

## Data model

Migrations: `update/gitbucket-cd_0.1.0.xml` (targets/artifacts/etc.), `0.3.0.xml` (service tokens +
environment locks), `0.4.0.xml` (CD config, runs, operation run link; drops old adapter/claim
columns), `0.4.2.xml` (adds nullable `CD_RUN_DETAIL.RETRY_OF_RUN_NUMBER`).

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
| `CD_SERVICE_TOKEN` | Repository-scoped reporting token metadata (SHA-256 hash, scopes, creator, timestamps, revocation) |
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
- Temporary run tokens are created per run with the same `report` scope and label
  `run:owner/repo#runNumber`, injected as `CD_REPORT_TOKEN`, and revoked on run completion/cancel.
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

## Coexistence with the CI plugin

| | CI plugin (1.13.5) | CD plugin (0.4.4) |
|-|--------------------|-------------------|
| Plugin ID | `ci` | `cd` |
| Scala package | `io.github.gitbucket.ci` | `io.github.gitbucket.cd` |
| JAR | `gitbucket-ci-plugin-1.13.5.jar` | `gitbucket-cd-plugin-0.4.4.jar` |
| Tables | `CI_*` | `CD_*` |
| Repository menu | Build (`/build`) | CD (`/deployments`) |
| Settings tab | Build (`settings/build`) | CD (`settings/deployments`) |
| Admin page | Build (`/admin/build`) | CD Tokens (`/admin/cd`) |
| API prefix | `/api/circleci/v1.1/*`, `/api/v3/*` guards | `/api/cd/v1/*` |
| Commit status context | `gitbucket-ci` | `gitbucket-cd` |

Both can be installed side by side. With both installed, CI runs first as the required status
context; CD waits for `gitbucket-ci` success before executing its script. CI plugin `1.13.5` also
notifies CD about created releases through an optional ServletContext listener (`releaseCreated`);
CD has a fallback release controller when installed alone. CD uses no compile-time dependency on CI.

## Compatibility and build

Targets GitBucket **4.48.x** with Scala 2.13.18, sbt 1.12.15 and Java 17 (CI also tests Java 25).
Native `git` must be installed in the GitBucket runtime (`git` on `PATH`; verified with git 2.34.1)
because CD workspaces are checked out with a native `git` process rather than JGit.

```bash
sbt test
sbt assembly
# -> target/scala-2.13/gitbucket-cd-plugin-0.4.4.jar
```

For the CI fork with the release notification change:
`gitbucket-ci-plugin` 1.13.5 (`target/scala-2.13/gitbucket-ci-plugin-1.13.5.jar`).

Install by copying both JARs into `GITBUCKET_HOME/plugins/` and restarting GitBucket. Liquibase
migrations run automatically on load. The unit/H2 suite is 70 tests (CI plugin fork: 47 tests, 1
canceled). Container-backed `MigrationSpec` MySQL/PostgreSQL tests require Docker; skip with
`sbt "testOnly * -- -l ExternalDBTest"`.

Smoke-tested against GitBucket 4.48.0 with CI 1.13.5 + CD 0.4.4 (native `git 2.34.1` in the
GitBucket image, `-Xmx1g`, `allow_anonymous_access=false`):
- **0.4.4 UI/config smoke (13 checks):** CD settings page shows radio **CD script / CD file** fields
  (no executor dropdown), saves/renders the selected file field, and writes `CD` titles/tabs;
  target page renders environment cards, current `v2.0.5` / previous `v2.0.4`, compact
  `sha256:11111111…`/`sha256:22222222…` IDs without showing full IDs in visible text, candidate
  chooser and collapsed evidence; CD overview shows release label/compact ID and `Current`; runs/run
  pages use Build-style badges, dark log and CD breadcrumbs. Checkout/retry/temp-token/worker checks
  continue to pass;
- 0.4.3 uses `git clone --shared` alternates; in-pod Azure Files CIFS does not support `link()`, so
  the `--local` hardlink error on run #9 (`Operation not supported`) is avoided; smoke confirms
  shared clone/checkout exact SHA, clean workspace, retry flow, temp report-token API read `200`,
  and both `gitbucket-cd-worker-*` threads alive;
- 0.4.2 smoke: a transient script failure records run #1 as failure; **Retry** from the web action
  creates run #2 with `Retry of run #1 requested by root`, same SHA, and successful
  `gitbucket-cd`/log; run #1 stays unchanged and run #2 links back to #1;
- retrying a successful run is rejected with the policy message; temp `CD_REPORT_TOKEN` API read
  returns `200`; both `gitbucket-cd-worker-*` threads are alive after runs;
- upgrade smoke from a 0.4.1 data directory applies `0.4.2.xml` and preserves existing run/log data.
- `0.4.1` auth behavior remains: `X-CD-Token`-only requests reach the API (`200`); missing or
  invalid tokens get JSON `401` (not GitBucket's empty `text/html` 401); Basic auth still works;
  temporary `CD_REPORT_TOKEN` reports artifact/verification/state; service tokens still get `403`
  on manual actions; with `allow_anonymous_access=true`, public anonymous reads work and anonymous
  writes are rejected with JSON `401`.
- Prior `0.4.0/0.4.1` smoke coverage remains: push waits for `gitbucket-ci` and posts
  `gitbucket-cd` pending/success; failed `gitbucket-ci` marks the CD run failed with no script
  execution; waiting run cancel works; release runs in both load orders with CI 1.13.5; PR open
  triggers PR-context runs; manual Promote/Rollback creates an operation + run, receives
  target/env/artifact vars, reports state via temp token, and releases its lock.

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
