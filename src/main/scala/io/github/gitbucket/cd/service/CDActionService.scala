package io.github.gitbucket.cd.service

import java.util.Date

import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.util.Directory.getRepositoryDir
import gitbucket.core.util.JGitUtil
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.util.{CDActionPolicy, CDStatus}
import org.eclipse.jgit.api.Git

import scala.util.Using
import scala.util.control.NonFatal

object CDActionService {
  case class Failure(status: Int, message: String)
  case class ActionResult(operation: CDOperation, run: Option[CDRun], replayed: Boolean)
}

/**
 * Server-side policy, queueing and locking for manual deployment actions (deploy/promote/rollback).
 * A manual action creates an operation and queues the repository's configured CD script/file via
 * the CD runner with target, environment and artifact context.
 */
trait CDActionService { self: CDService with CDRunControl with CDRunTriggerService =>

  import CDActionService._

  def launchCDAction(
    userName: String,
    repositoryName: String,
    targetKey: String,
    environmentKey: String,
    kind: String,
    artifactId: String,
    expectedCurrentArtifactId: Option[String],
    operationId: String,
    actor: String,
    reason: Option[String],
    confirmed: Boolean
  )(implicit s: Session): Either[Failure, ActionResult] = {
    createCDAction(
      userName, repositoryName, targetKey, environmentKey, kind, artifactId,
      expectedCurrentArtifactId, operationId, actor, reason, confirmed
    ) match {
      case Left(failure) => Left(failure)
      case Right(result) if result.replayed => Right(result)
      case Right(result) =>
        val now = new Date()
        val config = loadCDConfig(userName, repositoryName)
        val target = loadCDTarget(userName, repositoryName, targetKey)
        val resolved = (config, target) match {
          case (Some(cdConfig), Some(targetInfo)) =>
            resolveIntegrationRef(userName, repositoryName, targetInfo.integrationRef).map { ref =>
              (cdConfig, ref)
            }
          case _ => Left("CD is not configured for this repository or the target no longer exists.")
        }
        resolved match {
          case Left(message) =>
            val failed = result.operation.copy(
              status = CDStatus.OperationFailed,
              finishedAt = Some(now),
              updatedAt = now,
              reason = result.operation.reason.orElse(Some(message))
            )
            saveCDOperation(failed)
            releaseCDEnvironmentLock(userName, repositoryName, targetKey, environmentKey, result.operation.operationId)
            Left(Failure(409, message))
          case Right((cdConfig, ref)) =>
            try {
              val run = triggerCDRun(
                config = cdConfig,
                triggerType = CDStatus.TriggerManual,
                action = result.operation.kind,
                sourceUserName = userName,
                sourceRepositoryName = repositoryName,
                buildBranch = ref.branch,
                sha = ref.sha,
                commitMessage = ref.commitMessage,
                commitUserName = ref.commitUserName,
                commitMailAddress = ref.commitMailAddress,
                commitBeforeSha = ref.commitBeforeSha,
                actor = actor,
                targetKey = Some(targetKey),
                environmentKey = Some(environmentKey),
                artifactId = Some(artifactId),
                priorArtifactId = result.operation.priorArtifactId,
                operationId = Some(result.operation.operationId),
                reason = reason,
                postStatus = false,
                gateOnContexts = false
              )
              val updatedOperation = result.operation.copy(runNumber = Some(run.runNumber), updatedAt = now)
              saveCDOperation(updatedOperation)
              Right(ActionResult(updatedOperation, Some(run), replayed = false))
            } catch {
              case NonFatal(error) =>
                val failed = result.operation.copy(
                  status = CDStatus.OperationFailed,
                  finishedAt = Some(new Date()),
                  updatedAt = new Date(),
                  reason = result.operation.reason.orElse(Some(s"Could not queue deployment run: ${error.getMessage}"))
                )
                saveCDOperation(failed)
                releaseCDEnvironmentLock(userName, repositoryName, targetKey, environmentKey, result.operation.operationId)
                Left(Failure(502, s"Could not queue the deployment run: ${Option(error.getMessage).getOrElse(error.toString)}"))
            }
        }
    }
  }

  def createCDAction(
    userName: String,
    repositoryName: String,
    targetKey: String,
    environmentKey: String,
    kind: String,
    artifactId: String,
    expectedCurrentArtifactId: Option[String],
    operationId: String,
    actor: String,
    reason: Option[String],
    confirmed: Boolean
  )(implicit s: Session): Either[Failure, ActionResult] = {
    val normalizedKind = Option(kind).getOrElse("").trim.toLowerCase
    if (!confirmed) {
      Left(Failure(400, "Explicit confirmation is required to request an operation."))
    } else if (!CDActionPolicy.ActionKinds.contains(normalizedKind)) {
      Left(Failure(400, s"Unsupported action kind '$kind'."))
    } else if (loadCDConfig(userName, repositoryName).isEmpty) {
      Left(Failure(400, "CD is not configured for this repository. Configure the deployment script first."))
    } else {
      // Serialize action creation for a target by locking its row inside the request transaction.
      loadCDTargetForUpdate(userName, repositoryName, targetKey) match {
        case None =>
          Left(Failure(404, s"Target '$targetKey' is not configured for this repository."))
        case Some(_) =>
          val environments = loadCDEnvironmentKeys(userName, repositoryName, targetKey)
          if (!environments.contains(environmentKey)) {
            Left(Failure(400, s"Environment '$environmentKey' is not configured for target '$targetKey'."))
          } else {
            loadCDOperation(userName, repositoryName, operationId) match {
              case Some(existing) =>
                val sameIdentity =
                  existing.targetKey == targetKey &&
                    existing.environmentKey == environmentKey &&
                    existing.kind == normalizedKind &&
                    existing.requestedArtifactId.contains(artifactId)
                if (sameIdentity) {
                  Right(ActionResult(existing, existing.runNumber.flatMap(loadCDRun(userName, repositoryName, _)), replayed = true))
                } else {
                  Left(Failure(409, s"Operation ID '$operationId' is already used for a different operation."))
                }
              case None =>
                loadCDArtifacts(userName, repositoryName, targetKey).find(_.artifactId == artifactId) match {
                  case None =>
                    Left(Failure(404, s"Artifact '$artifactId' is not registered for target '$targetKey'."))
                  case Some(artifact) =>
                    CDActionPolicy.artifactBlockReason(artifact) match {
                      case Some(message) => Left(Failure(409, message))
                      case None =>
                        val currentState = loadCDEnvironmentState(userName, repositoryName, targetKey, environmentKey)
                        CDActionPolicy.staleStateBlockReason(
                          environmentKey,
                          currentState.flatMap(_.artifactId),
                          expectedCurrentArtifactId
                        ) match {
                          case Some(message) => Left(Failure(409, message))
                          case None =>
                            val now = new Date()
                            loadCDEnvironmentLock(userName, repositoryName, targetKey, environmentKey) match {
                              case Some(lock) =>
                                loadCDOperation(userName, repositoryName, lock.operationId)
                                  .filter(op => CDActionPolicy.ActiveOperationStatuses.contains(op.status)) match {
                                  case Some(active) =>
                                    Left(Failure(409, s"Environment '$environmentKey' already has an active operation '${active.operationId}' (${active.status})."))
                                  case None =>
                                    Right(queueAction(
                                      userName, repositoryName, targetKey, environmentKey,
                                      normalizedKind, artifactId, currentState.flatMap(_.artifactId),
                                      operationId, actor, reason, now
                                    ))
                                }
                              case None =>
                                Right(queueAction(
                                  userName, repositoryName, targetKey, environmentKey,
                                  normalizedKind, artifactId, currentState.flatMap(_.artifactId),
                                  operationId, actor, reason, now
                                ))
                            }
                        }
                    }
                }
            }
          }
      }
    }
  }

  def cancelCDOperation(
    userName: String,
    repositoryName: String,
    targetKey: String,
    operationId: String,
    now: Date = new Date()
  )(implicit s: Session): Either[Failure, CDOperation] = {
    loadCDOperation(userName, repositoryName, operationId) match {
      case None =>
        Left(Failure(404, s"Operation '$operationId' was not found."))
      case Some(operation) if operation.targetKey != targetKey =>
        Left(Failure(404, s"Operation '$operationId' was not found for target '$targetKey'."))
      case Some(operation) if operation.status == CDStatus.OperationCanceled =>
        Right(operation)
      case Some(operation) if CDActionPolicy.TerminalOperationStatuses.contains(operation.status) =>
        Left(Failure(409, s"Operation '${operation.operationId}' has already finished (${operation.status})."))
      case Some(operation) =>
        operation.runNumber match {
          case Some(runNumber) =>
            cancelCDRun(userName, repositoryName, runNumber, now) match {
              case Right(_) =>
                loadCDOperation(userName, repositoryName, operationId).toRight(Failure(404, s"Operation '$operationId' was not found."))
              case Left(message) =>
                Left(Failure(409, message))
            }
          case None =>
            val canceled = operation.copy(
              status = CDStatus.OperationCanceled,
              finishedAt = Some(now),
              updatedAt = now
            )
            saveCDOperation(canceled)
            releaseCDEnvironmentLock(userName, repositoryName, targetKey, operation.environmentKey, operation.operationId)
            Right(canceled)
        }
    }
  }

  def reserveCDEnvironmentLockForOperation(operation: CDOperation, now: Date)(implicit s: Session): Either[Failure, Unit] = {
    if (!CDActionPolicy.ActiveOperationStatuses.contains(operation.status)) {
      Right(())
    } else {
      loadCDEnvironmentLock(operation.userName, operation.repositoryName, operation.targetKey, operation.environmentKey) match {
        case Some(lock) if lock.operationId == operation.operationId =>
          saveCDEnvironmentLock(lock.copy(updatedAt = now))
          Right(())
        case Some(lock) =>
          loadCDOperation(operation.userName, operation.repositoryName, lock.operationId)
            .filter(other => CDActionPolicy.ActiveOperationStatuses.contains(other.status)) match {
            case Some(other) =>
              Left(Failure(409, s"Environment '${operation.environmentKey}' already has an active operation '${other.operationId}' (${other.status})."))
            case None =>
              saveCDEnvironmentLock(CDEnvironmentLock(
                operation.userName,
                operation.repositoryName,
                operation.targetKey,
                operation.environmentKey,
                operation.operationId,
                now,
                now
              ))
              Right(())
          }
        case None =>
          saveCDEnvironmentLock(CDEnvironmentLock(
            operation.userName,
            operation.repositoryName,
            operation.targetKey,
            operation.environmentKey,
            operation.operationId,
            now,
            now
          ))
          Right(())
      }
    }
  }

  def releaseCDOperationLock(operation: CDOperation)(implicit s: Session): Unit = {
    releaseCDEnvironmentLock(
      operation.userName,
      operation.repositoryName,
      operation.targetKey,
      operation.environmentKey,
      operation.operationId
    )
  }

  private case class ResolvedRef(
    branch: String,
    sha: String,
    commitMessage: String,
    commitUserName: String,
    commitMailAddress: String,
    commitBeforeSha: Option[String]
  )

  private def resolveIntegrationRef(userName: String, repositoryName: String, integrationRef: String): Either[String, ResolvedRef] = {
    try {
      Using.resource(Git.open(getRepositoryDir(userName, repositoryName))) { git =>
        val repository = git.getRepository
        val resolved = Seq(integrationRef, s"refs/heads/$integrationRef", s"refs/tags/$integrationRef").iterator
          .map(candidate => Option(repository.resolve(s"$candidate^{commit}")))
          .collectFirst { case Some(id) => id }
        resolved.map { objectId =>
          val revCommit = JGitUtil.getRevCommitFromId(git, objectId)
          val beforeSha = if (revCommit.getParentCount > 0) Some(revCommit.getParent(0).getName) else None
          ResolvedRef(
            branch = integrationRef,
            sha = objectId.name,
            commitMessage = revCommit.getShortMessage,
            commitUserName = revCommit.getCommitterIdent.getName,
            commitMailAddress = revCommit.getCommitterIdent.getEmailAddress(),
            commitBeforeSha = beforeSha
          )
        }.toRight(s"Integration ref '$integrationRef' was not found in $userName/$repositoryName.")
      }
    } catch {
      case NonFatal(error) => Left(s"Could not resolve integration ref '$integrationRef': ${Option(error.getMessage).getOrElse(error.toString)}")
    }
  }

  private def queueAction(
    userName: String,
    repositoryName: String,
    targetKey: String,
    environmentKey: String,
    kind: String,
    artifactId: String,
    priorArtifactId: Option[String],
    operationId: String,
    actor: String,
    reason: Option[String],
    now: Date
  )(implicit s: Session): ActionResult = {
    val operation = CDOperation(
      userName = userName,
      repositoryName = repositoryName,
      operationId = operationId,
      targetKey = targetKey,
      environmentKey = environmentKey,
      kind = kind,
      status = CDStatus.OperationPending,
      requestedArtifactId = Some(artifactId),
      priorArtifactId = priorArtifactId,
      actor = actor,
      reason = reason,
      logUrl = None,
      requestedAt = now,
      startedAt = None,
      finishedAt = None,
      updatedAt = now,
      runNumber = None
    )
    saveCDOperation(operation)
    saveCDEnvironmentLock(CDEnvironmentLock(
      userName,
      repositoryName,
      targetKey,
      environmentKey,
      operationId,
      now,
      now
    ))
    ActionResult(operation, None, replayed = false)
  }
}
