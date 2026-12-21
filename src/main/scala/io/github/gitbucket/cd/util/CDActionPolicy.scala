package io.github.gitbucket.cd.util

import io.github.gitbucket.cd.model.CDArtifact

/**
 * Pure policy checks for controlled deployment actions. An action operates on one exact,
 * immutable, verified and retained artifact and requires the environment's observed artifact to
 * still match what the operator confirmed.
 */
object CDActionPolicy {

  val ActionKinds: Set[String] = Set(CDStatus.Deploy, CDStatus.Promote, CDStatus.Rollback)

  val ActiveOperationStatuses: Set[String] = Set(CDStatus.OperationPending, CDStatus.OperationRunning)

  val TerminalOperationStatuses: Set[String] = Set(
    CDStatus.OperationSucceeded,
    CDStatus.OperationFailed,
    CDStatus.OperationCanceled
  )

  def artifactBlockReason(artifact: CDArtifact): Option[String] = {
    if (!artifact.available) {
      Some(s"Artifact '${artifact.artifactId}' is not retained/available for deployment.")
    } else if (artifact.verificationStatus.trim.toLowerCase != CDStatus.Verified) {
      Some(s"Artifact '${artifact.artifactId}' is not verified (status: ${artifact.verificationStatus}).")
    } else {
      None
    }
  }

  def staleStateBlockReason(
    environment: String,
    currentArtifactId: Option[String],
    expectedArtifactId: Option[String]
  ): Option[String] = {
    if (currentArtifactId == expectedArtifactId) {
      None
    } else {
      Some(
        s"Environment '$environment' has changed since confirmation: expected current artifact " +
          s"${expectedArtifactId.getOrElse("(none)")}, observed ${currentArtifactId.getOrElse("(none)")}. " +
          "Reload and confirm again."
      )
    }
  }
}
