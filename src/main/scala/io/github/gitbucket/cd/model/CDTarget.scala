package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDTargetComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDTargets = TableQuery[CDTargets]
  lazy val CDTargetEnvironments = TableQuery[CDTargetEnvironments]

  class CDTargets(tag: Tag) extends Table[CDTarget](tag, "CD_TARGET") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY", O PrimaryKey)
    val displayName = column[String]("DISPLAY_NAME")
    val integrationRef = column[String]("INTEGRATION_REF")
    val adapter = column[String]("ADAPTER")
    val description = column[String]("DESCRIPTION")
    val position = column[Int]("POSITION")
    val createdAt = column[java.util.Date]("CREATED_AT")
    val updatedAt = column[java.util.Date]("UPDATED_AT")
    def * = (
      userName,
      repositoryName,
      targetKey,
      displayName,
      integrationRef,
      adapter,
      description.?,
      position,
      createdAt,
      updatedAt
    ) <> ((CDTarget.apply _).tupled, CDTarget.unapply)
  }

  class CDTargetEnvironments(tag: Tag) extends Table[CDTargetEnvironment](tag, "CD_TARGET_ENVIRONMENT") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY", O PrimaryKey)
    val environmentKey = column[String]("ENVIRONMENT_KEY", O PrimaryKey)
    val position = column[Int]("POSITION")
    def * = (userName, repositoryName, targetKey, environmentKey, position) <>
      ((CDTargetEnvironment.apply _).tupled, CDTargetEnvironment.unapply)
  }
}

case class CDTarget(
  userName: String,
  repositoryName: String,
  targetKey: String,
  displayName: String,
  integrationRef: String,
  adapter: String,
  description: Option[String],
  position: Int,
  createdAt: java.util.Date,
  updatedAt: java.util.Date
)

case class CDTargetEnvironment(
  userName: String,
  repositoryName: String,
  targetKey: String,
  environmentKey: String,
  position: Int
)
