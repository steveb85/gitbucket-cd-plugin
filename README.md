gitbucket-cd-plugin
===================

A separate GitBucket plugin that adds a **Deployments** view to repositories: configured deployable
targets and environments, the artifacts/versions that exist for each target, the reported state of each
environment, and read-only deployment history.

It is designed as a companion to [gitbucket-ci-plugin](https://github.com/takezoe/gitbucket-ci-plugin),
not a replacement for it or a second CI engine. GitBucket remains source control; the CI plugin keeps
building and running checks; trusted deployment tooling performs rollouts. This plugin is where the
deployment picture is made visible and, in later phases, where promotion/rollback can be authorized.

> **Status:** early Phase 0 + read-only MVP scaffold (`0.1.0`).
> The Deployments UI and target configuration are implemented. Reporting ingestion (HTTP API),
> promotion and rollback actions, and Studio Assistant adapters are not implemented yet.
> Nothing here deploys or runs commands.

## What is implemented (0.1.0)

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
- **Read-only throughout:** there are no run, deploy, promote or rollback routes in this version.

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

Adapters should report these values. Anything else is shown conservatively (usually as a default/unknown
badge) rather than inferred as success.

- **Artifact verification status:** `verified`, `failed`, `pending`, `unknown`.
- **Environment state status:** `current`, `deployed`, `pending`, `failed`, `rolled_back`, `unknown`.
- **Operation kind:** `deploy`, `promote`, `rollback`.
- **Operation status:** `pending`, `running`, `succeeded`, `failed`, `unknown`.

An artifact's `VERIFICATION_STATUS` is its verification result; deployment is a separate fact recorded in
`CD_ENVIRONMENT_STATE`. `OBSERVED_SHA` is the commit actually deployed in that environment, while
`CHECKED_SHA` is kept separate (e.g. the last commit the reporting tool inspected) so it can never be
mistaken for what is running.

The overview's ahead/behind is a repo-wide commit-graph comparison
(`git rev-list --left-right --count DEPLOYED_SHA...INTEGRATION_HEAD` equivalent via JGit), not a count
of relevant/affected applications. A monorepo target can be behind the integration branch with no
affected changes, or current while another target in the same repository lags behind.

## Coexistence with the CI plugin

This is a separate plugin JAR with a distinct identity and routes:

| | CI plugin (1.13.4) | CD plugin (0.1.0) |
|-|--------------------|-------------------|
| Plugin ID | `ci` | `cd` |
| Scala package | `io.github.gitbucket.ci` | `io.github.gitbucket.cd` |
| JAR | `gitbucket-ci-plugin-1.13.4.jar` | `gitbucket-cd-plugin-0.1.0.jar` |
| Tables | `CI_*` | `CD_*` |
| Repository menu | Build (`/build`) | Deployments (`/deployments`) |
| Settings tab | Build (`settings/build`) | Deployments (`settings/deployments`) |
| API prefix | `/api/circleci/v1.1/*`, `/api/v3/*` guards | none yet (reserved `/api/cd/*`) |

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
# -> target/scala-2.13/gitbucket-cd-plugin-0.1.0.jar
```

Install by copying the JAR into the GitBucket plugins directory (`GITBUCKET_HOME/plugins/`) and
restarting GitBucket. The Liquibase migration runs automatically on load. The container-backed
`MigrationSpec` tests (MySQL 8.0/5.7, PostgreSQL 16/11) require Docker; run
`sbt "testOnly * -- -l ExternalDBTest"` to skip them on machines without Docker.

## Design boundaries

- No arbitrary shell execution from the browser, target configuration or artifact metadata.
- No deployment actions in this version; the UI is read-only.
- No studio-assistant-specific logic: AKS, ACR, Azure Blob, Cloudflare, Prisma, etc. stay in trusted
  target-specific adapters/scripts.
- Unknown, stale and failed states are displayed explicitly; a verified artifact is never conflated with
  a deployment.
- A future write phase should require site-administrator identity server-side on UI and API, persist
  operations before execution, use idempotency keys and per-target/environment serialization, and only
  update observed state after verification.

## License and attribution

Apache License 2.0 (see `LICENSE`). The project follows the plugin structure and GitBucket integration
patterns of `gitbucket-ci-plugin` (Apache 2.0); see `NOTICE`.
