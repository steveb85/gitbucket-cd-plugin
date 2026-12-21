package io.github.gitbucket.cd.util

import java.nio.charset.StandardCharsets
import java.security.{MessageDigest, SecureRandom}
import java.util.Base64

object CDTokenAuth {

  private val random = new SecureRandom()

  /** Generates a high-entropy repository service token. Shown once when created. */
  def generateRawToken(): String = {
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    "cdp_" + Base64.getUrlEncoder.withoutPadding().encodeToString(bytes)
  }

  /** Only the SHA-256 hash of a token is stored. */
  def hashToken(rawToken: String): String = {
    val digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8))
    digest.map(byte => f"${byte & 0xff}%02x").mkString
  }

  def normalizeScopes(scopes: Seq[String]): Either[String, Seq[String]] = {
    val normalized = scopes.map(_.trim.toLowerCase).filter(_.nonEmpty).distinct
    if (normalized.isEmpty) {
      Left("At least one scope is required (report, dispatch).")
    } else {
      val unknown = normalized.filterNot(CDStatus.KnownScopes.contains)
      if (unknown.nonEmpty) {
        Left(s"Unknown scope(s): ${unknown.mkString(", ")}. Allowed scopes: ${CDStatus.KnownScopes.toSeq.sorted.mkString(", ")}.")
      } else {
        Right(normalized)
      }
    }
  }

  def scopeString(scopes: Seq[String]): String = scopes.mkString(",")
}
