package io.github.gitbucket.cd.service

import java.util.Date

import gitbucket.core.model.Profile.profile.blockingApi._
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.util.{CDActionPolicy, CDStatus}

object CDActionService {
  case class Failure(status: Int, message: String)
  case class ActionResult(operation: CDOperation, replayed: Boolean)
  case class ClaimedOperation(
    operation: CDOperation,
    target: CDTarget,
    targetEnvironments: Seq[String],
    requestedArtifact: Option[CDArtifact],
    priorArtifact: Option[CDArtifact]
  )
}

/**
 * Server-side policy, queueing and locking for controlled deployment actions.
 * Actions only queue a pending operation for a trusted dispatcher to claim; this service never
 * executes a command itself.
 */
trait CDActionService { self: CDService =>

  import CDActionService._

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
                  Right(ActionResult(existing, replayed = true))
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
        val canceled = operation.copy(
          status = CDStatus.OperationCanceled,
          finishedAt = Some(now),
          updatedAt = now
        )
        saveCDOperation(canceled)
        releaseCDOperationLock(canceled)
        Right(canceled)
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

  def claimNextCDOperation(
    userName: String,
    repositoryName: String,
    targetFilter: Option[String],
    environmentFilter: Option[String],
    claimedBy: String,
    now: Date
  )(implicit s: Session): Option[ClaimedOperation] = {
    def loop(remaining: List[CDOperation]): Option[ClaimedOperation] = {
      remaining match {
        case Nil => None
        case candidate :: tail =>
          if (targetFilter.exists(_ != candidate.targetKey) ||
              environmentFilter.exists(_ != candidate.environmentKey)) {
            loop(tail)
          } else {
            loadCDTarget(userName, repositoryName, candidate.targetKey) match {
              case None => loop(tail)
              case Some(target) =>
                val environments = loadCDEnvironmentKeys(userName, repositoryName, candidate.targetKey)
                if (!environments.contains(candidate.environmentKey)) {
                  loop(tail)
                } else {
                  reserveCDEnvironmentLockForOperation(candidate, now) match {
                    case Left(_) => loop(tail)
                    case Right(_) =>
                      loadCDPendingOperationForUpdate(userName, repositoryName, candidate.operationId) match {
                        case Some(current) =>
                          val claimed = current.copy(
                            status = CDStatus.OperationRunning,
                            startedAt = Some(now),
                            claimedBy = Some(claimedBy),
                            updatedAt = now
                          )
                          saveCDOperation(claimed)
                          val artifacts = loadCDArtifacts(userName, repositoryName, candidate.targetKey)
                          Some(ClaimedOperation(
                            operation = claimed,
                            target = target,
                            targetEnvironments = environments,
                            requestedArtifact = claimed.requestedArtifactId.flatMap(id => artifacts.find(_.artifactId == id)),
                            priorArtifact = claimed.priorArtifactId.flatMap(id => artifacts.find(_.artifactId == id))
                          ))
                        case None =>
                          loop(tail)
                      }
                  }
                }
            }
          }
      }
    }

    loop(loadCDPendingOperations(userName, repositoryName).toList)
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
      claimedBy = None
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
    ActionResult(operation, replayed = false)
  }
}
