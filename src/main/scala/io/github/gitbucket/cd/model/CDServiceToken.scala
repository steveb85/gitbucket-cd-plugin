package io.github.gitbucket.cd.model

import scala.language.postfixOps

trait CDServiceTokenComponent { self: gitbucket.core.model.Profile =>
  import profile.api._
  import self._

  lazy val CDServiceTokens = TableQuery[CDServiceTokens]

  class CDServiceTokens(tag: Tag) extends Table[CDServiceToken](tag, "CD_SERVICE_TOKEN") {
    val userName = column[String]("USER_NAME", O PrimaryKey)
    val repositoryName = column[String]("REPOSITORY_NAME", O PrimaryKey)
    val tokenId = column[String]("TOKEN_ID", O PrimaryKey)
    val label = column[String]("LABEL")
    val tokenHash = column[String]("TOKEN_HASH")
    val scopes = column[String]("SCOPES")
    val createdBy = column[String]("CREATED_BY")
    val createdAt = column[java.util.Date]("CREATED_AT")
    val lastUsedAt = column[java.util.Date]("LAST_USED_AT")
    val revokedAt = column[java.util.Date]("REVOKED_AT")
    def * = (
      userName,
      repositoryName,
      tokenId,
      label,
      tokenHash,
      scopes,
      createdBy,
      createdAt,
      lastUsedAt.?,
      revokedAt.?
    ) <> ((CDServiceToken.apply _).tupled, CDServiceToken.unapply)
  }
}

case class CDServiceToken(
  userName: String,
  repositoryName: String,
  tokenId: String,
  label: String,
  tokenHash: String,
  scopes: String,
  createdBy: String,
  createdAt: java.util.Date,
  lastUsedAt: Option[java.util.Date],
  revokedAt: Option[java.util.Date]
) {
  lazy val scopeSet: Set[String] =
    Option(scopes).getOrElse("").split(",").iterator.map(_.trim).filter(_.nonEmpty).toSet
}
