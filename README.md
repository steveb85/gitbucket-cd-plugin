gitbucket-cd-plugin
===================

A separate GitBucket plugin that adds a **Deployments** view to repositories: configured deployable
targets and environments, the artifacts/versions that exist for each target, the reported state of each
environment, and deployment history.

It is designed as a companion to [gitbucket-ci-plugin](https://github.com/takezoe/gitbucket-ci-plugin),
not a replacement for it or a second CI engine. GitBucket remains source control; the CI plugin keeps
building and running checks; trusted deployment tooling performs rollouts. This plugin is where the
deployment picture is made visible and where promotion/rollback can be authorized and queued.

> **Status:** Phase 0 + read-only MVP + reporting contract + Phase 3 plugin-side controls (`0.3.0`).
> Implemented: Deployments UI, target configuration, authenticated reporting API, scoped repository
> service tokens, site-admin-controlled promote/rollback actions (confirmed and locked), cancellation,
> and a pull-based trusted dispatch claim API. Not implemented yet: real deployment adapters/dispatchers
> (Kubernetes/Azure/FE), frontend immutable-bundle adapters, global dashboard/retention phase.

## What is implemented (0.3.0)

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
  - deployment operation history (deploy/promote/rollback) with actor, dispatcher claim identity,
    reason and log link;
  - site-admin action panels per environment for **Promote** / **Rollback** and **Cancel** on active
    operations.
- **Repository settings → Deployments** (`/:owner/:repository/settings/deployments`, owners only):
  - add, edit and delete targets;
  - each target declares an immutable key, display name, integration ref, trusted adapter reference,
    a list of environment keys, and an optional description.
- **Admin → CD Tokens** (`/admin/cd`, site administrators only):
  - create repository-scoped machine tokens with `report` and/or `dispatch` scopes;
  - raw token shown once, only SHA-256 hash stored, revocable, last-used timestamp tracked.
- **Authenticated API** (`/api/cd/v1/*`):
  - register immutable artifact identities;
  - record verification evidence bound to artifact ID + source SHA with conservative suite aggregation;
  - report observed environment state;
  - record operation history;
  - queue controlled actions, cancel operations, claim pending operations for trusted dispatchers;
  - read targets and target detail as JSON.
- **Helper script:** `scripts/cd-report.sh` for artifact/verification/state/operation reporting.
- **No command execution:** the plugin never runs deployment commands. Actions queue a pending
  operation; a trusted external dispatcher claims it, performs the rollout, and reports results/state.

## Repository configuration

Targets are declared per repository through **Settings → Deployments** (stored in `CD_TARGET` and
`CD_TARGET_ENVIRONMENT`). Target keys and environment keys must start with a lowercase letter or digit
and contain only lowercase letters, digits, hyphens and underscores (max 64 characters).

Target configuration only declares *what exists*. It never grants permissions and never contains
commands that the plugin executes. The `adapter` field is a server-side trusted adapter identifier;
dispatchers read it from claimed operations and resolve execution outside the plugin.

Example target set for a monorepo with several independently deployable applications:

| Target | Integration ref | Environments | Adapter |
|--------|-----------------|--------------|---------|
| `core-be` | `staging` | `sandpit`, `live` | `core-backend` |
| `spotify` | `staging` | `sandpit`, `live` | `spotify-frontend` |
| `belmont` | `staging` | `sandpit`, `live` | `belmont-frontend` |

## Data model

The plugin owns its own tables and migrations (`update/gitbucket-cd_0.1.0.xml`,
`update/gitbucket-cd_0.3.0.xml`); names are prefixed `CD_` so they coexist with CI's `CI_*` tables.

| Table | Meaning |
|-------|---------|
| `CD_TARGET` | Deployable target per repository: key, display name, integration ref, adapter reference, position, description, timestamps |
| `CD_TARGET_ENVIRONMENT` | Ordered environment keys configured for a target |
| `CD_ARTIFACT` | Immutable artifact identity per target + source SHA, release label, build link, aggregate verification result, retention/availability, timestamps |
| `CD_VERIFICATION` | Individual verification evidence records for an artifact (suite, status, summary, build link, timestamps) |
| `CD_ENVIRONMENT_STATE` | Observed state per target/environment: artifact, observed SHA, status, health, previous artifact, checked SHA, observation time, note |
| `CD_OPERATION` | Deployment operations history: kind, status, requested/prior artifact, actor, claim identity (`CLAIMED_BY`), reason, log link, timestamps |
| `CD_ENVIRONMENT_LOCK` | One active operation lock per target + environment; serializes action/reporting operations |
| `CD_SERVICE_TOKEN` | Repository-scoped machine token metadata: token ID, label, SHA-256 hash, scopes, creator, timestamps, revocation |

### Reported value conventions

Adapters should report these values. Anything else is rejected by the API or shown conservatively
(usually as a default/unknown badge) rather than inferred as success.

- **Artifact verification status:** `verified`, `failed`, `pending`, `unknown` (API accepts the first three;
  new artifacts start as `unknown` until evidence is recorded).
- **Environment state status:** `current`, `deployed`, `pending`, `failed`, `rolled_back`, `unknown`.
- **Operation kind:** `deploy`, `promote`, `rollback`.
- **Operation status:** `pending`, `running`, `succeeded`, `failed`; `canceled` is set only by the cancel route.
- **Service token scopes:** `report`, `dispatch`.

An artifact's `VERIFICATION_STATUS` is its verification result; deployment is a separate fact recorded in
`CD_ENVIRONMENT_STATE`. `OBSERVED_SHA` is the commit actually deployed in that environment, while
`CHECKED_SHA` is kept separate (e.g. the last commit the reporting tool inspected) so it can never be
mistaken for what is running.

The overview's ahead/behind is a repo-wide commit-graph comparison
(`git rev-list --left-right --count DEPLOYED_SHA...INTEGRATION_HEAD` equivalent via JGit), not a count
of relevant/affected applications. A monorepo target can be behind the integration branch with no
affected changes, or current while another target in the same repository lags behind.

## Authentication and service tokens

- **GitBucket accounts:** normal session, personal access token or basic auth for `/api/*`. Site
  administrators can perform every operation; non-admin users follow normal repository read visibility
  for read endpoints and are rejected from reporting/actions.
- **Repository-scoped service tokens:** send `X-CD-Token: cdp_...`. Tokens are created and revoked by a
  site administrator in **Admin → CD Tokens** (`/admin/cd`). They are bound to one repository and grant
  only their scopes:
  - `report`: artifact registration, verification evidence, environment state and operation reporting;
  - `dispatch`: claiming pending operations via the dispatch claim endpoint.
  Service tokens cannot request/cancel controlled actions or manage tokens. Only a SHA-256 hash is
  stored; the raw token is displayed once at creation. Revoking a token makes it return `401`.
- **Read endpoints** work with a GitBucket reader/session/token (for private repositories) or a service
  token bound to the repository.
- Write requests must send `Content-Type: application/json`; wrong/missing content type returns `415`,
  bodies are limited to 256 KiB (`413`).

## Reporting API (`/api/cd/v1`)

All API paths are under `/api/cd/v1/repos/:owner/:repository`.

### Register an artifact

`POST .../targets/:target/artifacts`

```bash
curl -H "X-CD-Token: $CD_SERVICE_TOKEN" -H 'Content-Type: application/json' \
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

`POST .../targets/:target/verifications`

```bash
curl -H "X-CD-Token: $CD_SERVICE_TOKEN" -H 'Content-Type: application/json' \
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
- Idempotency is scoped to artifact + `verificationId`: replaying identical evidence returns `200` without
  adding a row; the same ID on that artifact with different evidence returns `409`.
- Aggregate verification status is recomputed conservatively per artifact: evidence is grouped by `suite`
  (or `verificationId` when no suite is given), the latest record in each group wins (by completion time,
  falling back to receipt time), then failure dominates, pending comes next, and the artifact is
  `verified` only when every latest suite result is verified. Summary and `verifiedAt` come from evidence
  matching the aggregate result.

### Report observed environment state

`PUT .../targets/:target/environments/:environment/state`

```bash
curl -X PUT -H "X-CD-Token: $CD_SERVICE_TOKEN" -H 'Content-Type: application/json' \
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

`POST .../targets/:target/operations`

```bash
curl -H "X-CD-Token: $CD_SERVICE_TOKEN" -H 'Content-Type: application/json' \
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
- `actor` is set by the server to the authenticated caller (account username or service token identity).
- Idempotency/lifecycle: `operationId` identifies one operation. Repeating it with the same target,
  environment, kind, and artifacts updates its status/timing fields and returns `200`. Reusing it for a
  different operation returns `409`. Once terminal (`succeeded`/`failed`/`canceled`), a different status
  returns `409`. `pending`/`running` operations hold the environment lock; terminal updates release it.

### Controlled actions (site administrators only)

**UI:** on a target detail page, site administrators see one action panel per environment. Select a
verified, retained artifact and click **Promote** or **Rollback**; confirmation is bound to the currently
observed artifact shown on the page. Active operations show a **Cancel** button.

**API:** `POST .../targets/:target/environments/:environment/actions`

```bash
curl -u root:root -H 'Content-Type: application/json' -H 'Idempotency-Key: op-promote-01' \
  -d '{
    "kind": "promote",
    "artifactId": "sha256:4f2c...",
    "expectedCurrentArtifactId": "sha256:old...",
    "confirmed": true,
    "reason": "promote verified candidate"
  }' \
  http://localhost:8080/api/cd/v1/repos/root/smoke/targets/core-be/environments/sandpit/actions
```

- Requires a **site administrator account** (service tokens are rejected `403`).
- `kind`: `deploy` | `promote` | `rollback`. `artifactId` must be registered for the target (`404`),
  `available = true`, and `verificationStatus = verified` (`409` otherwise).
- `expectedCurrentArtifactId` is required (use `null` or `""` when the environment has no reported
  artifact). It must match the environment's observed artifact or the request returns `409` (stale
  confirmation; reload and confirm again). `confirmed` must be `true` (`400` otherwise).
- Idempotency: `operationId` in the body or the `Idempotency-Key` header (they must match if both are
  supplied); if neither is given one is generated. Replaying the same action/operation ID with the same
  kind/artifact/target/environment returns `200` and the existing operation; reusing the ID for a
  different operation returns `409`.
- Serialization: one non-terminal operation per target + environment; another action while one is
  `pending`/`running` returns `409` naming the active operation. Actions persist a `pending` operation
  before returning `201`; the plugin runs no command.
- Cancel: `POST .../targets/:target/operations/:operationId/cancel` (site admin, JSON content type).
  Marks `canceled`, sets `finishedAt`, releases the environment lock; canceling an already canceled
  operation is idempotent (`200`), canceling a finished operation returns `409`.

### Trusted dispatcher claim API

`POST /api/cd/v1/repos/:owner/:repository/dispatch/claim`

Requires a site administrator or a service token with the `dispatch` scope. Optional JSON filters:
`{"target":"core-be","environment":"sandpit"}` (send `{}` or an empty body for any).

```bash
curl -H "X-CD-Token: $CD_SERVICE_TOKEN" -H 'Content-Type: application/json' -d '{}' \
  http://localhost:8080/api/cd/v1/repos/root/smoke/dispatch/claim
```

- Claims the oldest matching `pending` operation atomically: sets it to `running`, records
  `startedAt`, sets `claimedBy` to the token/account identity, and returns `200` with:
  - `operation` (including `operationId`, target/environment, kind, requested/prior artifacts, actor);
  - `target` (including `integrationRef` and `adapter` reference for trusted dispatch resolution);
  - `requestedArtifact` and `priorArtifact` (source SHA, build/verification metadata).
- Returns `204` when no pending operation matches.
- The authenticated dispatcher performs the rollout with its own trusted target-specific tooling, then:
  1. reports the result through `POST .../targets/:target/operations` with the same operation identity
     (`operationId`, environment, kind, requestedArtifactId, priorArtifactId) and final status
     (`succeeded`/`failed`, optional `reason`/`logUrl`) — this releases the environment lock;
  2. reports the observed environment state through `PUT .../environments/:environment/state`, only
     after health verification.

### Read endpoints

- `GET .../targets` — JSON array of targets with their environments.
- `GET .../targets/:target` — target metadata, environment states, artifacts with verification evidence,
  and operations (newest first).

### Helper script

`scripts/cd-report.sh` wraps reporting/read endpoints with `curl` + `jq`. Set `CD_SERVICE_TOKEN` for
`X-CD-Token`, or `CD_TOKEN` for a GitBucket access token, or `CD_USER`/`CD_PASS`:

```bash
export CD_URL=http://localhost:8080 CD_SERVICE_TOKEN=cdp_... CD_REPO=root/smoke CD_TARGET=core-be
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

Run the script without arguments for commands and required/optional environment variables.

## Coexistence with the CI plugin

This is a separate plugin JAR with a distinct identity and routes:

| | CI plugin (1.13.4) | CD plugin (0.3.0) |
|-|--------------------|-------------------|
| Plugin ID | `ci` | `cd` |
| Scala package | `io.github.gitbucket.ci` | `io.github.gitbucket.cd` |
| JAR | `gitbucket-ci-plugin-1.13.4.jar` | `gitbucket-cd-plugin-0.3.0.jar` |
| Tables | `CI_*` | `CD_*` |
| Repository menu | Build (`/build`) | Deployments (`/deployments`) |
| Settings tab | Build (`settings/build`) | Deployments (`settings/deployments`) |
| Admin page | Build (`/admin/build`) | CD Tokens (`/admin/cd`) |
| API prefix | `/api/circleci/v1.1/*`, `/api/v3/*` guards | `/api/cd/v1/*` |

Both can be installed side by side. The CD plugin registers no receive/repository/pull-request hooks and
no controller paths that overlap the CI plugin's routes. Existing CI release triggers and merge guards
are untouched; keep them operating until a future integration explicitly takes ownership of a trigger
and the duplicate path is disabled.

## Compatibility and build

Targets GitBucket **4.48.x** with Scala 2.13.18, sbt 1.12.15 and Java 17 (CI also builds on Java 25),
matching the CI fork.

```bash
sbt test
sbt assembly
# -> target/scala-2.13/gitbucket-cd-plugin-0.3.0.jar
```

Install by copying the JAR into the GitBucket plugins directory (`GITBUCKET_HOME/plugins/`) and
restarting GitBucket. Liquibase migrations run automatically on load. The unit/H2 suite is 52 tests. The container-backed `MigrationSpec` tests (MySQL 8.0/5.7,
PostgreSQL 16/11) require Docker; run `sbt "testOnly * -- -l ExternalDBTest"` to skip them on machines
without Docker. The plugin was smoke-tested against GitBucket 4.48.0 with CI 1.13.4: service-token
creation/use/revocation, reporting, action policy/stale checks, locking, claim, success, failure,
cancellation, web actions and both UI pages.

## Design boundaries

- No arbitrary shell execution from the browser, target configuration, artifact metadata, API payloads
  or action requests. Dispatchers resolve trusted target-specific tooling outside the plugin.
- Controlled actions require site administrators, explicit confirmation and the observed current
  artifact; only immutable, verified, retained artifact IDs can be requested. Rollback changes deployed
  state, not Git history or database schemas.
- Service tokens are repository-scoped, scope-limited, hashed at rest and revocable. Actions/token
  management remain unavailable to service tokens.
- No studio-assistant-specific logic: AKS, ACR, Azure Blob, Cloudflare, Prisma, etc. stay in trusted
  target-specific dispatchers/adapters.
- Unknown, stale and failed states are displayed explicitly; a verified artifact is never conflated with
  a deployment, and failed operations never update observed state.
- Still future: real adapters/dispatchers (including environment-scoped roles/leases and external health
  verification), frontend immutable bundle retention/activation, global dashboard/retention, and layered
  approval policy beyond site-admin confirmation.

## License and attribution

Apache License 2.0 (see `LICENSE`). The project follows the plugin structure and GitBucket integration
patterns of `gitbucket-ci-plugin` (Apache 2.0); see `NOTICE`.
