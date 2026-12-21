package io.github.gitbucket.cd.util

import io.github.gitbucket.cd.model.CDArtifact
import org.scalatest.funsuite.AnyFunSuite

class CDActionPolicySpec extends AnyFunSuite {

  private val date = new java.util.Date(1000L)

  private def artifact(
    status: String = CDStatus.Verified,
    available: Boolean = true
  ): CDArtifact =
    CDArtifact(
      "root", "repo", "core-be", "sha256:abc", "abcdef1", Some("v1"), None, None,
      status, None, None, available, date, date
    )

  test("verified and retained artifacts are eligible for controlled actions") {
    assert(CDActionPolicy.artifactBlockReason(artifact()).isEmpty)
  }

  test("unavailable artifacts are rejected even when verified") {
    val reason = CDActionPolicy.artifactBlockReason(artifact(available = false))
    assert(reason.exists(_.contains("not retained")))
  }

  test("unverified artifacts are rejected") {
    assert(CDActionPolicy.artifactBlockReason(artifact(status = CDStatus.VerificationFailed))
      .exists(_.contains("not verified")))
    assert(CDActionPolicy.artifactBlockReason(artifact(status = CDStatus.VerificationPending))
      .exists(_.contains("not verified")))
    assert(CDActionPolicy.artifactBlockReason(artifact(status = CDStatus.Unknown))
      .exists(_.contains("not verified")))
  }

  test("expected current artifact must match the observed current artifact, including unknown") {
    assert(CDActionPolicy.staleStateBlockReason("sandpit", None, None).isEmpty)
    assert(CDActionPolicy.staleStateBlockReason("sandpit", Some("sha256:a"), Some("sha256:a")).isEmpty)
    assert(CDActionPolicy.staleStateBlockReason("sandpit", Some("sha256:a"), None)
      .exists(_.contains("has changed since confirmation")))
    assert(CDActionPolicy.staleStateBlockReason("sandpit", None, Some("sha256:a"))
      .exists(_.contains("has changed since confirmation")))
    assert(CDActionPolicy.staleStateBlockReason("sandpit", Some("sha256:b"), Some("sha256:a"))
      .exists(_.contains("sha256:a")))
  }

  test("active and terminal operation status sets are disjoint and conservative") {
    assert(CDActionPolicy.ActiveOperationStatuses == Set(CDStatus.OperationPending, CDStatus.OperationRunning))
    assert(CDActionPolicy.TerminalOperationStatuses == Set(CDStatus.OperationSucceeded, CDStatus.OperationFailed, CDStatus.OperationCanceled))
    assert(CDActionPolicy.ActiveOperationStatuses.intersect(CDActionPolicy.TerminalOperationStatuses).isEmpty)
  }
}
