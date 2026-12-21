package io.github.gitbucket.cd.service

import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, RepositoryService}
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.model.Profile._
import io.github.gitbucket.cd.util.CDStatus

trait CDService { self: AccountService with RepositoryService =>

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
    CDTargets
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.targetKey === targetKey.bind
      )
      .delete
  }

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

  def loadCDOperation(userName: String, repositoryName: String, operationId: String)(implicit s: Session): Option[CDOperation] = {
    CDOperations
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.operationId === operationId.bind
      )
      .firstOption
  }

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

  def loadCDPendingOperations(userName: String, repositoryName: String)(implicit s: Session): Seq[CDOperation] = {
    CDOperations
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.status === CDStatus.OperationPending.bind
      )
      .list
      .sortBy(o => (o.requestedAt.getTime, o.operationId))
  }

  def loadCDPendingOperationForUpdate(
    userName: String,
    repositoryName: String,
    operationId: String
  )(implicit s: Session): Option[CDOperation] = {
    CDOperations
      .filter(t =>
        t.userName === userName.bind &&
          t.repositoryName === repositoryName.bind &&
          t.operationId === operationId.bind &&
          t.status === CDStatus.OperationPending.bind
      )
      .forUpdate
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

  // Ingestion primitives for the future reporting contract and for seeding tests.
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
}
