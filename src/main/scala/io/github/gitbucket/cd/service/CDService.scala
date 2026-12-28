package io.github.gitbucket.cd.service

import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, RepositoryService}
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.model.Profile._
import io.github.gitbucket.cd.util.CDStatus

trait CDService { self: AccountService with RepositoryService =>

  // ---------------------------------------------------------------------------------------------
  // Targets and environments
  // ---------------------------------------------------------------------------------------------

  def loadCDTargets(userName: String, repositoryName: String)(implicit s: Session): Seq[CDTarget] = {
    CDTargets
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
      .list
      .sortBy(t => (t.position, t.targetKey))
  }

  def loadCDTarget(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Option[CDTarget] = {
    CDTargets
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .firstOption
  }

  def loadCDEnvironmentKeys(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Seq[String] = {
    CDTargetEnvironments
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .list
      .sortBy(_.position)
      .map(_.environmentKey)
  }

  def saveCDTarget(target: CDTarget, environments: Seq[String])(implicit s: Session): Unit = {
    val envs = environments.map(_.trim).filter(_.nonEmpty).distinct
    CDTargets.insertOrUpdate(target)
    CDTargetEnvironments
      .filter(t =>
        t.userName === target.userName.bind &&
          t.repositoryName === target.repositoryName.bind &&
          t.targetKey === target.targetKey.bind
      )
      .delete
    CDTargetEnvironments ++= envs.zipWithIndex.map { case (environment, position) =>
      CDTargetEnvironment(target.userName, target.repositoryName, target.targetKey, environment, position)
    }
  }

  def deleteCDTarget(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Unit = {
    CDTargetEnvironments
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
    CDArtifacts
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
    CDVerifications
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
    CDEnvironmentStates
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
    CDOperations
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
    CDEnvironmentLocks
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
    CDTargets
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
  }

  // ---------------------------------------------------------------------------------------------
  // CD runner configuration
  // ---------------------------------------------------------------------------------------------

  def loadCDConfig(userName: String, repositoryName: String)(implicit s: Session): Option[CDConfig] = {
    CDConfigs
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
      .firstOption
  }

  def saveCDConfig(config: CDConfig)(implicit s: Session): Unit = {
    CDConfigs.insertOrUpdate(config)
  }

  def deleteCDConfig(userName: String, repositoryName: String)(implicit s: Session): Unit = {
    CDConfigs
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
      .delete
  }

  // ---------------------------------------------------------------------------------------------
  // CD runs
  // ---------------------------------------------------------------------------------------------

  def loadCDRuns(userName: String, repositoryName: String)(implicit s: Session): Seq[CDRun] = {
    val cores = CDRuns
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
      .list
    // Lightweight list projection: do not load the potentially huge LOG_OUTPUT column.
    val details = CDService
      .runDetailSummariesQuery(userName, repositoryName)
      .list
      .map { summary =>
        CDRunDetail(
          userName = summary.userName,
          repositoryName = summary.repositoryName,
          runNumber = summary.runNumber,
          pullRequestTitle = summary.pullRequestTitle,
          pullRequestTargetBranch = summary.pullRequestTargetBranch,
          releaseName = summary.releaseName,
          reason = summary.reason,
          executorType = "",
          executorValue = "",
          requiredContexts = None,
          postStatus = false,
          queuedTime = summary.queuedTime,
          startTime = summary.startTime,
          endTime = summary.endTime,
          exitCode = None,
          logOutput = None,
          retryOfRunNumber = summary.retryOfRunNumber
        )
      }
      .map(detail => detail.runNumber -> detail)
      .toMap
    cores.flatMap(core => details.get(core.runNumber).map(detail => CDRun.join(core, detail)))
      .sortBy(_.runNumber)
      .reverse
  }

  def loadCDRun(userName: String, repositoryName: String, runNumber: Int)(implicit s: Session): Option[CDRun] = {
    val core = CDRuns
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.runNumber === runNumber.bind
      )
      .firstOption
    core.flatMap { coreRow =>
      CDRunDetails
        .filter(t =>
          t.userName === userName.bind &&
            t.repositoryName === repositoryName.bind &&
            t.runNumber === runNumber.bind
        )
        .firstOption
        .map(detail => CDRun.join(coreRow, detail))
    }
  }

  private def joinCDRuns(cores: Seq[CDRunCore])(implicit s: Session): Seq[CDRun] = {
    cores.groupBy(core => (core.userName, core.repositoryName)).toSeq.flatMap { case ((userName, repositoryName), groupCores) =>
      val details = CDRunDetails
        .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
        .list
        .map(detail => detail.runNumber -> detail)
        .toMap
      groupCores.flatMap(core => details.get(core.runNumber).map(detail => CDRun.join(core, detail)))
    }.sortBy(run => (run.queuedTime.getTime, run.runNumber))
  }

  def loadCDWaitingRuns()(implicit s: Session): Seq[CDRun] = {
    val cores = CDRuns
      .filter(_.status === CDStatus.RunWaiting.bind)
      .list
      .sortBy(core => (core.runNumber, core.userName, core.repositoryName))
    joinCDRuns(cores)
  }

  def loadCDInterruptedRuns()(implicit s: Session): Seq[CDRun] = {
    val cores = CDRuns
      .filter(t => t.status === CDStatus.RunQueued.bind || t.status === CDStatus.RunRunning.bind)
      .list
    joinCDRuns(cores)
  }

  def loadCDRunByOperation(userName: String, repositoryName: String, operationId: String)(implicit s: Session): Option[CDRun] = {
    val cores = CDRuns
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.operationId === operationId.bind
      )
      .list
      .sortBy(_.runNumber)
    joinCDRuns(cores).lastOption
  }

  def saveCDRun(run: CDRun)(implicit s: Session): Unit = {
    val (core, detail) = CDRun.split(run)
    CDRuns.insertOrUpdate(core)
    CDRunDetails.insertOrUpdate(detail)
  }

  // ---------------------------------------------------------------------------------------------
  // Artifacts, verification evidence and observed state
  // ---------------------------------------------------------------------------------------------

  def loadCDArtifacts(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Seq[CDArtifact] = {
    CDArtifacts
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .list
      .sortBy(a => (a.createdAt.getTime, a.artifactId))
      .reverse
  }

  def loadCDVerifications(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Seq[CDVerification] = {
    CDVerifications
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .list
      .sortBy(v => (v.createdAt.getTime, v.verificationId))
      .reverse
  }

  def loadCDEnvironmentStates(userName: String, repositoryName: String)(implicit s: Session): Seq[CDEnvironmentState] = {
    CDEnvironmentStates
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
      .list
      .sortBy(s => (s.targetKey, s.environmentKey))
  }

  def loadCDEnvironmentState(userName: String, repositoryName: String, targetKey: String, environmentKey: String)(implicit s: Session): Option[CDEnvironmentState] = {
    CDEnvironmentStates
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind &&
          t.environmentKey === environmentKey.bind
      )
      .firstOption
  }

  def loadCDOperations(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Seq[CDOperation] = {
    CDOperations
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .list
      .sortBy(o => (o.requestedAt.getTime, o.operationId))
      .reverse
  }

  def loadCDOperation(userName: String, repositoryName: String, operationId: String)(implicit s: Session): Option[CDOperation] = {
    CDOperations
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.operationId === operationId.bind
      )
      .firstOption
  }

  // ---------------------------------------------------------------------------------------------
  // Service tokens
  // ---------------------------------------------------------------------------------------------

  def loadCDServiceTokens(userName: String, repositoryName: String)(implicit s: Session): Seq[CDServiceToken] = {
    CDServiceTokens
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
      .list
      .sortBy(t => (t.createdAt.getTime, t.tokenId))
      .reverse
  }

  def loadAllCDServiceTokens()(implicit s: Session): Seq[CDServiceToken] = {
    CDServiceTokens.list.sortBy(t => (t.createdAt.getTime, t.tokenId)).reverse
  }

  def loadCDServiceToken(userName: String, repositoryName: String, tokenId: String)(implicit s: Session): Option[CDServiceToken] = {
    CDServiceTokens
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.tokenId === tokenId.bind
      )
      .firstOption
  }

  def saveCDServiceToken(token: CDServiceToken)(implicit s: Session): Unit = {
    CDServiceTokens.insertOrUpdate(token)
  }

  def findCDServiceTokenByHash(tokenHash: String)(implicit s: Session): Option[CDServiceToken] = {
    CDServiceTokens
      .filter(t => t.tokenHash === tokenHash.bind)
      .list
      .find(_.revokedAt.isEmpty)
  }

  def touchCDServiceToken(token: CDServiceToken, now: java.util.Date)(implicit s: Session): Unit = {
    saveCDServiceToken(token.copy(lastUsedAt = Some(now)))
  }

  def revokeCDServiceToken(userName: String, repositoryName: String, tokenId: String, now: java.util.Date)(implicit s: Session): Unit = {
    loadCDServiceToken(userName, repositoryName, tokenId).filter(_.revokedAt.isEmpty).foreach { token =>
      saveCDServiceToken(token.copy(revokedAt = Some(now)))
    }
  }

  def deleteCDServiceTokensByLabel(
    userName: String,
    repositoryName: String,
    label: String
  )(implicit s: Session): Int = {
    CDServiceTokens
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.label === label.bind
      )
      .delete
  }

  // ---------------------------------------------------------------------------------------------
  // Locks
  // ---------------------------------------------------------------------------------------------

  def loadCDTargetForUpdate(userName: String, repositoryName: String, targetKey: String)(implicit s: Session): Option[CDTarget] = {
    CDTargets
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .forUpdate
      .firstOption
  }

  def loadCDEnvironmentLock(userName: String, repositoryName: String, targetKey: String, environmentKey: String)(implicit s: Session): Option[CDEnvironmentLock] = {
    CDEnvironmentLocks
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind &&
          t.environmentKey === environmentKey.bind
      )
      .firstOption
  }

  def saveCDEnvironmentLock(lock: CDEnvironmentLock)(implicit s: Session): Unit = {
    CDEnvironmentLocks.insertOrUpdate(lock)
  }

  def releaseCDEnvironmentLock(userName: String, repositoryName: String, targetKey: String, environmentKey: String, operationId: String)(implicit s: Session): Unit = {
    CDEnvironmentLocks
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind &&
          t.environmentKey === environmentKey.bind &&
          t.operationId === operationId.bind
      )
      .delete
  }

  // ---------------------------------------------------------------------------------------------
  // Save helpers
  // ---------------------------------------------------------------------------------------------

  def saveCDArtifact(artifact: CDArtifact)(implicit s: Session): Unit = {
    CDArtifacts.insertOrUpdate(artifact)
  }

  def saveCDVerification(verification: CDVerification)(implicit s: Session): Unit = {
    CDVerifications.insertOrUpdate(verification)
  }

  def saveCDEnvironmentState(state: CDEnvironmentState)(implicit s: Session): Unit = {
    CDEnvironmentStates.insertOrUpdate(state)
  }

  def saveCDOperation(operation: CDOperation)(implicit s: Session): Unit = {
    CDOperations.insertOrUpdate(operation)
  }

  // ---------------------------------------------------------------------------------------------
  // Repository lifecycle cleanup
  // ---------------------------------------------------------------------------------------------

  def deleteCDRepositoryData(userName: String, repositoryName: String)(implicit s: Session): Unit = {
    CDRunDetails.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDRuns.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDConfigs.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDVerifications.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDArtifacts.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDEnvironmentStates.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDOperations.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDEnvironmentLocks.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDServiceTokens.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDTargetEnvironments.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
    CDTargets.filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind).delete
  }

  def renameCDRepositoryData(userName: String, oldRepositoryName: String, newRepositoryName: String)(implicit s: Session): Unit = {
    def predicate(userNameColumn: Rep[String], repoColumn: Rep[String]) =
      userNameColumn === userName.bind && repoColumn === oldRepositoryName.bind
    CDRunDetails.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDRuns.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDConfigs.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDVerifications.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDArtifacts.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDEnvironmentStates.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDOperations.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDEnvironmentLocks.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDServiceTokens.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDTargetEnvironments.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
    CDTargets.filter(t => predicate(t.userName, t.repositoryName)).map(_.repositoryName).update(newRepositoryName)
  }
}

object CDService {

  /** Projection used by the deployment logs list; deliberately omits CD_RUN_DETAIL.LOG_OUTPUT. */
  def runDetailSummariesQuery(userName: String, repositoryName: String) =
    CDRunDetailSummaries
      .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
}
