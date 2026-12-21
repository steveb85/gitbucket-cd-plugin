package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDVerificationComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDVerifications = TableQuery[CDVerifications]

  class CDVerifications(tag: Tag) extends Table[CDVerification](tag, "CD_VERIFICATION") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY", O PrimaryKey)
    val artifactId = column[String]("ARTIFACT_ID", O PrimaryKey)
    val verificationId = column[String]("VERIFICATION_ID", O PrimaryKey)
    val status = column[String]("STATUS")
    val suite = column[String]("SUITE")
    val summary = column[String]("SUMMARY")
    val buildId = column[String]("BUILD_ID")
    val buildUrl = column[String]("BUILD_URL")
    val createdAt = column[java.util.Date]("CREATED_AT")
    val completedAt = column[java.util.Date]("COMPLETED_AT")
    def * = (
      userName,
      repositoryName,
      targetKey,
      artifactId,
      verificationId,
      status,
      suite.?,
      summary.?,
      buildId.?,
      buildUrl.?,
      createdAt,
      completedAt.?
    ) <> ((CDVerification.apply _).tupled, CDVerification.unapply)
  }
}

case class CDVerification(
  userName: String,
  repositoryName: String,
  targetKey: String,
  artifactId: String,
  verificationId: String,
  status: String,
  suite: Option[String],
  summary: Option[String],
  buildId: Option[String],
  buildUrl: Option[String],
  createdAt: java.util.Date,
  completedAt: Option[java.util.Date]
)
