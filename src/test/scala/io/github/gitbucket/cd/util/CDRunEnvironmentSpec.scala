package io.github.gitbucket.cd.util

import java.io.File
import java.util.Date

import io.github.gitbucket.cd.model.{CDRun, CDRunDetail}
import org.scalatest.funsuite.AnyFunSuite

class CDRunEnvironmentSpec extends AnyFunSuite {

  private val date = new Date(1000L)

  private def run(
    triggerType: String = CDStatus.TriggerPush,
    action: String = CDStatus.Deploy,
    pullRequestId: Option[Int] = None,
    releaseTag: Option[String] = None,
    targetKey: Option[String] = None,
    environmentKey: Option[String] = None,
    artifactId: Option[String] = None,
    priorArtifactId: Option[String] = None,
    operationId: Option[String] = None,
    reason: Option[String] = None,
    retryOfRunNumber: Option[Int] = None
  ): CDRun = CDRun(
    userName = "root",
    repositoryName = "smoke",
    runNumber = 7,
    triggerType = triggerType,
    action = action,
    status = CDStatus.RunRunning,
    sourceUserName = "root",
    sourceRepositoryName = "smoke",
    buildBranch = "staging",
    sha = "abcdef1234567890",
    commitMessage = "commit message",
    commitUserName = "Test",
    commitMailAddress = "test@example.com",
    commitBeforeSha = Some("1234567abcdef"),
    pullRequestId = pullRequestId,
    pullRequestTitle = pullRequestId.map(_ => "PR title"),
    pullRequestTargetBranch = pullRequestId.map(_ => "staging"),
    releaseTag = releaseTag,
    releaseName = releaseTag.map(_ => "Release name"),
    targetKey = targetKey,
    environmentKey = environmentKey,
    artifactId = artifactId,
    priorArtifactId = priorArtifactId,
    operationId = operationId,
    actor = "root",
    reason = reason,
    executorType = "file",
    executorValue = "scripts/deploy.sh",
    requiredContexts = Some("gitbucket-ci"),
    postStatus = true,
    queuedTime = date,
    startTime = Some(date),
    endTime = None,
    exitCode = None,
    logOutput = None,
    retryOfRunNumber = retryOfRunNumber
  )

  test("CD_* environment mirrors run, commit, branch and reporting context") {
    val env = CDRunEnvironment.build(
      run(),
      new File("/tmp/run"),
      new File("/tmp/run/workspace"),
      "http://localhost:8080/",
      "cdp_report",
      artifactSha = None
    )
    assert(env("CD") == "true")
    assert(env("CD_BUILD_DIR") == "/tmp/run")
    assert(env("CD_WORKSPACE") == "/tmp/run/workspace")
    assert(env("CD_RUN_NUMBER") == "7")
    assert(env("CD_TRIGGER") == "push")
    assert(env("CD_ACTION") == "deploy")
    assert(env("CD_REPO_SLUG") == "root/smoke")
    assert(env("CD_SERVER_URL") == "http://localhost:8080")
    assert(env("CD_API_URL") == "http://localhost:8080")
    assert(env("CD_REPORT_TOKEN") == "cdp_report")
    assert(env("CD_BRANCH") == "staging")
    assert(env("CD_COMMIT_ID") == "abcdef1234567890")
    assert(env("CD_COMMIT_SHORT_SHA") == "abcdef1")
    assert(env("CD_COMMIT_BEFORE_SHA") == "1234567abcdef")
    assert(env("CD_COMMIT_MESSAGE") == "commit message")
    assert(env("CD_COMMIT_AUTHOR") == "Test")
    assert(env("CD_COMMIT_AUTHOR_EMAIL") == "test@example.com")
    assert(env("CD_PULL_REQUEST") == "false")
    assert(env("CD_RELEASE_TAG") == "")
    assert(env("CD_SOURCE_SHA") == "abcdef1234567890")
    assert(env("CD_ARTIFACT_SHA") == "")
    assert(env("CD_TARGET") == "")
  }

  test("pull request, release and manual action context is exposed") {
    val prEnv = CDRunEnvironment.build(
      run(pullRequestId = Some(4)),
      new File("/tmp/run"),
      new File("/tmp/run/workspace"),
      "http://localhost:8080",
      "token",
      artifactSha = None
    )
    assert(prEnv("CD_PULL_REQUEST") == "4")
    assert(prEnv("CD_PULL_REQUEST_SLUG") == "root/smoke")
    assert(prEnv("CD_PULL_REQUEST_TITLE") == "PR title")
    assert(prEnv("CD_PULL_REQUEST_TARGET_BRANCH") == "staging")

    val releaseEnv = CDRunEnvironment.build(
      run(triggerType = CDStatus.TriggerRelease, releaseTag = Some("v1.2.3")),
      new File("/tmp/run"),
      new File("/tmp/run/workspace"),
      "http://localhost:8080",
      "token",
      artifactSha = None
    )
    assert(releaseEnv("CD_TRIGGER") == "release")
    assert(releaseEnv("CD_RELEASE_TAG") == "v1.2.3")
    assert(releaseEnv("CD_RELEASE_NAME") == "Release name")

    val manualEnv = CDRunEnvironment.build(
      run(
        triggerType = CDStatus.TriggerManual,
        action = CDStatus.Rollback,
        targetKey = Some("core-be"),
        environmentKey = Some("sandpit"),
        artifactId = Some("sha256:old"),
        priorArtifactId = Some("sha256:new"),
        operationId = Some("op-1"),
        reason = Some("bad release")
      ),
      new File("/tmp/run"),
      new File("/tmp/run/workspace"),
      "http://localhost:8080",
      "token",
      artifactSha = Some("1234abcd")
    )
    assert(manualEnv("CD_TRIGGER") == "manual")
    assert(manualEnv("CD_ACTION") == "rollback")
    assert(manualEnv("CD_TARGET") == "core-be")
    assert(manualEnv("CD_ENVIRONMENT") == "sandpit")
    assert(manualEnv("CD_ARTIFACT_ID") == "sha256:old")
    assert(manualEnv("CD_PRIOR_ARTIFACT_ID") == "sha256:new")
    assert(manualEnv("CD_OPERATION_ID") == "op-1")
    assert(manualEnv("CD_REASON") == "bad release")
    assert(manualEnv("CD_SOURCE_SHA") == "1234abcd")
    assert(manualEnv("CD_ARTIFACT_SHA") == "1234abcd")
  }

  test("CDRun split and join round-trip all fields") {
    val original = run(
      triggerType = CDStatus.TriggerManual,
      action = CDStatus.Promote,
      targetKey = Some("core-be"),
      environmentKey = Some("sandpit"),
      artifactId = Some("sha256:a"),
      priorArtifactId = Some("sha256:b"),
      operationId = Some("op-9"),
      reason = Some("reason"),
      retryOfRunNumber = Some(5)
    ).copy(logOutput = Some("log text"), exitCode = Some(0), endTime = Some(date), postStatus = false)
    val (core, detail) = CDRun.split(original)
    assert(core.status == original.status)
    assert(detail.executorValue == original.executorValue)
    assert(detail.retryOfRunNumber.contains(5))
    assert(CDRun.join(core, detail) == original)
  }
}
