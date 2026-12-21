package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDConfigComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDConfigs = TableQuery[CDConfigs]

  class CDConfigs(tag: Tag) extends Table[CDConfig](tag, "CD_CONFIG") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val executorType = column[String]("EXECUTOR_TYPE")
    val executorValue = column[String]("EXECUTOR_VALUE")
    val runForkPullRequests = column[Boolean]("RUN_FORK_PULL_REQUESTS")
    val skipBranchPushes = column[Boolean]("SKIP_BRANCH_PUSHES")
    val runOnReleases = column[Boolean]("RUN_ON_RELEASES")
    val restrictManualToAdmins = column[Boolean]("RESTRICT_MANUAL_TO_ADMINS")
    val requiredContexts = column[String]("REQUIRED_CONTEXTS")
    val createdAt = column[java.util.Date]("CREATED_AT")
    val updatedAt = column[java.util.Date]("UPDATED_AT")
    def * = (
      userName,
      repositoryName,
      executorType,
      executorValue,
      runForkPullRequests,
      skipBranchPushes,
      runOnReleases,
      restrictManualToAdmins,
      requiredContexts,
      createdAt,
      updatedAt
    ) <> ((CDConfig.apply _).tupled, CDConfig.unapply)
  }
}

case class CDConfig(
  userName: String,
  repositoryName: String,
  executorType: String,
  executorValue: String,
  runForkPullRequests: Boolean,
  skipBranchPushes: Boolean,
  runOnReleases: Boolean,
  restrictManualToAdmins: Boolean,
  requiredContexts: String,
  createdAt: java.util.Date,
  updatedAt: java.util.Date
) {
  lazy val requiredContextsSeq: Seq[String] =
    Option(requiredContexts).getOrElse("").split(",").iterator.map(_.trim).filter(_.nonEmpty).toSeq.distinct
}
