package io.github.gitbucket.cd.util

import io.github.gitbucket.cd.model.{CDConfig, CDRun}

/**
 * Policy decisions for retrying failed deployment runs.
 *
 * Retrying always creates a new run and never mutates the failed run or its log. Manual runs have
 * operation/lock/confirmation semantics and must go through the target page's Promote/Rollback
 * flow instead of a one-click retry.
 */
object CDRetry {

  def isRetryable(run: CDRun): Boolean =
    run.status == CDStatus.RunFailure && run.triggerType != CDStatus.TriggerManual

  def validate(run: CDRun, config: Option[CDConfig]): Either[String, CDConfig] = {
    if (run.status != CDStatus.RunFailure) {
      Left(s"Run #${run.runNumber} is not failed (status: ${run.status}).")
    } else if (run.triggerType == CDStatus.TriggerManual) {
      Left("Manual deployment runs cannot be retried directly; request a new Promote or Rollback from the target page.")
    } else {
      config match {
        case None =>
          Left("CD is not configured for this repository. Configure the deployment script first.")
        case Some(cdConfig) if run.pullRequestId.isDefined &&
            run.sourceUserName != run.userName &&
            !cdConfig.runForkPullRequests =>
          Left("This run came from a fork pull request, and fork pull request runs are disabled for this repository.")
        case Some(cdConfig) =>
          Right(cdConfig)
      }
    }
  }
}
