package io.github.gitbucket.cd.service

import java.util.Date

import gitbucket.core.model.CommitState
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, CommitStatusService, RepositoryService, SystemSettingsService}
import io.github.gitbucket.cd.model.{CDConfig, CDRun}
import io.github.gitbucket.cd.util.CDStatus

trait CDRunTriggerService { self: CDService with AccountService with RepositoryService with CommitStatusService with SystemSettingsService with CDRunControl =>

  /**
   * Creates a CD run row (and commit status for hook-triggered runs), and queues it immediately
   * unless it must wait for required commit status contexts.
   */
  def triggerCDRun(
    config: CDConfig,
    triggerType: String,
    action: String,
    sourceUserName: String,
    sourceRepositoryName: String,
    buildBranch: String,
    sha: String,
    commitMessage: String,
    commitUserName: String,
    commitMailAddress: String,
    commitBeforeSha: Option[String],
    actor: String,
    pullRequestId: Option[Int] = None,
    pullRequestTitle: Option[String] = None,
    pullRequestTargetBranch: Option[String] = None,
    releaseTag: Option[String] = None,
    releaseName: Option[String] = None,
    targetKey: Option[String] = None,
    environmentKey: Option[String] = None,
    artifactId: Option[String] = None,
    priorArtifactId: Option[String] = None,
    operationId: Option[String] = None,
    reason: Option[String] = None,
    postStatus: Boolean = true,
    gateOnContexts: Boolean = true
  )(implicit s: Session): CDRun = {
    val now = new Date()
    val requiredContexts =
      if (postStatus && gateOnContexts) config.requiredContextsSeq.filter(_.nonEmpty)
      else Nil
    val waiting = postStatus && requiredContexts.nonEmpty
    val runNumber = CDRunNumberGenerator.next(config.userName, config.repositoryName)
    val run = CDRun(
      userName = config.userName,
      repositoryName = config.repositoryName,
      runNumber = runNumber,
      triggerType = triggerType,
      action = action,
      status = if (waiting) CDStatus.RunWaiting else CDStatus.RunQueued,
      sourceUserName = sourceUserName,
      sourceRepositoryName = sourceRepositoryName,
      buildBranch = buildBranch,
      sha = sha,
      commitMessage = commitMessage,
      commitUserName = commitUserName,
      commitMailAddress = commitMailAddress,
      commitBeforeSha = commitBeforeSha,
      pullRequestId = pullRequestId,
      pullRequestTitle = pullRequestTitle,
      pullRequestTargetBranch = pullRequestTargetBranch,
      releaseTag = releaseTag,
      releaseName = releaseName,
      targetKey = targetKey,
      environmentKey = environmentKey,
      artifactId = artifactId,
      priorArtifactId = priorArtifactId,
      operationId = operationId,
      actor = actor,
      reason = reason,
      executorType = config.executorType,
      executorValue = config.executorValue,
      requiredContexts = if (postStatus) Some(requiredContexts.mkString(",")) else None,
      postStatus = postStatus,
      queuedTime = now,
      startTime = None,
      endTime = None,
      exitCode = None,
      logOutput = None
    )
    saveCDRun(run)
    if (postStatus) {
      updateCDRunCommitStatus(
        run,
        CommitState.PENDING,
        Some(if (waiting) s"Waiting for required status checks: ${requiredContexts.mkString(", ")}" else "Deployment queued")
      )
    }
    if (!waiting) {
      CDRunManager.submit(run, currentBaseUrl)
    }
    run
  }
}
