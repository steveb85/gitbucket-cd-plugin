package io.github.gitbucket.cd.util

import java.io.File

import io.github.gitbucket.cd.model.CDRun

/**
 * Pure builder for the CD_* environment exposed to the configured deployment script/file.
 */
object CDRunEnvironment {

  def build(
    run: CDRun,
    runDir: File,
    workspace: File,
    apiBaseUrl: String,
    reportToken: String,
    artifactSha: Option[String]
  ): Map[String, String] = {
    val baseUrl = Option(apiBaseUrl).getOrElse("").stripSuffix("/")
    Map(
      "CD" -> "true",
      "HOME" -> runDir.getAbsolutePath,
      "CD_BUILD_DIR" -> runDir.getAbsolutePath,
      "CD_WORKSPACE" -> workspace.getAbsolutePath,
      "CD_RUN_NUMBER" -> run.runNumber.toString,
      "CD_TRIGGER" -> run.triggerType,
      "CD_ACTION" -> run.action,
      "CD_REPO_SLUG" -> s"${run.userName}/${run.repositoryName}",
      "CD_SERVER_URL" -> baseUrl,
      "CD_API_URL" -> baseUrl,
      "CD_REPORT_TOKEN" -> reportToken,
      "CD_BRANCH" -> run.buildBranch,
      "CD_COMMIT_ID" -> run.sha,
      "CD_COMMIT_SHORT_SHA" -> run.sha.take(7),
      "CD_COMMIT_BEFORE_SHA" -> run.commitBeforeSha.getOrElse(""),
      "CD_COMMIT_MESSAGE" -> run.commitMessage,
      "CD_COMMIT_AUTHOR" -> run.commitUserName,
      "CD_COMMIT_AUTHOR_EMAIL" -> run.commitMailAddress,
      "CD_PULL_REQUEST" -> run.pullRequestId.map(_.toString).getOrElse("false"),
      "CD_PULL_REQUEST_SLUG" -> (if (run.pullRequestId.isDefined) s"${run.sourceUserName}/${run.sourceRepositoryName}" else ""),
      "CD_PULL_REQUEST_TITLE" -> run.pullRequestTitle.getOrElse(""),
      "CD_PULL_REQUEST_TARGET_BRANCH" -> run.pullRequestTargetBranch.getOrElse(""),
      "CD_RELEASE_TAG" -> run.releaseTag.getOrElse(""),
      "CD_RELEASE_NAME" -> run.releaseName.getOrElse(""),
      "CD_TARGET" -> run.targetKey.getOrElse(""),
      "CD_ENVIRONMENT" -> run.environmentKey.getOrElse(""),
      "CD_ARTIFACT_ID" -> run.artifactId.getOrElse(""),
      "CD_PRIOR_ARTIFACT_ID" -> run.priorArtifactId.getOrElse(""),
      "CD_OPERATION_ID" -> run.operationId.getOrElse(""),
      "CD_REASON" -> run.reason.getOrElse(""),
      "CD_ACTOR" -> run.actor,
      "CD_SOURCE_SHA" -> artifactSha.getOrElse(run.sha),
      "CD_ARTIFACT_SHA" -> artifactSha.getOrElse("")
    )
  }
}
