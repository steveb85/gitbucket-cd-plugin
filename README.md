gitbucket-cd-plugin
===================

A separate GitBucket plugin that adds a **Deployments** view to repositories: configured deployable
targets and environments, the artifacts/versions that exist for each target, the reported state of each
environment, and deployment history.

It is designed as a companion to [gitbucket-ci-plugin](https://github.com/takezoe/gitbucket-ci-plugin),
not a replacement for it or a second CI engine. GitBucket remains source control; the CI plugin keeps
building and running checks; trusted deployment tooling performs rollouts. This plugin is where the
deployment picture is made visible and, in later phases, where promotion/rollback can be authorized.

> **Status:** Phase 0 + read-only MVP + Phase 2 reporting contract (`0.2.0`).
> The Deployments UI, target configuration and authenticated reporting API are implemented.
> Promotion and rollback actions, scoped machine identities and Studio Assistant adapters are not
> implemented yet. Nothing here deploys or runs commands.

## What is implemented (0.2.0)

- **Repository → Deployments** tab (`/:owner/:repository/deployments`):
  - one row per configured target and one column per environment across targets;
  - each environment cell shows only reported state, with an explicit **Unknown** badge and
    "no state reported" when nothing has been reported;
  - the latest artifact is shown with its verification result, never treated as deployed by itself;
  - relationship to the integration branch from the Git commit graph (`N ahead`, `N behind`,
    `Current with <ref>`, or `Unknown`);
  - a conservative target status ("Verified candidate available", "Current", "Deployed to ...",
    "Latest artifact failed verification", "Deployment failed", "Unknown", ...).
- **Target detail** (`/:owner/:repository/deployments/:target`):
  - target metadata (key, integration ref, adapter reference, description, environments);
  - per-environment observed state: status, deployed artifact, observed SHA, observation time, health,
    previous artifact, checked SHA, commit-graph comparison with the integration ref;
  - artifacts/versions with source commit link, release label, verification status and summary,
    build reference/link, retained/available flag, and individual verification evidence records;
  - deployment operation history (deploy/promote/rollback) with actor, reason and log link.
- **Repository settings → Deployments** (`/:owner/:repository/settings/deployments`, owners only):
  - add, edit and delete targets;
  - each target declares an immutable key, display name, integration ref, trusted adapter reference,
    a list of environment keys, and an optional description.
- **Authenticated reporting/read API** (`/api/cd/v1/*`):
  - register immutable artifact identity (artifact ID, source SHA, release label, build link, availability);
  - record verification evidence bound to artifact ID + source SHA, with conservative aggregation across suites;
  - report observed environment state (artifact, observed SHA, status, health, previous artifact, checked SHA, note);
  - record durable operation history with idempotent operation IDs;
  - read targets and target detail as JSON.
- **Helper script:** `scripts/cd-report.sh` for artifact/verification/state/operation reporting.
- **Read-only with respect to deployments:** there are no run, deploy, promote or rollback routes in this
  version. The reporting API records facts supplied by trusted tooling; it never executes commands.

## Repository configuration

Targets are declared per repository through **Settings → Deployments** (stored in `CD_TARGET` and
`CD_TARGET_ENVIRONMENT`). Target keys and environment keys must start with a lowercase letter or digit
and contain only lowercase letters, digits, hyphens and underscores (max 64 characters).

Target configuration only declares *what exists*. It never grants permissions and never contains
commands that the plugin executes. The `adapter` field is a server-side trusted adapter identifier for a
future execution phase; unknown adapter identifiers are displayed as inert text.

Example target set for a monorepo with several independently deployable applications:

| Target | Integration ref | Environments | Adapter |
|--------|-----------------|--------------|---------|
| `core-be` | `staging` | `sandpit`, `live` | `core-backend` |
| `spotify` | `staging` | `sandpit`, `live` | `spotify-frontend` |
| `belmont` | `staging` | `sandpit`, `live` | `belmont-frontend` |

## Data model

The plugin owns its own tables and migration (`update/gitbucket-cd_0.1.0.xml`); names are prefixed
`CD_` so they coexist with the CI plugin's `CI_*` tables.

| Table | Meaning |
|-------|---------|
| `CD_TARGET` | Deployable target per repository: key, display name, integration ref, adapter reference, position, description, timestamps |
| `CD_TARGET_ENVIRONMENT` | Ordered environment keys configured for a target |
| `CD_ARTIFACT` | Immutable artifact identity per target + source SHA, release label, build link, aggregate verification result, retention/availability, timestamps |
| `CD_VERIFICATION` | Individual verification evidence records for an artifact (suite, status, summary, build link, timestamps) |
| `CD_ENVIRONMENT_STATE` | Observed state per target/environment: artifact, observed SHA, status, health, previous artifact, checked SHA, observation time, note |
| `CD_OPERATION` | Deployment operations history: kind, status, requested/prior artifact, actor, reason, log link, timestamps |

### Reported value conventions

Adapters should report these values. Anything else is rejected by the API or shown conservatively
(usually as a default/unknown badge) rather than inferred as success.

- **Artifact verification status:** `verified`, `failed`, `pending`, `unknown` (API accepts the first three;
  new artifacts start as `unknown` until evidence is recorded).
- **Environment state status:** `current`, `deployed`, `pending`, `failed`, `rolled_back`, `unknown`.
- **Operation kind:** `deploy`, `promote`, `rollback`.
- **Operation status:** `pending`, `running`, `succeeded`, `failed`.

An artifact's `VERIFICATION_STATUS` is its verification result; deployment is a separate fact recorded in
`CD_ENVIRONMENT_STATE`. `OBSERVED_SHA` is the commit actually deployed in that environment, while
`CHECKED_SHA` is kept separate (e.g. the last commit the reporting tool inspected) so it can never be
mistaken for what is running.

The overview's ahead/behind is a repo-wide commit-graph comparison
(`git rev-list --left-right --count DEPLOYED_SHA...INTEGRATION_HEAD` equivalent via JGit), not a count
of relevant/affected applications. A monorepo target can be behind the integration branch with no
affected changes, or current while another target in the same repository lags behind.

## Reporting API (`/api/cd/v1`)

All API paths are under `/api/cd/v1/repos/:owner/:repository`.

### Authentication and authorization

- **Read endpoints** (`GET`) follow GitBucket repository visibility through the normal referrer check
  (public repositories can be read; private repositories require a signed-in reader or token/basic auth).
- **Write endpoints** require authentication as a **site administrator** (GitBucket account
  `isAdmin = true`, via a personal access token/basic auth or a signed-in admin session). Non-admins
  receive `403`; unauthenticated requests receive `401`. This is the Phase 2 minimal guard until a
  narrowly scoped machine identity/token type exists.
- Write requests must send `Content-Type: application/json`. Missing/wrong content type receives `415`.
  Bodies are limited to 256 KiB.
- Responses are JSON. Errors use `{"message":"..."}` with `400` validation, `401` authentication,
  `403` authorization, `404` missing target/artifact, `409` idempotency/conflict, `413` body too large,
  `415` content type.

Authentication works with GitBucket tokens (`Authorization: token <token>` or `Bearer <token>`) and
basic auth (`-u user:pass`) through GitBucket's standard `/api/*` authentication filter.

### Register an artifact

`POST /api/cd/v1/repos/:owner/:repository/targets/:target/artifacts`

```bash
curl -u root:root -H 'Content-Type: application/json' \
  -d '{
    "artifactId": "sha256:4f2c...",
    "sourceSha": "4dcec2dd23d9ed49b8e58697fb6329a3d807df24",
    "releaseLabel": "v2.0.4",
    "buildId": "build-7",
    "buildUrl": "https://ci.example.com/builds/7",
    "available": true
  }' \
  http://localhost:8080/api/cd/v1/repos/root/smoke/targets/core-be/artifacts
```

- `artifactId` and `sourceSha` are required; `sourceSha` must be a 7–64 character hexadecimal commit SHA.
- New artifacts are created with `verificationStatus: "unknown"` (never verified implicitly) and return `201`.
- Re-registering the same `artifactId` with the same `sourceSha` merges supplied optional fields and returns
  `200`. A different `sourceSha` for the same `artifactId` returns `409` (artifact identity is immutable).

### Record verification evidence

`POST /api/cd/v1/repos/:owner/:repository/targets/:target/verifications`

```bash
curl -u root:root -H 'Content-Type: application/json' \
  -d '{
    "artifactId": "sha256:4f2c...",
    "verificationId": "unit-2026-12-21",
    "status": "verified",
    "sourceSha": "4dcec2dd23d9ed49b8e58697fb6329a3d807df24",
    "suite": "unit",
    "summary": "42 passed",
    "buildId": "job-42",
    "completedAt": "2026-12-21T17:30:00Z"
  }' \
  http://localhost:8080/api/cd/v1/repos/root/smoke/targets/core-be/verifications
```

- Required: `artifactId`, `verificationId`, `status` (`verified` | `failed` | `pending`), `sourceSha`.
  `sourceSha` must match the registered artifact's source SHA or the request returns `409`.
- Optional: `suite` (max 200), `summary` (max 1000), `buildId` (max 200), `buildUrl` (http/https),
  `completedAt` (ISO-8601 with offset/Z; not allowed for `pending`; defaults to now for terminal statuses).
- The artifact must exist (`404` otherwise).
- Idempotency: replaying the same `verificationId` with the same evidence returns `200` without adding a
  second row; the same ID with different evidence returns `409`.
- Aggregate verification status is recomputed conservatively from all evidence for the artifact:
  evidence is grouped by `suite` (or `verificationId` when no suite is given), the latest record in each
  group wins (by completion time, falling back to receipt time), then failure dominates, pending comes
  next, and the artifact is `verified` only when every latest suite result is verified. Summary and
  `verifiedAt` come from evidence matching the aggregate result.

### Report observed environment state

`PUT /api/cd/v1/repos/:owner/:repository/targets/:target/environments/:environment/state`

```bash
curl -u root:root -X PUT -H 'Content-Type: application/json' \
  -d '{
    "status": "current",
    "artifactId": "sha256:4f2c...",
    "observedSha": "4dcec2dd23d9ed49b8e58697fb6329a3d807df24",
    "healthStatus": "healthy",
    "previousArtifactId": "sha256:old...",
    "checkedSha": "4c23b546251ccd69cf9aaf1975ced0c8910bcee1",
    "observedAt": "2026-12-21T17:40:00Z",
    "note": "rollout verified"
  }' \
  http://localhost:8080/api/cd/v1/repos/root/smoke/targets/core-be/environments/sandpit/state
```

- `status` is required: `current`, `deployed`, `pending`, `failed`, `rolled_back`, or `unknown`.
  `current`/`deployed` require `artifactId` or `observedSha`.
- `environment` must be configured for the target (`400` otherwise); `artifactId` must be registered for
  the target (`404` otherwise). If `artifactId` is supplied, `observedSha` defaults to its `sourceSha`;
  a conflicting explicit `observedSha` returns `409`.
- Omitting `previousArtifactId` preserves the prior artifact automatically when a different artifact is
  reported; `checkedSha` is stored separately from the observed deployed SHA.
- Reporting state is an upsert per target + environment (`200`). It does not change artifact verification.

### Record an operation

`POST /api/cd/v1/repos/:owner/:repository/targets/:target/operations`

```bash
curl -u root:root -H 'Content-Type: application/json' \
  -d '{
    "operationId": "op-2026-12-21-01",
    "environment": "sandpit",
    "kind": "deploy",
    "status": "succeeded",
    "requestedArtifactId": "sha256:4f2c...",
    "reason": "deploy verified candidate",
    "logUrl": "https://ci.example.com/logs/op-01",
    "requestedAt": "2026-12-21T17:41:00Z",
    "startedAt": "2026-12-21T17:41:05Z",
    "finishedAt": "2026-12-21T17:42:00Z"
  }' \
  http://localhost:8080/api/cd/v1/repos/root/smoke/targets/core-be/operations
```

- Required: `operationId` (max 64, no whitespace), `environment`, `kind` (`deploy` | `promote` | `rollback`),
  `status` (`pending` | `running` | `succeeded` | `failed`).
- Optional: `requestedArtifactId`, `priorArtifactId` (must be registered for the target if supplied; `404`
  otherwise), `reason`, `logUrl` (http/https), `requestedAt`, `startedAt`, `finishedAt`.
- `actor` is set by the server to the authenticated account's username (never taken from the request body).
- Idempotency/lifecycle: `operationId` identifies one operation. Repeating it with the same target,
  environment, kind, and artifacts updates its status/timing fields and returns `200` (so `pending → running →
  succeeded` is a sequence of posts with the same ID). Reusing it for a different operation returns `409`.
  Once an operation is `succeeded` or `failed`, a different status returns `409`.

### Read endpoints

- `GET /api/cd/v1/repos/:owner/:repository/targets` — JSON array of targets with their environments.
- `GET /api/cd/v1/repos/:owner/:repository/targets/:target` — target metadata, environment states,
  artifacts with their verification evidence, and operations (newest-first ordering consistent with the UI).

Example:

```bash
curl -u root:root http://localhost:8080/api/cd/v1/repos/root/smoke/targets/core-be | jq .
```

### Helper script

`scripts/cd-report.sh` wraps the write/read endpoints with `curl` + `jq`:

```bash
export CD_URL=http://localhost:8080 CD_USER=root CD_PASS=root CD_REPO=root/smoke CD_TARGET=core-be
ARTIFACT_ID=sha256:abc SOURCE_SHA=$(git rev-parse HEAD) RELEASE_LABEL=v2.0.4 \
  ./scripts/cd-report.sh artifact
ARTIFACT_ID=sha256:abc VERIFICATION_ID=unit-1 STATUS=verified SOURCE_SHA=$(git rev-parse HEAD) \
  SUITE=unit SUMMARY="42 passed" ./scripts/cd-report.sh verification
ENVIRONMENT=sandpit STATUS=current ARTIFACT_ID=sha256:abc HEALTH_STATUS=healthy \
  ./scripts/cd-report.sh state
OPERATION_ID=op-1 ENVIRONMENT=sandpit KIND=deploy STATUS=succeeded \
  REQUESTED_ARTIFACT_ID=sha256:abc ./scripts/cd-report.sh operation
./scripts/cd-report.sh show
```

Set `CD_TOKEN` instead of `CD_USER`/`CD_PASS` to use a GitBucket access token. Run the script without
arguments for the list of required/optional environment variables per command.

## Coexistence with the CI plugin

This is a separate plugin JAR with a distinct identity and routes:

| | CI plugin (1.13.4) | CD plugin (0.2.0) |
|-|--------------------|-------------------|
| Plugin ID | `ci` | `cd` |
| Scala package | `io.github.gitbucket.ci` | `io.github.gitbucket.cd` |
| JAR | `gitbucket-ci-plugin-1.13.4.jar` | `gitbucket-cd-plugin-0.2.0.jar` |
| Tables | `CI_*` | `CD_*` |
| Repository menu | Build (`/build`) | Deployments (`/deployments`) |
| Settings tab | Build (`settings/build`) | Deployments (`settings/deployments`) |
| API prefix | `/api/circleci/v1.1/*`, `/api/v3/*` guards | `/api/cd/v1/*` |

Both can be installed side by side. The CD plugin registers no receive/repository/pull-request hooks and
no controller paths that overlap the CI plugin's routes. Existing CI release triggers and merge guards
are untouched; keep them operating until a future CD phase explicitly takes ownership of a trigger and
the duplicate path is disabled.

## Compatibility and build

Targets GitBucket **4.48.x** with Scala 2.13.18, sbt 1.12.15 and Java 17 (CI also builds on Java 25),
matching the CI fork.

```bash
sbt test
sbt assembly
# -> target/scala-2.13/gitbucket-cd-plugin-0.2.0.jar
```

Install by copying the JAR into the GitBucket plugins directory (`GITBUCKET_HOME/plugins/`) and
restarting GitBucket. The Liquibase migration runs automatically on load. The unit/H2 suite is 38 tests.
The container-backed `MigrationSpec` tests (MySQL 8.0/5.7, PostgreSQL 16/11) require Docker; run
`sbt "testOnly * -- -l ExternalDBTest"` to skip them on machines without Docker.

## Design boundaries

- No arbitrary shell execution from the browser, target configuration, artifact metadata or API payloads.
- No deployment actions in this version; the UI is read-only and the reporting API only records facts.
- The reporting API currently requires a site-administrator identity; narrowly scoped/machine identities
  and environment-scoped roles are future work.
- No studio-assistant-specific logic: AKS, ACR, Azure Blob, Cloudflare, Prisma, etc. stay in trusted
  target-specific adapters/scripts.
- Unknown, stale and failed states are displayed explicitly; a verified artifact is never conflated with
  a deployment.
- A future write phase should persist operations before execution, use per-target/environment locking and
  stale-request protection, verify health before updating observed state, and keep rollback scoped to
  immutable artifact IDs.

## License and attribution

Apache License 2.0 (see `LICENSE`). The project follows the plugin structure and GitBucket integration
patterns of `gitbucket-ci-plugin` (Apache 2.0); see `NOTICE`.
