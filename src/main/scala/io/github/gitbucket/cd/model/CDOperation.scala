package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDOperationComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDOperations = TableQuery[CDOperations]

  class CDOperations(tag: Tag) extends Table[CDOperation](tag, "CD_OPERATION") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val operationId = column[String]("OPERATION_ID", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY")
    val environmentKey = column[String]("ENVIRONMENT_KEY")
    val kind = column[String]("KIND")
    val status = column[String]("STATUS")
    val requestedArtifactId = column[String]("REQUESTED_ARTIFACT_ID")
    val priorArtifactId = column[String]("PRIOR_ARTIFACT_ID")
    val actor = column[String]("ACTOR")
    val reason = column[String]("REASON")
    val logUrl = column[String]("LOG_URL")
    val requestedAt = column[java.util.Date]("REQUESTED_AT")
    val startedAt = column[java.util.Date]("STARTED_AT")
    val finishedAt = column[java.util.Date]("FINISHED_AT")
    val updatedAt = column[java.util.Date]("UPDATED_AT")
    val claimedBy = column[String]("CLAIMED_BY")
    def * = (
      userName,
      repositoryName,
      operationId,
      targetKey,
      environmentKey,
      kind,
      status,
      requestedArtifactId.?,
      priorArtifactId.?,
      actor,
      reason.?,
      logUrl.?,
      requestedAt,
      startedAt.?,
      finishedAt.?,
      updatedAt,
      claimedBy.?
    ) <> ((CDOperation.apply _).tupled, CDOperation.unapply)
  }
}

case class CDOperation(
  userName: String,
  repositoryName: String,
  operationId: String,
  targetKey: String,
  environmentKey: String,
  kind: String,
  status: String,
  requestedArtifactId: Option[String],
  priorArtifactId: Option[String],
  actor: String,
  reason: Option[String],
  logUrl: Option[String],
  requestedAt: java.util.Date,
  startedAt: Option[java.util.Date],
  finishedAt: Option[java.util.Date],
  updatedAt: java.util.Date,
  claimedBy: Option[String] = None
)
