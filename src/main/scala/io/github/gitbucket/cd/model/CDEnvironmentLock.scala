package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDEnvironmentLockComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDEnvironmentLocks = TableQuery[CDEnvironmentLocks]

  class CDEnvironmentLocks(tag: Tag) extends Table[CDEnvironmentLock](tag, "CD_ENVIRONMENT_LOCK") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY", O PrimaryKey)
    val environmentKey = column[String]("ENVIRONMENT_KEY", O PrimaryKey)
    val operationId = column[String]("OPERATION_ID")
    val acquiredAt = column[java.util.Date]("ACQUIRED_AT")
    val updatedAt = column[java.util.Date]("UPDATED_AT")
    def * = (
      userName,
      repositoryName,
      targetKey,
      environmentKey,
      operationId,
      acquiredAt,
      updatedAt
    ) <> ((CDEnvironmentLock.apply _).tupled, CDEnvironmentLock.unapply)
  }
}

case class CDEnvironmentLock(
  userName: String,
  repositoryName: String,
  targetKey: String,
  environmentKey: String,
  operationId: String,
  acquiredAt: java.util.Date,
  updatedAt: java.util.Date
)
