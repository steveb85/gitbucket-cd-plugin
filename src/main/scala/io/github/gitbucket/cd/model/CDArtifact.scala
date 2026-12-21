package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDArtifactComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDArtifacts = TableQuery[CDArtifacts]

  class CDArtifacts(tag: Tag) extends Table[CDArtifact](tag, "CD_ARTIFACT") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val targetKey = column[String]("TARGET_KEY", O PrimaryKey)
    val artifactId = column[String]("ARTIFACT_ID", O PrimaryKey)
    val sourceSha = column[String]("SOURCE_SHA")
    val releaseLabel = column[String]("RELEASE_LABEL")
    val buildId = column[String]("BUILD_ID")
    val buildUrl = column[String]("BUILD_URL")
    val verificationStatus = column[String]("VERIFICATION_STATUS")
    val verificationSummary = column[String]("VERIFICATION_SUMMARY")
    val verifiedAt = column[java.util.Date]("VERIFIED_AT")
    val available = column[Boolean]("AVAILABLE")
    val createdAt = column[java.util.Date]("CREATED_AT")
    val updatedAt = column[java.util.Date]("UPDATED_AT")
    def * = (
      userName,
      repositoryName,
      targetKey,
      artifactId,
      sourceSha,
      releaseLabel.?,
      buildId.?,
      buildUrl.?,
      verificationStatus,
      verificationSummary.?,
      verifiedAt.?,
      available,
      createdAt,
      updatedAt
    ) <> ((CDArtifact.apply _).tupled, CDArtifact.unapply)
  }
}

case class CDArtifact(
  userName: String,
  repositoryName: String,
  targetKey: String,
  artifactId: String,
  sourceSha: String,
  releaseLabel: Option[String],
  buildId: Option[String],
  buildUrl: Option[String],
  verificationStatus: String,
  verificationSummary: Option[String],
  verifiedAt: Option[java.util.Date],
  available: Boolean,
  createdAt: java.util.Date,
  updatedAt: java.util.Date
)
