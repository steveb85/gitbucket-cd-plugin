package io.github.gitbucket.cd.service

import java.util.Date

import gitbucket.core.model.CommitState
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, CommitStatusService, RepositoryService, SystemSettingsService}
import io.github.gitbucket.cd.model.CDRun
import io.github.gitbucket.cd.util.{CDActionPolicy, CDStatus}

/**
 * Shared status helpers for CD runs: GitBucket commit status publication, manual-operation
 * completion and cancellation. Used by the runner, gate, hooks and controllers.
 */
trait CDRunControl { self: CDService with AccountService with RepositoryService with CommitStatusService with SystemSettingsService =>

  def currentBaseUrl: String = {
    loadSystemSettings().baseUrl.map(_.stripSuffix("/")).filter(_.nonEmpty).getOrElse("http://localhost:8080")
  }

  def runPageUrl(run: CDRun): Option[String] = {
    loadSystemSettings().baseUrl.map(_.stripSuffix("/")).filter(_.nonEmpty).map { base =>
      s"$base/${run.userName}/${run.repositoryName}/deployments/runs/${run.runNumber}"
    }
  }

  /** Label of the temporary report token owned by a deployment run. */
  def runTokenLabel(run: CDRun): String =
    s"run:${run.userName}/${run.repositoryName}#${run.runNumber}"

  def updateCDRunCommitStatus(run: CDRun, state: CommitState, description: Option[String])(implicit s: Session): Unit = {
    if (run.postStatus) {
      getAccountByUserName(run.actor).orElse(getAccountByUserName(run.userName)).foreach { account =>
        createCommitStatus(
          userName = run.userName,
          repositoryName = run.repositoryName,
          sha = run.sha,
          context = CDStatus.StatusContext,
          state = state,
          targetUrl = runPageUrl(run),
          description = description,
          now = new Date(),
          creator = account
        )
      }
    }
  }

  def completeCDRun(run: CDRun, finalStatus: String, now: Date)(implicit s: Session): Unit = {
    // Update a linked manual operation if it is still active, and release its environment lock.
    run.operationId.foreach { operationId =>
      loadCDOperation(run.userName, run.repositoryName, operationId).foreach { operation =>
        val terminal = CDActionPolicy.TerminalOperationStatuses.contains(operation.status)
        if (!terminal) {
          val operationStatus = finalStatus match {
            case CDStatus.RunSuccess => CDStatus.OperationSucceeded
            case CDStatus.RunCanceled => CDStatus.OperationCanceled
            case _ => CDStatus.OperationFailed
          }
          val updated = operation.copy(
            status = operationStatus,
            startedAt = operation.startedAt.orElse(run.startTime).orElse(Some(run.queuedTime)),
            finishedAt = Some(now),
            updatedAt = now,
            runNumber = Some(run.runNumber)
          )
          saveCDOperation(updated)
        }
        releaseCDEnvironmentLock(run.userName, run.repositoryName, operation.targetKey, operation.environmentKey, operation.operationId)
      }
    }
    deleteCDServiceTokensByLabel(
      run.userName,
      run.repositoryName,
      runTokenLabel(run)
    )
  }

  def cancelCDRun(
    userName: String,
    repositoryName: String,
    runNumber: Int,
    now: Date = new Date()
  )(implicit s: Session): Either[String, CDRun] = {
    loadCDRun(userName, repositoryName, runNumber) match {
      case None =>
        Left(s"Run #$runNumber was not found.")
      case Some(run) if isTerminalRun(run.status) =>
        Left(s"Run #$runNumber has already finished (${run.status}).")
      case Some(run) if run.status == CDStatus.RunRunning =>
        CDRunManager.cancel(userName, repositoryName, runNumber)
        Right(run)
      case Some(run) =>
        val canceled = run.copy(
          status = CDStatus.RunCanceled,
          endTime = Some(now),
          logOutput = Some(run.logOutput.getOrElse("") + "Canceled before execution.\n")
        )
        saveCDRun(canceled)
        updateCDRunCommitStatus(canceled, CommitState.FAILURE, Some("Deployment canceled"))
        completeCDRun(canceled, CDStatus.RunCanceled, now)
        Right(canceled)
    }
  }

  def isTerminalRun(status: String): Boolean = {
    status == CDStatus.RunSuccess || status == CDStatus.RunFailure || status == CDStatus.RunCanceled
  }

  def recoverInterruptedCDRuns(now: Date = new Date())(implicit s: Session): Unit = {
    loadCDInterruptedRuns().foreach { run =>
      val failed = run.copy(
        status = CDStatus.RunFailure,
        endTime = Some(now),
        logOutput = Some(run.logOutput.getOrElse("") + "Interrupted by plugin restart.\n")
      )
      saveCDRun(failed)
      updateCDRunCommitStatus(failed, CommitState.FAILURE, Some("Deployment interrupted by plugin restart"))
      completeCDRun(failed, CDStatus.RunFailure, now)
    }
  }
}

/** Startup recovery helper using its own service instance. */
object CDRunMaintenance extends CDService with AccountService with RepositoryService with CommitStatusService with SystemSettingsService with CDRunControl
