package io.github.gitbucket.cd.util

/**
 * Values reported by trusted deployment/CI adapters. Treat any value not listed here as unknown
 * in the UI rather than inferring success.
 */
object CDStatus {
  // Artifact verification status
  val Verified = "verified"
  val VerificationFailed = "failed"
  val VerificationPending = "pending"
  val Unknown = "unknown"

  // Environment state status
  val Current = "current"
  val Deployed = "deployed"
  val DeploymentPending = "pending"
  val DeploymentFailed = "failed"
  val RolledBack = "rolled_back"

  // Operation status
  val OperationPending = "pending"
  val OperationRunning = "running"
  val OperationSucceeded = "succeeded"
  val OperationFailed = "failed"
  val OperationCanceled = "canceled"

  // Operation kind
  val Deploy = "deploy"
  val Promote = "promote"
  val Rollback = "rollback"

  // Service token scopes
  val ScopeReport = "report"
  val ScopeDispatch = "dispatch"
  val KnownScopes = Set(ScopeReport, ScopeDispatch)
}
