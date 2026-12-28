package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDRunComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDRuns = TableQuery[CDRuns]
  lazy val CDRunDetails = TableQuery[CDRunDetails]
  lazy val CDRunDetailSummaries = TableQuery[CDRunDetailSummaries]

  class CDRuns(tag: Tag) extends Table[CDRunCore](tag, "CD_RUN") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val runNumber = column[Int]("RUN_NUMBER", O PrimaryKey)
    val triggerType = column[String]("TRIGGER_TYPE")
    val action = column[String]("ACTION")
    val status = column[String]("STATUS")
    val sourceUserName = column[String]("SOURCE_USER_NAME")
    val sourceRepositoryName = column[String]("SOURCE_REPOSITORY_NAME")
    val buildBranch = column[String]("BUILD_BRANCH")
    val sha = column[String]("SHA")
    val commitMessage = column[String]("COMMIT_MESSAGE")
    val commitUserName = column[String]("COMMIT_USER_NAME")
    val commitMailAddress = column[String]("COMMIT_MAIL_ADDRESS")
    val commitBeforeSha = column[String]("COMMIT_BEFORE_SHA")
    val pullRequestId = column[Int]("PULL_REQUEST_ID")
    val releaseTag = column[String]("RELEASE_TAG")
    val targetKey = column[String]("TARGET_KEY")
    val environmentKey = column[String]("ENVIRONMENT_KEY")
    val artifactId = column[String]("ARTIFACT_ID")
    val priorArtifactId = column[String]("PRIOR_ARTIFACT_ID")
    val operationId = column[String]("OPERATION_ID")
    val actor = column[String]("ACTOR")
    def * = (
      userName,
      repositoryName,
      runNumber,
      triggerType,
      action,
      status,
      sourceUserName,
      sourceRepositoryName,
      buildBranch,
      sha,
      commitMessage,
      commitUserName,
      commitMailAddress,
      commitBeforeSha.?,
      pullRequestId.?,
      releaseTag.?,
      targetKey.?,
      environmentKey.?,
      artifactId.?,
      priorArtifactId.?,
      operationId.?,
      actor
    ) <> ((CDRunCore.apply _).tupled, CDRunCore.unapply)
  }

  /** Same CD_RUN_DETAIL table without LOG_OUTPUT, for lightweight deployment-log list reads. */
  class CDRunDetailSummaries(tag: Tag) extends Table[CDRunDetailSummary](tag, "CD_RUN_DETAIL") {
    val userName = column[String]("USER_NAME")
    val repositoryName = column[String]("REPOSITORY_NAME")
    val runNumber = column[Int]("RUN_NUMBER")
    val pullRequestTitle = column[String]("PULL_REQUEST_TITLE")
    val pullRequestTargetBranch = column[String]("PULL_REQUEST_TARGET_BRANCH")
    val releaseName = column[String]("RELEASE_NAME")
    val reason = column[String]("REASON")
    val queuedTime = column[java.util.Date]("QUEUED_TIME")
    val startTime = column[java.util.Date]("START_TIME")
    val endTime = column[java.util.Date]("END_TIME")
    val retryOfRunNumber = column[Int]("RETRY_OF_RUN_NUMBER")
    def * = (
      userName,
      repositoryName,
      runNumber,
      pullRequestTitle.?,
      pullRequestTargetBranch.?,
      releaseName.?,
      reason.?,
      queuedTime,
      startTime.?,
      endTime.?,
      retryOfRunNumber.?
    ) <> ((CDRunDetailSummary.apply _).tupled, CDRunDetailSummary.unapply)
  }

  class CDRunDetails(tag: Tag) extends Table[CDRunDetail](tag, "CD_RUN_DETAIL") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val runNumber = column[Int]("RUN_NUMBER", O PrimaryKey)
    val pullRequestTitle = column[String]("PULL_REQUEST_TITLE")
    val pullRequestTargetBranch = column[String]("PULL_REQUEST_TARGET_BRANCH")
    val releaseName = column[String]("RELEASE_NAME")
    val reason = column[String]("REASON")
    val executorType = column[String]("EXECUTOR_TYPE")
    val executorValue = column[String]("EXECUTOR_VALUE")
    val requiredContexts = column[String]("REQUIRED_CONTEXTS")
    val postStatus = column[Boolean]("POST_STATUS")
    val queuedTime = column[java.util.Date]("QUEUED_TIME")
    val startTime = column[java.util.Date]("START_TIME")
    val endTime = column[java.util.Date]("END_TIME")
    val exitCode = column[Int]("EXIT_CODE")
    val logOutput = column[String]("LOG_OUTPUT")
    val retryOfRunNumber = column[Int]("RETRY_OF_RUN_NUMBER")
    def * = (
      userName,
      repositoryName,
      runNumber,
      pullRequestTitle.?,
      pullRequestTargetBranch.?,
      releaseName.?,
      reason.?,
      executorType,
      executorValue,
      requiredContexts.?,
      postStatus,
      queuedTime,
      startTime.?,
      endTime.?,
      exitCode.?,
      logOutput.?,
      retryOfRunNumber.?
    ) <> ((CDRunDetail.apply _).tupled, CDRunDetail.unapply)
  }
}

case class CDRunDetailSummary(
  userName: String,
  repositoryName: String,
  runNumber: Int,
  pullRequestTitle: Option[String],
  pullRequestTargetBranch: Option[String],
  releaseName: Option[String],
  reason: Option[String],
  queuedTime: java.util.Date,
  startTime: Option[java.util.Date],
  endTime: Option[java.util.Date],
  retryOfRunNumber: Option[Int]
)

case class CDRunCore(
  userName: String,
  repositoryName: String,
  runNumber: Int,
  triggerType: String,
  action: String,
  status: String,
  sourceUserName: String,
  sourceRepositoryName: String,
  buildBranch: String,
  sha: String,
  commitMessage: String,
  commitUserName: String,
  commitMailAddress: String,
  commitBeforeSha: Option[String],
  pullRequestId: Option[Int],
  releaseTag: Option[String],
  targetKey: Option[String],
  environmentKey: Option[String],
  artifactId: Option[String],
  priorArtifactId: Option[String],
  operationId: Option[String],
  actor: String
)

case class CDRunDetail(
  userName: String,
  repositoryName: String,
  runNumber: Int,
  pullRequestTitle: Option[String],
  pullRequestTargetBranch: Option[String],
  releaseName: Option[String],
  reason: Option[String],
  executorType: String,
  executorValue: String,
  requiredContexts: Option[String],
  postStatus: Boolean,
  queuedTime: java.util.Date,
  startTime: Option[java.util.Date],
  endTime: Option[java.util.Date],
  exitCode: Option[Int],
  logOutput: Option[String],
  retryOfRunNumber: Option[Int]
)

case class CDRun(
  userName: String,
  repositoryName: String,
  runNumber: Int,
  triggerType: String,
  action: String,
  status: String,
  sourceUserName: String,
  sourceRepositoryName: String,
  buildBranch: String,
  sha: String,
  commitMessage: String,
  commitUserName: String,
  commitMailAddress: String,
  commitBeforeSha: Option[String],
  pullRequestId: Option[Int],
  pullRequestTitle: Option[String],
  pullRequestTargetBranch: Option[String],
  releaseTag: Option[String],
  releaseName: Option[String],
  targetKey: Option[String],
  environmentKey: Option[String],
  artifactId: Option[String],
  priorArtifactId: Option[String],
  operationId: Option[String],
  actor: String,
  reason: Option[String],
  executorType: String,
  executorValue: String,
  requiredContexts: Option[String],
  postStatus: Boolean,
  queuedTime: java.util.Date,
  startTime: Option[java.util.Date],
  endTime: Option[java.util.Date],
  exitCode: Option[Int],
  logOutput: Option[String],
  retryOfRunNumber: Option[Int] = None
)

object CDRun {
  def split(run: CDRun): (CDRunCore, CDRunDetail) = {
    val core = CDRunCore(
      run.userName, run.repositoryName, run.runNumber, run.triggerType, run.action, run.status,
      run.sourceUserName, run.sourceRepositoryName, run.buildBranch, run.sha,
      run.commitMessage, run.commitUserName, run.commitMailAddress, run.commitBeforeSha,
      run.pullRequestId, run.releaseTag, run.targetKey, run.environmentKey, run.artifactId,
      run.priorArtifactId, run.operationId, run.actor
    )
    val detail = CDRunDetail(
      run.userName, run.repositoryName, run.runNumber, run.pullRequestTitle, run.pullRequestTargetBranch,
      run.releaseName, run.reason, run.executorType, run.executorValue, run.requiredContexts,
      run.postStatus, run.queuedTime, run.startTime, run.endTime, run.exitCode, run.logOutput,
      run.retryOfRunNumber
    )
    (core, detail)
  }

  def join(core: CDRunCore, detail: CDRunDetail): CDRun = CDRun(
    userName = core.userName,
    repositoryName = core.repositoryName,
    runNumber = core.runNumber,
    triggerType = core.triggerType,
    action = core.action,
    status = core.status,
    sourceUserName = core.sourceUserName,
    sourceRepositoryName = core.sourceRepositoryName,
    buildBranch = core.buildBranch,
    sha = core.sha,
    commitMessage = core.commitMessage,
    commitUserName = core.commitUserName,
    commitMailAddress = core.commitMailAddress,
    commitBeforeSha = core.commitBeforeSha,
    pullRequestId = core.pullRequestId,
    pullRequestTitle = detail.pullRequestTitle,
    pullRequestTargetBranch = detail.pullRequestTargetBranch,
    releaseTag = core.releaseTag,
    releaseName = detail.releaseName,
    targetKey = core.targetKey,
    environmentKey = core.environmentKey,
    artifactId = core.artifactId,
    priorArtifactId = core.priorArtifactId,
    operationId = core.operationId,
    actor = core.actor,
    reason = detail.reason,
    executorType = detail.executorType,
    executorValue = detail.executorValue,
    requiredContexts = detail.requiredContexts,
    postStatus = detail.postStatus,
    queuedTime = detail.queuedTime,
    startTime = detail.startTime,
    endTime = detail.endTime,
    exitCode = detail.exitCode,
    logOutput = detail.logOutput,
    retryOfRunNumber = detail.retryOfRunNumber
  )
}
