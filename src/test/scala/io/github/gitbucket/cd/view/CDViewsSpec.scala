package io.github.gitbucket.cd.view

import java.util.Date

import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.util.CDCompare
import org.scalatest.funsuite.AnyFunSuite

class CDViewsSpec extends AnyFunSuite {

  private val now = new Date(1700000000000L)
  private val older = new Date(1699990000000L)

  private def target(key: String = "core-be", integrationRef: String = "staging"): CDTarget =
    CDTarget("root", "repo", key, "Core BE", integrationRef, Some("desc"), 0, older, now)

  private def artifact(
    id: String = "sha256:abc",
    sha: String = "abcdef1234567890",
    status: String = "verified",
    label: Option[String] = Some("v2.0.4"),
    available: Boolean = true,
    createdAt: Date = now
  ): CDArtifact =
    CDArtifact("root", "repo", "core-be", id, sha, label, Some("build-1"), None, status, None, None, available, createdAt, createdAt)

  private def state(
    env: String = "sandpit",
    artifactId: Option[String] = Some("sha256:abc"),
    observedSha: Option[String] = Some("abcdef1234567890"),
    status: String = "current",
    observedAt: Option[Date] = Some(now),
    targetKey: String = "core-be"
  ): CDEnvironmentState =
    CDEnvironmentState("root", "repo", targetKey, env, artifactId, observedSha, status, Some("healthy"), None, None, observedAt, now, None)

  private val unknownCompare: (String, String) => CDCompare.Result = (_, _) => CDCompare.Unknown

  private def run(
    triggerType: String = "push",
    action: String = "deploy",
    buildBranch: String = "staging",
    commitMessage: String = "Deploy new build",
    commitUserName: String = "Alice",
    pullRequestId: Option[Int] = None,
    pullRequestTitle: Option[String] = None,
    pullRequestTargetBranch: Option[String] = None,
    releaseTag: Option[String] = None,
    releaseName: Option[String] = None,
    targetKey: Option[String] = None,
    environmentKey: Option[String] = None,
    reason: Option[String] = None
  ): CDRun =
    CDRun(
      userName = "root",
      repositoryName = "repo",
      runNumber = 7,
      triggerType = triggerType,
      action = action,
      status = "success",
      sourceUserName = "root",
      sourceRepositoryName = "repo",
      buildBranch = buildBranch,
      sha = "abcdef1234567890",
      commitMessage = commitMessage,
      commitUserName = commitUserName,
      commitMailAddress = "alice@example.com",
      commitBeforeSha = None,
      pullRequestId = pullRequestId,
      pullRequestTitle = pullRequestTitle,
      pullRequestTargetBranch = pullRequestTargetBranch,
      releaseTag = releaseTag,
      releaseName = releaseName,
      targetKey = targetKey,
      environmentKey = environmentKey,
      artifactId = None,
      priorArtifactId = None,
      operationId = None,
      actor = "root",
      reason = reason,
      executorType = "file",
      executorValue = "scripts/deploy.sh",
      requiredContexts = Some("gitbucket-ci"),
      postStatus = true,
      queuedTime = now,
      startTime = Some(now),
      endTime = Some(now),
      exitCode = Some(0),
      logOutput = Some("ok")
    )

  test("overview never fabricates state for a target with no reported data") {
    val view = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "live")),
      environments = Seq("sandpit", "live"),
      states = Nil,
      artifactsByTarget = Map("core-be" -> Nil),
      compare = unknownCompare
    )
    assert(view.rows.size == 1)
    val row = view.rows.head
    assert(row.cells.map(_.isKnown) == Seq(false, false))
    assert(row.cells.forall(_.statusLabel == "Unknown"))
    assert(row.latestArtifact.isEmpty)
    assert(row.comparisonLabel == "Unknown")
    assert(row.statusLabel == "Unknown")
    assert(row.statusClass == CDViews.LabelDefault)
  }

  test("overview shows a verified artifact as candidate when no environment reports it deployed") {
    val a = artifact()
    val view = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "live")),
      environments = Seq("sandpit", "live"),
      states = Nil,
      artifactsByTarget = Map("core-be" -> Seq(a)),
      compare = (_, _) => CDCompare.Counts(2, 0, "staging")
    )
    val row = view.rows.head
    assert(row.statusLabel == "Verified candidate available")
    assert(row.statusClass == CDViews.LabelInfo)
    assert(row.cells.forall(!_.isKnown))
    assert(row.latestArtifact.exists(_.label == "v2.0.4"))
    assert(row.comparisonLabel == "2 ahead of staging")
  }

  test("overview shows deployed only in environments with reported state and computes target status") {
    val a = artifact()
    val view = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "live")),
      environments = Seq("sandpit", "live"),
      states = Seq(state(env = "sandpit")),
      artifactsByTarget = Map("core-be" -> Seq(a)),
      compare = (_, _) => CDCompare.Counts(0, 0, "staging")
    )
    val row = view.rows.head
    val sandpit = row.cells.find(_.environment == "sandpit").get
    val live = row.cells.find(_.environment == "live").get
    assert(sandpit.isKnown && sandpit.statusLabel == "Deployed" && sandpit.artifactLabel.contains("v2.0.4"))
    assert(sandpit.shortSha.contains("abcdef1"))
    assert(sandpit.healthLabel.contains("Healthy"))
    assert(sandpit.healthClass.contains(CDViews.LabelSuccess))
    assert(sandpit.verificationLabel.contains("Verified"))
    assert(sandpit.verificationClass.contains(CDViews.LabelSuccess))
    assert(!live.isKnown && live.statusLabel == "Unknown" && live.artifactLabel.isEmpty)
    assert(row.statusLabel == "Latest artifact deployed to sandpit only")
  }

  test("overview marks latest artifact deployed to all environments separately from env drift badges") {
    val a = artifact()
    val view = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "live")),
      environments = Seq("sandpit", "live"),
      states = Seq(state(env = "sandpit"), state(env = "live")),
      artifactsByTarget = Map("core-be" -> Seq(a)),
      compare = (_, _) => CDCompare.Counts(0, 0, "staging")
    )
    assert(view.rows.head.statusLabel == "Latest artifact deployed to all environments")
    assert(view.rows.head.statusClass == CDViews.LabelSuccess)
    assert(view.rows.head.cells.forall(c => c.statusLabel == "Deployed" && c.comparisonClass == CDViews.LabelSuccess))
  }

  test("overview separates deployed state, health, checks and drift versus integration ref") {
    val a = artifact()
    val sandpit = state(env = "sandpit", observedSha = Some("1111111111111111"))
    val production = state(env = "production", observedSha = Some("2222222222222222"))
    val view = CDViews.overview(
      targets = Seq(target(integrationRef = "sandpit")),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "production")),
      environments = Seq("sandpit", "production"),
      states = Seq(sandpit, production),
      artifactsByTarget = Map("core-be" -> Seq(a)),
      compare = (sha, ref) => if (sha == "2222222222222222") CDCompare.Counts(0, 1, ref) else CDCompare.Counts(0, 0, ref)
    )
    val cells = view.rows.head.cells
    val sandpitCell = cells.find(_.environment == "sandpit").get
    val productionCell = cells.find(_.environment == "production").get
    assert(sandpitCell.statusLabel == "Deployed")
    assert(sandpitCell.healthLabel.contains("Healthy"))
    assert(sandpitCell.healthClass.contains(CDViews.LabelSuccess))
    assert(sandpitCell.verificationLabel.contains("Verified"))
    assert(sandpitCell.verificationClass.contains(CDViews.LabelSuccess))
    assert(sandpitCell.comparisonLabel == "Matches sandpit")
    assert(sandpitCell.comparisonClass == CDViews.LabelSuccess)
    assert(productionCell.statusLabel == "Deployed")
    assert(productionCell.comparisonLabel == "1 behind sandpit")
    assert(productionCell.comparisonClass == CDViews.LabelWarning)
    assert(view.rows.head.statusLabel == "Latest artifact deployed to all environments")
  }

  test("overview surfaces failed latest verification and deployment status") {
    val failed = artifact(id = "sha256:bad", status = "failed")
    val failedTarget = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit")),
      environments = Seq("sandpit"),
      states = Nil,
      artifactsByTarget = Map("core-be" -> Seq(failed)),
      compare = unknownCompare
    ).rows.head
    assert(failedTarget.statusLabel == "Latest artifact failed verification")
    assert(failedTarget.statusClass == CDViews.LabelDanger)

    val stateOnly = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit")),
      environments = Seq("sandpit"),
      states = Seq(state(artifactId = None, observedSha = None, status = "failed", observedAt = None)),
      artifactsByTarget = Map("core-be" -> Nil),
      compare = unknownCompare
    ).rows.head
    assert(stateOnly.cells.head.isKnown)
    assert(stateOnly.cells.head.statusLabel == "Failed")
    assert(stateOnly.statusLabel == "Deployment failed")
    assert(stateOnly.comparisonLabel == "Unknown")
  }

  test("overview uses the union of environments and marks environments not configured for a target") {
    val core = target()
    val spotify = CDTarget("root", "repo", "spotify", "Spotify", "staging", None, 1, older, now)
    val view = CDViews.overview(
      targets = Seq(core, spotify),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "live"), "spotify" -> Seq("sandpit")),
      environments = Seq("sandpit", "live"),
      states = Nil,
      artifactsByTarget = Map.empty,
      compare = unknownCompare
    )
    assert(view.environments == Seq("sandpit", "live"))
    val spotifyRow = view.rows.find(_.target.targetKey == "spotify").get
    assert(spotifyRow.cells.find(_.environment == "live").exists(c => !c.configured && c.statusLabel == "Not configured"))
  }

  test("detail lists verification evidence and operations, newest first, with explicit labels") {
    val a = artifact()
    val v1 = CDVerification("root", "repo", "core-be", a.artifactId, "unit", "verified", Some("unit"), Some("42 passed"), Some("job-1"), None, older, Some(older))
    val v2 = CDVerification("root", "repo", "core-be", a.artifactId, "e2e", "failed", Some("e2e"), Some("1 failed"), Some("job-2"), None, now, Some(now))
    val op1 = CDOperation("root", "repo", "op-1", "core-be", "sandpit", "deploy", "succeeded", Some(a.artifactId), None, "root", Some("initial"), None, older, Some(older), Some(older), older)
    val op2 = CDOperation("root", "repo", "op-2", "core-be", "live", "promote", "failed", Some(a.artifactId), None, "root", None, Some("https://log"), now, None, None, now)
    val view = CDViews.detail(
      target = target(),
      targetEnvironments = Seq("sandpit", "live"),
      targetStates = Seq(state(env = "sandpit")),
      artifacts = Seq(a),
      verifications = Seq(v1, v2),
      operations = Seq(op1, op2),
      compare = (_, _) => CDCompare.Counts(0, 1, "staging")
    )
    assert(view.environments.find(_.environment == "sandpit").exists(_.comparisonLabel == "1 behind staging"))
    assert(view.artifacts.size == 1)
    assert(view.artifacts.head.verifications.map(_.id) == Seq("e2e", "unit"))
    assert(view.artifacts.head.verifications.head.statusLabel == "Failed")
    assert(view.artifacts.head.verifications.head.statusClass == CDViews.LabelDanger)
    assert(view.operations.map(_.id) == Seq("op-2", "op-1"))
    assert(view.operations.head.statusLabel == "Failed")
    assert(view.operations.head.logUrl.contains("https://log"))
    assert(view.artifacts.head.available)
    assert(view.artifacts.head.eligibleForAction)
  }

  test("artifacts are only eligible for action when verified and retained, and active operations expose action/build info") {
    val verified = artifact()
    val unverified = artifact(id = "sha256:pending", status = "pending")
    val unavailable = artifact(id = "sha256:gone", available = false)
    val pendingOp = CDOperation("root", "repo", "op-1", "core-be", "sandpit", "promote", "running", Some("sha256:abc"), None, "root", None, None, now, Some(now), None, now, Some(42))
    val canceledOp = pendingOp.copy(operationId = "op-2", status = "canceled", runNumber = None)
    val view = CDViews.detail(
      target = target(),
      targetEnvironments = Seq("sandpit"),
      targetStates = Nil,
      artifacts = Seq(verified, unverified, unavailable),
      verifications = Nil,
      operations = Seq(pendingOp, canceledOp),
      compare = unknownCompare
    )
    assert(view.artifacts.find(_.artifactId == "sha256:abc").exists(_.eligibleForAction))
    assert(!view.artifacts.find(_.artifactId == "sha256:pending").exists(_.eligibleForAction))
    assert(!view.artifacts.find(_.artifactId == "sha256:gone").exists(_.eligibleForAction))
    assert(view.operations.find(_.id == "op-1").exists(op => op.isActive && op.runNumber.contains(42)))
    assert(view.operations.find(_.id == "op-2").exists(op => !op.isActive && op.statusLabel == "Canceled" && op.runNumber.isEmpty))
  }

  test("compact labels make release labels primary and shorten long artifact and operation ids") {
    assert(CDViews.displayArtifactLabel("sha256:abcdef1234567890", Some(" v2.0.5 ")) == "v2.0.5")
    assert(CDViews.displayArtifactLabel("sha256:abcdef1234567890", None) == "artifact abcdef12")
    assert(CDViews.displayArtifactLabel("custom-artifact-id-123456", None) == "artifact custom-artif…")
    assert(CDViews.displayArtifactLabel("", None) == "Unknown artifact")
    assert(CDViews.compactArtifactId("sha256:abcdef1234567890") == "sha256:abcdef12…")
    assert(CDViews.compactArtifactId("sha256:abc") == "sha256:abc")
    assert(CDViews.compactArtifactId("short-id") == "short-id")
    assert(CDViews.compactArtifactId("custom-artifact-id-123456") == "custom-artif…")
    assert(CDViews.compactOperationId("operation-1234567890") == "operatio…")
    assert(CDViews.compactOperationId("op-1") == "op-1")
  }

  test("detail resolves previous/requested/prior artifacts to friendly labels and deployed environments") {
    val oldArtifact = artifact(id = "sha256:1111111111111111", sha = "1111111111111111", label = Some("v2.0.4"))
    val currentArtifact = artifact(id = "sha256:2222222222222222", sha = "2222222222222222", label = Some("v2.0.5"))
    val currentState = CDEnvironmentState(
      "root", "repo", "core-be", "sandpit", Some("sha256:2222222222222222"), Some("2222222222222222"),
      "current", Some("healthy"), Some("sha256:1111111111111111"), None, Some(now), now, None
    )
    val operation = CDOperation(
      "root", "repo", "operation-1234567890", "core-be", "sandpit", "promote", "succeeded",
      Some("sha256:2222222222222222"), Some("sha256:1111111111111111"), "root", Some("promote"),
      None, now, Some(now), Some(now), now, Some(12)
    )
    val view = CDViews.detail(
      target = target(),
      targetEnvironments = Seq("sandpit"),
      targetStates = Seq(currentState),
      artifacts = Seq(oldArtifact, currentArtifact),
      verifications = Nil,
      operations = Seq(operation),
      compare = unknownCompare
    )
    val env = view.environments.head
    assert(env.artifactLabel.contains("v2.0.5"))
    assert(env.compactArtifactId.contains("sha256:22222222…"))
    assert(env.previousArtifactLabel.contains("v2.0.4"))
    assert(env.previousArtifactCompactId.contains("sha256:11111111…"))
    val currentView = view.artifacts.find(_.artifactId == "sha256:2222222222222222").get
    assert(currentView.label == "v2.0.5")
    assert(currentView.compactId == "sha256:22222222…")
    assert(currentView.deployedIn == Seq("sandpit"))
    assert(view.artifacts.find(_.artifactId == "sha256:1111111111111111").exists(_.deployedIn.isEmpty))
    val op = view.operations.head
    assert(op.shortId == "operatio…")
    assert(op.requestedArtifactLabel.contains("v2.0.5"))
    assert(op.requestedArtifactCompactId.contains("sha256:22222222…"))
    assert(op.priorArtifactLabel.contains("v2.0.4"))
    assert(op.priorArtifactCompactId.contains("sha256:11111111…"))
  }

  test("run status labels and classes cover waiting, active and terminal states") {
    assert(CDViews.runStatusLabel("waiting") == "Waiting for checks")
    assert(CDViews.runStatusLabel("queued") == "Queued")
    assert(CDViews.runStatusLabel("running") == "Running")
    assert(CDViews.runStatusLabel("success") == "Success")
    assert(CDViews.runStatusLabel("failure") == "Failure")
    assert(CDViews.runStatusLabel("canceled") == "Canceled")
    assert(CDViews.runStatusClass("success") == CDViews.LabelSuccess)
    assert(CDViews.runStatusClass("failure") == CDViews.LabelDanger)
    assert(CDViews.runStatusClass("running") == CDViews.LabelWarning)
    assert(CDViews.runStatusClass("canceled") == CDViews.LabelDefault)
    assert(CDViews.runStatusBadgeClass("success") == "bg-green")
    assert(CDViews.runStatusBadgeClass("failure") == "bg-red")
    assert(CDViews.runStatusBadgeClass("running") == "bg-yellow")
    assert(CDViews.runStatusBadgeClass("canceled") == "bg-gray")
    assert(CDViews.runTriggerLabel("pull_request_merged") == "Pull Request Merged")
  }

  test("status labels and classes handle unknown and unexpected values conservatively") {
    assert(CDViews.verificationLabel("VERIFIED") == "Verified")
    assert(CDViews.verificationLabel("something") == "Something")
    assert(CDViews.verificationClass("something") == CDViews.LabelDefault)
    assert(CDViews.environmentStatusLabel("current") == "Deployed")
    assert(CDViews.environmentStatusLabel("deployed") == "Deployed")
    assert(CDViews.environmentStatusLabel("rolled_back") == "Rolled back")
    assert(CDViews.environmentStatusClass("current") == CDViews.LabelInfo)
    assert(CDViews.environmentStatusClass("rolled_back") == CDViews.LabelDefault)
    assert(CDViews.healthBadgeClass("healthy") == CDViews.LabelSuccess)
    assert(CDViews.healthBadgeClass("degraded") == CDViews.LabelWarning)
    assert(CDViews.healthBadgeClass("unhealthy") == CDViews.LabelDanger)
    assert(CDViews.healthBadgeClass("other") == CDViews.LabelDefault)
    assert(CDViews.comparisonBadgeClass(CDCompare.Counts(0, 0, "sandpit")) == CDViews.LabelSuccess)
    assert(CDViews.comparisonBadgeClass(CDCompare.Counts(0, 1, "sandpit")) == CDViews.LabelWarning)
    assert(CDViews.comparisonBadgeClass(CDCompare.Counts(2, 0, "sandpit")) == CDViews.LabelInfo)
    assert(CDViews.comparisonBadgeClass(CDCompare.Counts(1, 1, "sandpit")) == CDViews.LabelWarning)
    assert(CDViews.comparisonBadgeClass(CDCompare.Unknown) == CDViews.LabelDefault)
    assert(CDViews.operationStatusLabel("running") == "Running")
    assert(CDViews.operationStatusClass("running") == CDViews.LabelWarning)
    assert(CDViews.humanize("deploy") == "Deploy")
  }

  test("detail only keeps absolute http(s) links for build and operation log anchors") {
    val a = artifact().copy(buildUrl = Some("javascript:alert(1)"))
    val op = CDOperation("root", "repo", "op-1", "core-be", "sandpit", "deploy", "succeeded", Some(a.artifactId), None, "root", None, Some("https://example.com/log"), now, None, None, now)
    val unsafeOp = op.copy(operationId = "op-2", logUrl = Some("javascript:alert(1)"))
    val view = CDViews.detail(
      target = target(),
      targetEnvironments = Seq("sandpit"),
      targetStates = Nil,
      artifacts = Seq(a),
      verifications = Nil,
      operations = Seq(op, unsafeOp),
      compare = unknownCompare
    )
    assert(view.artifacts.head.buildUrl.isEmpty)
    assert(view.operations.find(_.id == "op-1").flatMap(_.logUrl).contains("https://example.com/log"))
    assert(view.operations.find(_.id == "op-2").flatMap(_.logUrl).isEmpty)
  }

  test("icon helpers map states, checks, drift and run statuses to bundled octicons and text colors") {
    assert(CDViews.environmentStatusIcon("Deployed") == "octicon-check")
    assert(CDViews.environmentStatusIcon("Pending") == "octicon-clock")
    assert(CDViews.environmentStatusIcon("Failed") == "octicon-x")
    assert(CDViews.environmentStatusIcon("Rolled back") == "octicon-reply")
    assert(CDViews.environmentStatusIcon("weird") == "octicon-question")
    assert(CDViews.healthIcon("Healthy") == "octicon-heart")
    assert(CDViews.healthIcon("Degraded") == "octicon-alert")
    assert(CDViews.healthIcon("Unhealthy") == "octicon-alert")
    assert(CDViews.verificationIcon("Verified") == "octicon-verified")
    assert(CDViews.verificationIcon("Failed") == "octicon-x")
    assert(CDViews.verificationIcon("Pending") == "octicon-clock")
    assert(CDViews.comparisonIcon("3 behind staging") == "octicon-git-compare")
    assert(CDViews.comparisonIcon("Unknown") == "octicon-question")
    assert(CDViews.operationStatusIcon("Succeeded") == "octicon-check")
    assert(CDViews.operationStatusIcon("Canceled") == "octicon-circle-slash")
    assert(CDViews.runStatusIcon("success") == "octicon-check")
    assert(CDViews.runStatusIcon("failure") == "octicon-x")
    assert(CDViews.runStatusIcon("waiting") == "octicon-clock")
    assert(CDViews.triggerIcon("pull_request") == "octicon-git-pull-request")
    assert(CDViews.triggerIcon("pull_request_merged") == "octicon-git-merge")
    assert(CDViews.triggerIcon("release") == "octicon-tag")
    assert(CDViews.triggerIcon("manual") == "octicon-rocket")
    assert(CDViews.triggerIcon("push") == "octicon-git-commit")
    assert(CDViews.iconTextClass(CDViews.LabelSuccess) == "text-success")
    assert(CDViews.iconTextClass(CDViews.LabelDanger) == "text-danger")
    assert(CDViews.iconTextClass(CDViews.LabelWarning) == "text-warning")
    assert(CDViews.iconTextClass(CDViews.LabelInfo) == "text-info")
    assert(CDViews.iconTextClass(CDViews.LabelDefault) == "text-muted")
    assert(CDViews.statusIconForClass(CDViews.LabelSuccess) == "octicon-check")
    assert(CDViews.statusIconForClass(CDViews.LabelDanger) == "octicon-x")
    assert(CDViews.statusIconForClass(CDViews.LabelDefault) == "octicon-question")
  }

  test("compact target status labels preserve the full meaning as title") {
    assert(CDViews.targetStatusShortLabel("Latest artifact deployed to all environments") == "All environments")
    assert(CDViews.targetStatusShortLabel("Latest artifact deployed to sandpit only") == "Sandpit only")
    assert(CDViews.targetStatusShortLabel("Latest artifact deployed to sandpit, production only") == "Sandpit, Production only")
    assert(CDViews.targetStatusShortLabel("Verified candidate available") == "Verified candidate")
    assert(CDViews.targetStatusShortLabel("Latest artifact failed verification") == "Verification failed")
    assert(CDViews.targetStatusShortLabel("Deployment failed") == "Deployment failed")
    assert(CDViews.targetStatusShortLabel("Unknown") == "Unknown")
    assert(CDViews.targetStatusShortLabel("Custom") == "Custom")
    val view = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit")),
      environments = Seq("sandpit"),
      states = Nil,
      artifactsByTarget = Map("core-be" -> Seq(artifact())),
      compare = unknownCompare
    )
    val row = view.rows.head
    assert(row.statusLabel == "Verified candidate available")
    assert(row.shortStatusLabel == "Verified candidate")
    assert(row.statusDetail.contains("Not reported in any environment"))
    assert(row.statusTitle == "Verified candidate available — Not reported in any environment")
  }

  test("overview rollout wording distinguishes older deployed environments from unreported ones") {
    val current = artifact(id = "sha256:current", label = Some("v2.0.5"))
    val old = artifact(id = "sha256:old", sha = "1111111111111111", label = Some("v2.0.2"), createdAt = older)
    val olderProduction = state(env = "production", artifactId = Some("sha256:old"), observedSha = Some("1111111111111111"))

    val partial = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "production")),
      environments = Seq("sandpit", "production"),
      states = Seq(state(env = "sandpit", artifactId = Some("sha256:current"), observedSha = Some("abcdef1234567890")), olderProduction),
      artifactsByTarget = Map("core-be" -> Seq(old, current)),
      compare = unknownCompare
    ).rows.head
    assert(partial.statusLabel == "Latest artifact deployed to sandpit only")
    assert(partial.shortStatusLabel == "Sandpit only")
    assert(partial.statusClass == CDViews.LabelInfo)
    assert(partial.statusDetail.contains("Production on v2.0.2"))
    assert(partial.statusTitle == "Latest artifact deployed to sandpit only — Production on v2.0.2")

    val coreFe = target(key = "core-fe")
    val unreported = CDViews.overview(
      targets = Seq(coreFe),
      environmentsByTarget = Map("core-fe" -> Seq("sandpit", "production")),
      environments = Seq("sandpit", "production"),
      states = Seq(state(
        targetKey = "core-fe",
        env = "sandpit",
        artifactId = Some("sha256:current"),
        observedSha = Some("abcdef1234567890"),
        status = "deployed"
      )),
      artifactsByTarget = Map("core-fe" -> Seq(current)),
      compare = unknownCompare
    ).rows.head
    assert(unreported.statusLabel == "Latest artifact deployed to sandpit only")
    assert(unreported.statusClass == CDViews.LabelInfo)
    assert(unreported.statusDetail.contains("Production not reported"))

    val allDeployed = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "production")),
      environments = Seq("sandpit", "production"),
      states = Seq(
        state(env = "sandpit", artifactId = Some("sha256:current"), observedSha = Some("abcdef1234567890")),
        state(env = "production", artifactId = Some("sha256:current"), observedSha = Some("abcdef1234567890"))
      ),
      artifactsByTarget = Map("core-be" -> Seq(current)),
      compare = unknownCompare
    ).rows.head
    assert(allDeployed.statusLabel == "Latest artifact deployed to all environments")
    assert(allDeployed.shortStatusLabel == "All environments")
    assert(allDeployed.statusClass == CDViews.LabelSuccess)
    assert(allDeployed.statusDetail.isEmpty)

    val failedProduction = state(
      env = "production",
      artifactId = Some("sha256:old"),
      observedSha = Some("1111111111111111"),
      status = "failed"
    )
    val failed = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "production")),
      environments = Seq("sandpit", "production"),
      states = Seq(
        state(env = "sandpit", artifactId = Some("sha256:current"), observedSha = Some("abcdef1234567890")),
        failedProduction
      ),
      artifactsByTarget = Map("core-be" -> Seq(old, current)),
      compare = unknownCompare
    ).rows.head
    assert(failed.statusDetail.contains("Production failed"))

    val candidate = CDViews.overview(
      targets = Seq(target()),
      environmentsByTarget = Map("core-be" -> Seq("sandpit", "production")),
      environments = Seq("sandpit", "production"),
      states = Nil,
      artifactsByTarget = Map("core-be" -> Seq(current)),
      compare = unknownCompare
    ).rows.head
    assert(candidate.statusDetail.contains("Not reported in any environment"))
  }

  test("detail scopes environment state to the requested target only") {
    val ownArtifact = artifact(id = "sha256:own", label = Some("fe-v1")).copy(targetKey = "core-fe")
    val foreignSandpit = state(
      targetKey = "core-be",
      env = "sandpit",
      artifactId = Some("sha256:foreign"),
      observedSha = Some("2222222222222222"),
      status = "deployed"
    )
    val foreignProduction = state(
      targetKey = "core-be",
      env = "production",
      artifactId = Some("sha256:foreign"),
      observedSha = Some("2222222222222222"),
      status = "deployed"
    )
    val ownSandpit = state(
      targetKey = "core-fe",
      env = "sandpit",
      artifactId = Some("sha256:own"),
      observedSha = Some("abcdef1234567890"),
      status = "deployed"
    )
    val view = CDViews.detail(
      target = target(key = "core-fe", integrationRef = "sandpit"),
      targetEnvironments = Seq("sandpit", "production"),
      targetStates = Seq(foreignSandpit, foreignProduction, ownSandpit),
      artifacts = Seq(ownArtifact),
      verifications = Nil,
      operations = Nil,
      compare = unknownCompare
    )
    val sandpit = view.environments.find(_.environment == "sandpit").get
    val production = view.environments.find(_.environment == "production").get
    assert(sandpit.artifactId.contains("sha256:own"))
    assert(sandpit.statusLabel == "Deployed")
    assert(sandpit.verificationLabel.contains("Verified"))
    assert(!production.isKnown)
    assert(production.statusLabel == "Unknown")
    assert(production.artifactId.isEmpty)
    assert(production.artifactLabel.isEmpty)
    assert(view.artifacts.head.deployedIn == Seq("sandpit"))
  }

  test("run helpers derive commit subject, truncated summaries and human event context") {
    assert(CDViews.commitSubject(run(commitMessage = "\n  Fix login flow  \n\nMore detail")) == "Fix login flow")
    assert(CDViews.commitSubject(run(commitMessage = "  ")) == "")
    assert(CDViews.truncate("1234567890", 6) == "12345…")
    assert(CDViews.truncate("short", 10) == "short")
    assert(CDViews.runEventSummary(run(triggerType = "push")) == "staging: Deploy new build")
    assert(CDViews.runEventSummary(run(
      triggerType = "pull_request_merged",
      pullRequestId = Some(12),
      pullRequestTitle = Some("Fix login flow"),
      pullRequestTargetBranch = Some("staging")
    )) == "PR #12 \"Fix login flow\" → staging")
    assert(CDViews.runEventSummary(run(triggerType = "release", releaseTag = Some("core-fe/v1.2.3"), releaseName = Some("FE release"))) ==
      "Release core-fe/v1.2.3 — FE release")
    assert(CDViews.runEventSummary(run(
      triggerType = "manual",
      action = "promote",
      targetKey = Some("core-fe"),
      environmentKey = Some("production"),
      reason = Some("promote verified candidate")
    )) == "Promote core-fe → production — promote verified candidate")
    assert(CDViews.isoInstant(now) == "2023-11-14T22:13:20Z")
  }
}
