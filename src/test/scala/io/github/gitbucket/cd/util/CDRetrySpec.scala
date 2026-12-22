package io.github.gitbucket.cd.util

import java.util.Date

import io.github.gitbucket.cd.model.{CDConfig, CDRun}
import org.scalatest.funsuite.AnyFunSuite

class CDRetrySpec extends AnyFunSuite {

  private val date = new Date(1000L)

  private def config(runForkPullRequests: Boolean = false): CDConfig =
    CDConfig(
      userName = "root",
      repositoryName = "smoke",
      executorType = "file",
      executorValue = "scripts/deploy.sh",
      runForkPullRequests = runForkPullRequests,
      skipBranchPushes = false,
      runOnReleases = true,
      restrictManualToAdmins = true,
      requiredContexts = "gitbucket-ci",
      createdAt = date,
      updatedAt = date
    )

  private def run(
    status: String = CDStatus.RunFailure,
    triggerType: String = CDStatus.TriggerPullRequest,
    sourceUserName: String = "root",
    pullRequestId: Option[Int] = Some(1)
  ): CDRun =
    CDRun(
      userName = "root",
      repositoryName = "smoke",
      runNumber = 6,
      triggerType = triggerType,
      action = CDStatus.Deploy,
      status = status,
      sourceUserName = sourceUserName,
      sourceRepositoryName = "smoke",
      buildBranch = "feature",
      sha = "90cef9b1234567890",
      commitMessage = "commit",
      commitUserName = "Test",
      commitMailAddress = "test@example.com",
      commitBeforeSha = None,
      pullRequestId = pullRequestId,
      pullRequestTitle = pullRequestId.map(_ => "PR"),
      pullRequestTargetBranch = pullRequestId.map(_ => "staging"),
      releaseTag = None,
      releaseName = None,
      targetKey = None,
      environmentKey = None,
      artifactId = None,
      priorArtifactId = None,
      operationId = None,
      actor = "root",
      reason = None,
      executorType = "file",
      executorValue = "scripts/deploy.sh",
      requiredContexts = Some("gitbucket-ci"),
      postStatus = true,
      queuedTime = date,
      startTime = None,
      endTime = Some(date),
      exitCode = Some(1),
      logOutput = Some("")
    )

  test("isRetryable allows failed automated runs but not manual or non-failed runs") {
    assert(CDRetry.isRetryable(run(triggerType = CDStatus.TriggerPush)))
    assert(CDRetry.isRetryable(run(triggerType = CDStatus.TriggerRelease)))
    assert(CDRetry.isRetryable(run()))
    assert(!CDRetry.isRetryable(run(triggerType = CDStatus.TriggerManual)))
    assert(!CDRetry.isRetryable(run(status = CDStatus.RunSuccess)))
    assert(!CDRetry.isRetryable(run(status = CDStatus.RunRunning)))
    assert(!CDRetry.isRetryable(run(status = CDStatus.RunCanceled)))
  }

  test("validate retries eligible automated runs with the current config") {
    val cfg = config()
    assert(CDRetry.validate(run(), Some(cfg)) == Right(cfg))
    assert(CDRetry.validate(run(triggerType = CDStatus.TriggerPush, pullRequestId = None), Some(cfg)) == Right(cfg))
    assert(CDRetry.validate(run(triggerType = CDStatus.TriggerRelease, pullRequestId = None), Some(cfg)) == Right(cfg))
  }

  test("validate rejects manual runs and directs them to the target page") {
    val result = CDRetry.validate(run(triggerType = CDStatus.TriggerManual, pullRequestId = None), Some(config()))
    assert(result.left.exists(_.contains("Promote or Rollback")))
  }

  test("validate rejects non-failed runs and missing CD configuration") {
    assert(CDRetry.validate(run(status = CDStatus.RunSuccess), Some(config())).left.exists(_.contains("not failed")))
    assert(CDRetry.validate(run(), None).left.exists(_.contains("not configured")))
  }

  test("validate respects the fork pull request switch") {
    val forkRun = run(sourceUserName = "fork-user", pullRequestId = Some(2))
    assert(CDRetry.validate(forkRun, Some(config(runForkPullRequests = false))).left.exists(_.contains("fork pull request")))
    assert(CDRetry.validate(forkRun, Some(config(runForkPullRequests = true))).isRight)
  }
}
