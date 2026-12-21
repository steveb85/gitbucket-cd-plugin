package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDEnvironmentStateComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDEnvironmentStates = TableQuery[CDEnvironmentStates]

  class CDEnvironmentStates(tag: Tag) extends Table[CDEnvironmentState](tag, "CD_ENVIRONMENT_STATE") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY", O PrimaryKey)
    val environmentKey = column[String]("ENVIRONMENT_KEY", O PrimaryKey)
    val artifactId = column[String]("ARTIFACT_ID")
    val observedSha = column[String]("OBSERVED_SHA")
    val status = column[String]("STATUS")
    val healthStatus = column[String]("HEALTH_STATUS")
    val previousArtifactId = column[String]("PREVIOUS_ARTIFACT_ID")
    val checkedSha = column[String]("CHECKED_SHA")
    val observedAt = column[java.util.Date]("OBSERVED_AT")
    val updatedAt = column[java.util.Date]("UPDATED_AT")
    val note = column[String]("NOTE")
    def * = (
      userName,
      repositoryName,
      targetKey,
      environmentKey,
      artifactId.?,
      observedSha.?,
      status,
      healthStatus.?,
      previousArtifactId.?,
      checkedSha.?,
      observedAt.?,
      updatedAt,
      note.?
    ) <> ((CDEnvironmentState.apply _).tupled, CDEnvironmentState.unapply)
  }
}

/**
 * Observed state of one environment. `artifactId` and `observedAt` are optional because
 * a missing observation must remain Unknown instead of being shown as a deployed version.
 */
case class CDEnvironmentState(
  userName: String,
  repositoryName: String,
  targetKey: String,
  environmentKey: String,
  artifactId: Option[String],
  observedSha: Option[String],
  status: String,
  healthStatus: Option[String],
  previousArtifactId: Option[String],
  checkedSha: Option[String],
  observedAt: Option[java.util.Date],
  updatedAt: java.util.Date,
  note: Option[String]
)
