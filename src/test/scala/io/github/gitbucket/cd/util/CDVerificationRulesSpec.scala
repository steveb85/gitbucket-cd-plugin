package io.github.gitbucket.cd.util

import java.util.Date

import io.github.gitbucket.cd.model.{CDArtifact, CDVerification}
import org.scalatest.funsuite.AnyFunSuite

class CDVerificationRulesSpec extends AnyFunSuite {

  private def artifact(
    status: String = CDStatus.Unknown,
    summary: Option[String] = None,
    verifiedAt: Option[Date] = None
  ): CDArtifact = {
    val date = new Date(1000L)
    CDArtifact("root", "repo", "core-be", "sha256:abc", "abcdef1", Some("v1"), None, None, status, summary, verifiedAt, true, date, date)
  }

  private def verification(
    id: String,
    status: String,
    suite: Option[String] = None,
    summary: Option[String] = None,
    createdAt: Long = 1000L,
    completedAt: Option[Long] = Some(1000L)
  ): CDVerification =
    CDVerification(
      "root", "repo", "core-be", "sha256:abc", id, status, suite, summary, None, None,
      new Date(createdAt), completedAt.map(new Date(_))
    )

  private val now = new Date(5000L)

  test("recomputing with no evidence leaves the artifact unchanged") {
    val original = artifact()
    assert(CDVerificationRules.recompute(original, Nil, now) == original)
  }

  test("a single verified suite marks the artifact verified with its summary and completed time") {
    val v = verification("unit-1", CDStatus.Verified, Some("unit"), Some("42 passed"), completedAt = Some(2000L))
    val updated = CDVerificationRules.recompute(artifact(), Seq(v), now)
    assert(updated.verificationStatus == CDStatus.Verified)
    assert(updated.verificationSummary.contains("42 passed"))
    assert(updated.verifiedAt.contains(new Date(2000L)))
    assert(updated.updatedAt == now)
  }

  test("pending evidence keeps the artifact pending without a verified timestamp") {
    val v = verification("unit-1", CDStatus.VerificationPending, Some("unit"), Some("running"), completedAt = None)
    val updated = CDVerificationRules.recompute(artifact(status = CDStatus.Verified, verifiedAt = Some(new Date(1000L))), Seq(v), now)
    assert(updated.verificationStatus == CDStatus.VerificationPending)
    assert(updated.verificationSummary.contains("running"))
    assert(updated.verifiedAt.isEmpty)
  }

  test("a failed suite is not masked by a verified suite") {
    val failed = verification("unit-1", CDStatus.VerificationFailed, Some("unit"), Some("2 failed"), completedAt = Some(2000L))
    val verified = verification("e2e-1", CDStatus.Verified, Some("e2e"), Some("all passed"), completedAt = Some(3000L))
    val updated = CDVerificationRules.recompute(artifact(), Seq(failed, verified), now)
    assert(updated.verificationStatus == CDStatus.VerificationFailed)
    assert(updated.verificationSummary.contains("2 failed"))
    assert(updated.verifiedAt.isEmpty)
  }

  test("the latest result in the same suite replaces the older result") {
    val failed = verification("unit-1", CDStatus.VerificationFailed, Some("unit"), Some("failed"), completedAt = Some(2000L))
    val passed = verification("unit-2", CDStatus.Verified, Some("unit"), Some("passed"), completedAt = Some(3000L))
    val updated = CDVerificationRules.recompute(artifact(), Seq(failed, passed), now)
    assert(updated.verificationStatus == CDStatus.Verified)
    assert(updated.verificationSummary.contains("passed"))
    assert(updated.verifiedAt.contains(new Date(3000L)))
  }

  test("a late older failure does not override a newer verified result in the same suite") {
    val passed = verification("unit-2", CDStatus.Verified, Some("unit"), Some("passed"), completedAt = Some(3000L))
    val lateOldFailure = verification("unit-1", CDStatus.VerificationFailed, Some("unit"), Some("failed"), completedAt = Some(2000L))
    val updated = CDVerificationRules.recompute(artifact(), Seq(passed, lateOldFailure), now)
    assert(updated.verificationStatus == CDStatus.Verified)
    assert(updated.verificationSummary.contains("passed"))
  }

  test("pending in one suite beats verified in another until every suite passes") {
    val unit = verification("unit-1", CDStatus.Verified, Some("unit"), Some("passed"), completedAt = Some(2000L))
    val e2e = verification("e2e-1", CDStatus.VerificationPending, Some("e2e"), Some("running"), completedAt = None)
    val updated = CDVerificationRules.recompute(artifact(), Seq(unit, e2e), now)
    assert(updated.verificationStatus == CDStatus.VerificationPending)
    assert(updated.verifiedAt.isEmpty)
  }

  test("without a suite, verification IDs are independent groups") {
    val first = verification("run-1", CDStatus.Verified, None, Some("first"), completedAt = Some(2000L))
    val second = verification("run-2", CDStatus.VerificationFailed, None, Some("second"), completedAt = Some(3000L))
    val updated = CDVerificationRules.recompute(artifact(), Seq(first, second), now)
    assert(updated.verificationStatus == CDStatus.VerificationFailed)
    assert(updated.verificationSummary.contains("second"))
  }

  test("evidence for another artifact or repository is ignored") {
    val foreign = verification("unit-1", CDStatus.Verified, Some("unit"), Some("passed")).copy(targetKey = "other")
    assert(CDVerificationRules.recompute(artifact(), Seq(foreign), now).verificationStatus == CDStatus.Unknown)
  }
}
