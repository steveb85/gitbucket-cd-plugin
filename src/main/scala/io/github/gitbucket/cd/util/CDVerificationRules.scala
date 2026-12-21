package io.github.gitbucket.cd.util

import java.util.Date

import io.github.gitbucket.cd.model.CDArtifact
import io.github.gitbucket.cd.model.CDVerification

/**
 * Computes the conservative aggregate verification state of an artifact from all of its evidence.
 *
 * - Evidence is grouped by suite (or verification ID when no suite is given); the latest record in
 *   each group wins, so re-running a suite can replace its older result.
 * - Across groups, failure dominates, then pending; the artifact is `verified` only when there is
 *   evidence and every latest suite result is `verified`.
 * - `verificationSummary` and `verifiedAt` come from evidence matching the aggregate result, so a
 *   verified summary is never shown next to a failed status.
 */
object CDVerificationRules {

  def recompute(artifact: CDArtifact, verifications: Seq[CDVerification], now: Date): CDArtifact = {
    val relevant = verifications.filter { v =>
      v.userName == artifact.userName &&
      v.repositoryName == artifact.repositoryName &&
      v.targetKey == artifact.targetKey &&
      v.artifactId == artifact.artifactId
    }
    if (relevant.isEmpty) {
      artifact
    } else {
      val latestByGroup = relevant
        .groupBy { v =>
          v.suite.map(_.trim).filter(_.nonEmpty).getOrElse(v.verificationId)
        }
        .values
        .flatMap(_.sortBy(evidenceOrder).lastOption)
        .toSeq

      val statuses = latestByGroup.map(_.status.trim.toLowerCase)
      val aggregate =
        if (statuses.contains(CDStatus.VerificationFailed)) CDStatus.VerificationFailed
        else if (statuses.contains(CDStatus.VerificationPending)) CDStatus.VerificationPending
        else if (statuses.nonEmpty && statuses.forall(_ == CDStatus.Verified)) CDStatus.Verified
        else CDStatus.Unknown

      val matchingEvidence = latestByGroup
        .filter(_.status.trim.toLowerCase == aggregate)
        .sortBy(evidenceOrder)
        .lastOption

      artifact.copy(
        verificationStatus = aggregate,
        verificationSummary = matchingEvidence
          .flatMap(_.summary)
          .map(_.trim)
          .filter(_.nonEmpty),
        verifiedAt =
          if (aggregate == CDStatus.Verified) {
            matchingEvidence.map(v => v.completedAt.getOrElse(v.createdAt))
          } else {
            None
          },
        updatedAt = now
      )
    }
  }

  private def evidenceOrder(v: CDVerification): (Long, Long, String) = {
    (
      v.completedAt.getOrElse(v.createdAt).getTime,
      v.createdAt.getTime,
      v.verificationId
    )
  }
}
