package io.github.gitbucket.cd.controller

import java.nio.charset.StandardCharsets
import java.util.{Date, UUID}

import gitbucket.core.controller.ControllerBase
import gitbucket.core.model.Account
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.RepositoryService.RepositoryInfo
import gitbucket.core.service.{AccountService, RepositoryService}
import gitbucket.core.util.Implicits._
import io.github.gitbucket.cd.api.CDApi
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.service.{CDActionService, CDService}
import io.github.gitbucket.cd.util.{CDActionPolicy, CDStatus, CDTokenAuth, CDVerificationRules}
import org.scalatra.halt

/**
 * JSON API for the CD plugin.
 *
 * Authentication:
 *  - GitBucket accounts via normal session/token/basic auth under `/api/`; or
 *  - a repository-scoped CD service token sent in `X-CD-Token`.
 *
 * Reporting writes require a site administrator or a service token with the `report` scope.
 * Controlled actions and cancellation require a site administrator account only.
 * Dispatch claims require a site administrator or a service token with the `dispatch` scope.
 */
class CDApiController extends ControllerBase
  with CDService with CDActionService with AccountService with RepositoryService {

  private val MaxBodyBytes = 256 * 1024
  private val TerminalOperationStatuses = CDActionPolicy.TerminalOperationStatuses

  private sealed trait Caller {
    def isSiteAdmin: Boolean
    def scopes: Set[String]
    def isAnonymous: Boolean
    def claimedBy: String
  }

  private case class AccountCaller(account: Account) extends Caller {
    override val isSiteAdmin: Boolean = account.isAdmin
    override val scopes: Set[String] = Set.empty
    override val isAnonymous: Boolean = false
    override val claimedBy: String = account.userName
  }

  private case class TokenCaller(token: CDServiceToken) extends Caller {
    override val isSiteAdmin: Boolean = false
    override val scopes: Set[String] = token.scopeSet
    override val isAnonymous: Boolean = false
    override val claimedBy: String = s"token:${token.tokenId} (${token.label})"
  }

  private case object AnonymousCaller extends Caller {
    override val isSiteAdmin: Boolean = false
    override val scopes: Set[String] = Set.empty
    override val isAnonymous: Boolean = true
    override val claimedBy: String = ""
  }

  // -------------------------------------------------------------------------------------------
  // Read endpoints
  // -------------------------------------------------------------------------------------------

  get("/api/cd/v1/repos/:owner/:repository/targets") {
    val session: Session = request2Session(request)
    val (repository, _) = resolveApiContext(params("owner"), params("repository"), session)
    val targets = loadCDTargets(repository.owner, repository.name)(session).map { target =>
      CDApi.targetResponse(target, loadCDEnvironmentKeys(repository.owner, repository.name, target.targetKey)(session))
    }
    respond(200, targets)
  }

  get("/api/cd/v1/repos/:owner/:repository/targets/:target") {
    val session: Session = request2Session(request)
    val (repository, _) = resolveApiContext(params("owner"), params("repository"), session)
    val targetKey = params("target")
    val target = requireTarget(repository, targetKey, session)
    val environments = loadCDEnvironmentKeys(repository.owner, repository.name, targetKey)(session)
    val states = loadCDEnvironmentStates(repository.owner, repository.name)(session).filter(_.targetKey == targetKey)
    val artifacts = loadCDArtifacts(repository.owner, repository.name, targetKey)(session)
    val verifications = loadCDVerifications(repository.owner, repository.name, targetKey)(session)
    val operations = loadCDOperations(repository.owner, repository.name, targetKey)(session)
    respond(200, CDApi.targetDetailResponse(target, environments, states, artifacts, verifications, operations))
  }

  // -------------------------------------------------------------------------------------------
  // Reporting endpoints
  // -------------------------------------------------------------------------------------------

  post("/api/cd/v1/repos/:owner/:repository/targets/:target/artifacts") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireReportingAccess(caller)
    requireJsonRequest()
    val targetKey = params("target")
    requireTarget(repository, targetKey, session)
    val payload = parseOrHalt(CDApi.parseRegisterArtifactRequest(readBody()))
    val existing = loadCDArtifacts(repository.owner, repository.name, targetKey)(session)
      .find(_.artifactId == payload.artifactId)
    val now = new Date()
    existing match {
      case Some(current) =>
        if (!current.sourceSha.equalsIgnoreCase(payload.sourceSha)) {
          haltJson(409, s"Artifact '${payload.artifactId}' is already registered with source SHA ${current.sourceSha}.")
        }
        val updated = current.copy(
          releaseLabel = payload.releaseLabel.orElse(current.releaseLabel),
          buildId = payload.buildId.orElse(current.buildId),
          buildUrl = payload.buildUrl.orElse(current.buildUrl),
          available = payload.available.getOrElse(current.available),
          updatedAt = now
        )
        saveCDArtifact(updated)(session)
        respond(200, CDApi.artifactResponse(updated))
      case None =>
        val artifact = CDArtifact(
          userName = repository.owner,
          repositoryName = repository.name,
          targetKey = targetKey,
          artifactId = payload.artifactId,
          sourceSha = payload.sourceSha,
          releaseLabel = payload.releaseLabel,
          buildId = payload.buildId,
          buildUrl = payload.buildUrl,
          verificationStatus = CDStatus.Unknown,
          verificationSummary = None,
          verifiedAt = None,
          available = payload.available.getOrElse(true),
          createdAt = now,
          updatedAt = now
        )
        saveCDArtifact(artifact)(session)
        respond(201, CDApi.artifactResponse(artifact))
    }
  }

  post("/api/cd/v1/repos/:owner/:repository/targets/:target/verifications") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireReportingAccess(caller)
    requireJsonRequest()
    val targetKey = params("target")
    requireTarget(repository, targetKey, session)
    val payload = parseOrHalt(CDApi.parseRecordVerificationRequest(readBody()))
    val artifacts = loadCDArtifacts(repository.owner, repository.name, targetKey)(session)
    val artifact = artifacts
      .find(_.artifactId == payload.artifactId)
      .getOrElse(haltJson(404, s"Artifact '${payload.artifactId}' is not registered for target '$targetKey'."))
    if (!artifact.sourceSha.equalsIgnoreCase(payload.sourceSha)) {
      haltJson(409, s"Evidence source SHA ${payload.sourceSha} does not match artifact source SHA ${artifact.sourceSha}.")
    }
    val verifications = loadCDVerifications(repository.owner, repository.name, targetKey)(session)
    val existing = verifications.find(v => v.artifactId == payload.artifactId && v.verificationId == payload.verificationId)
    existing match {
      case Some(current) =>
        if (!sameVerification(current, payload)) {
          haltJson(409, s"Verification '${payload.verificationId}' is already recorded with different evidence.")
        }
        respond(200, CDApi.verificationRecordResponse(artifact, current))
      case None =>
        val now = new Date()
        val completedAt =
          if (payload.status == CDStatus.VerificationPending) None
          else Some(payload.completedAt.getOrElse(now))
        val verification = CDVerification(
          userName = repository.owner,
          repositoryName = repository.name,
          targetKey = targetKey,
          artifactId = payload.artifactId,
          verificationId = payload.verificationId,
          status = payload.status,
          suite = payload.suite,
          summary = payload.summary,
          buildId = payload.buildId,
          buildUrl = payload.buildUrl,
          createdAt = now,
          completedAt = completedAt
        )
        saveCDVerification(verification)(session)
        val updatedArtifact = CDVerificationRules.recompute(artifact, verifications :+ verification, now)
        saveCDArtifact(updatedArtifact)(session)
        respond(201, CDApi.verificationRecordResponse(updatedArtifact, verification))
    }
  }

  put("/api/cd/v1/repos/:owner/:repository/targets/:target/environments/:environment/state") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireReportingAccess(caller)
    requireJsonRequest()
    val targetKey = params("target")
    val environment = params("environment")
    requireTarget(repository, targetKey, session)
    requireConfiguredEnvironment(repository, targetKey, environment, session)
    val payload = parseOrHalt(CDApi.parseReportStateRequest(readBody()))
    val artifacts = loadCDArtifacts(repository.owner, repository.name, targetKey)(session)
    val artifact = payload.artifactId.map { artifactId =>
      artifacts
        .find(_.artifactId == artifactId)
        .getOrElse(haltJson(404, s"Artifact '$artifactId' is not registered for target '$targetKey'."))
    }
    val observedSha = (payload.observedSha, artifact) match {
      case (Some(sha), Some(value)) if !sha.equalsIgnoreCase(value.sourceSha) =>
        haltJson(409, s"Observed SHA $sha does not match artifact source SHA ${value.sourceSha}.")
      case (Some(sha), _) => Some(sha)
      case (None, Some(value)) => Some(value.sourceSha)
      case (None, None) => None
    }
    if ((payload.status == CDStatus.Current || payload.status == CDStatus.Deployed) &&
        payload.artifactId.isEmpty && observedSha.isEmpty) {
      haltJson(400, s"Status '${payload.status}' requires artifactId or observedSha.")
    }
    val existing = loadCDEnvironmentState(repository.owner, repository.name, targetKey, environment)(session)
    val previousArtifactId = payload.previousArtifactId.orElse {
      existing match {
        case Some(previous) if payload.artifactId.isDefined && previous.artifactId != payload.artifactId =>
          previous.artifactId
        case Some(previous) => previous.previousArtifactId
        case None => None
      }
    }
    val now = new Date()
    val state = CDEnvironmentState(
      userName = repository.owner,
      repositoryName = repository.name,
      targetKey = targetKey,
      environmentKey = environment,
      artifactId = payload.artifactId,
      observedSha = observedSha,
      status = payload.status,
      healthStatus = payload.healthStatus,
      previousArtifactId = previousArtifactId,
      checkedSha = payload.checkedSha,
      observedAt = Some(payload.observedAt.getOrElse(now)),
      updatedAt = now,
      note = payload.note
    )
    saveCDEnvironmentState(state)(session)
    respond(200, CDApi.stateResponse(state))
  }

  post("/api/cd/v1/repos/:owner/:repository/targets/:target/operations") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireReportingAccess(caller)
    requireJsonRequest()
    val targetKey = params("target")
    requireTarget(repository, targetKey, session)
    val payload = parseOrHalt(CDApi.parseRecordOperationRequest(readBody()))
    requireConfiguredEnvironment(repository, targetKey, payload.environment, session)
    val artifacts = loadCDArtifacts(repository.owner, repository.name, targetKey)(session)
    payload.requestedArtifactId.foreach { id =>
      if (!artifacts.exists(_.artifactId == id)) {
        haltJson(404, s"Artifact '$id' is not registered for target '$targetKey'.")
      }
    }
    payload.priorArtifactId.foreach { id =>
      if (!artifacts.exists(_.artifactId == id)) {
        haltJson(404, s"Artifact '$id' is not registered for target '$targetKey'.")
      }
    }
    val existing = loadCDOperation(repository.owner, repository.name, payload.operationId)(session)
    existing match {
      case Some(current) =>
        val sameIdentity =
          current.targetKey == targetKey &&
            current.environmentKey == payload.environment &&
            current.kind == payload.kind &&
            current.requestedArtifactId == payload.requestedArtifactId &&
            current.priorArtifactId == payload.priorArtifactId
        if (!sameIdentity) {
          haltJson(409, s"Operation '${payload.operationId}' is already recorded for a different operation.")
        }
        if (TerminalOperationStatuses.contains(current.status) && current.status != payload.status) {
          haltJson(409, s"Operation '${payload.operationId}' is already finished (${current.status}).")
        }
        val now = new Date()
        val updated = current.copy(
          status = payload.status,
          reason = payload.reason.orElse(current.reason),
          logUrl = payload.logUrl.orElse(current.logUrl),
          startedAt = payload.startedAt.orElse(current.startedAt).orElse(
            if (payload.status != CDStatus.OperationPending) Some(now) else None
          ),
          finishedAt = payload.finishedAt.orElse(current.finishedAt).orElse(
            if (TerminalOperationStatuses.contains(payload.status)) Some(now) else None
          ),
          updatedAt = now
        )
        if (CDActionPolicy.ActiveOperationStatuses.contains(updated.status)) {
          reserveCDEnvironmentLockForOperation(updated, now)(session) match {
            case Left(failure) => haltJson(failure.status, failure.message)
            case Right(_) => ()
          }
        }
        saveCDOperation(updated)(session)
        if (!CDActionPolicy.ActiveOperationStatuses.contains(updated.status)) {
          releaseCDOperationLock(updated)(session)
        }
        respond(200, CDApi.operationResponse(updated))
      case None =>
        val now = new Date()
        val operation = CDOperation(
          userName = repository.owner,
          repositoryName = repository.name,
          operationId = payload.operationId,
          targetKey = targetKey,
          environmentKey = payload.environment,
          kind = payload.kind,
          status = payload.status,
          requestedArtifactId = payload.requestedArtifactId,
          priorArtifactId = payload.priorArtifactId,
          actor = caller.claimedBy,
          reason = payload.reason,
          logUrl = payload.logUrl,
          requestedAt = payload.requestedAt.getOrElse(now),
          startedAt = payload.startedAt.orElse(
            if (payload.status != CDStatus.OperationPending) Some(now) else None
          ),
          finishedAt = payload.finishedAt.orElse(
            if (TerminalOperationStatuses.contains(payload.status)) Some(now) else None
          ),
          updatedAt = now,
          claimedBy = None
        )
        if (CDActionPolicy.ActiveOperationStatuses.contains(operation.status)) {
          reserveCDEnvironmentLockForOperation(operation, now)(session) match {
            case Left(failure) => haltJson(failure.status, failure.message)
            case Right(_) => ()
          }
        }
        saveCDOperation(operation)(session)
        respond(201, CDApi.operationResponse(operation))
    }
  }

  // -------------------------------------------------------------------------------------------
  // Controlled actions, cancellation and trusted dispatch
  // -------------------------------------------------------------------------------------------

  post("/api/cd/v1/repos/:owner/:repository/targets/:target/environments/:environment/actions") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireActionAccess(caller)
    requireJsonRequest()
    val targetKey = params("target")
    val environment = params("environment")
    requireTarget(repository, targetKey, session)
    requireConfiguredEnvironment(repository, targetKey, environment, session)
    val payload = parseOrHalt(CDApi.parseActionRequest(readBody()))
    val headerOperationId = Option(request.getHeader("Idempotency-Key")).map(_.trim).filter(_.nonEmpty)
    if (payload.operationId.isDefined && headerOperationId.exists(_ != payload.operationId.get)) {
      haltJson(400, "'operationId' and the Idempotency-Key header must match when both are provided.")
    }
    val operationId = payload.operationId.orElse(headerOperationId) match {
      case Some(raw) => parseOrHalt(CDApi.validateOperationId(raw))
      case None => UUID.randomUUID().toString
    }
    createCDAction(
      userName = repository.owner,
      repositoryName = repository.name,
      targetKey = targetKey,
      environmentKey = environment,
      kind = payload.kind,
      artifactId = payload.artifactId,
      expectedCurrentArtifactId = payload.expectedCurrentArtifactId,
      operationId = operationId,
      actor = caller.claimedBy,
      reason = payload.reason,
      confirmed = payload.confirmed
    )(session) match {
      case Left(failure) => haltJson(failure.status, failure.message)
      case Right(result) =>
        respond(if (result.replayed) 200 else 201, CDApi.operationResponse(result.operation))
    }
  }

  post("/api/cd/v1/repos/:owner/:repository/targets/:target/operations/:operationId/cancel") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireActionAccess(caller)
    requireJsonRequest()
    val targetKey = params("target")
    requireTarget(repository, targetKey, session)
    cancelCDOperation(repository.owner, repository.name, targetKey, params("operationId"))(session) match {
      case Left(failure) => haltJson(failure.status, failure.message)
      case Right(operation) => respond(200, CDApi.operationResponse(operation))
    }
  }

  post("/api/cd/v1/repos/:owner/:repository/dispatch/claim") {
    val session: Session = request2Session(request)
    val (repository, caller) = resolveApiContext(params("owner"), params("repository"), session)
    requireDispatchAccess(caller)
    requireJsonRequest()
    val rawBody = readBody()
    val payload =
      if (rawBody.trim.isEmpty) CDApi.DispatchClaimRequest(None, None)
      else parseOrHalt(CDApi.parseDispatchClaimRequest(rawBody))
    claimNextCDOperation(
      repository.owner,
      repository.name,
      payload.target,
      payload.environment,
      caller.claimedBy,
      new Date()
    )(session) match {
      case Some(claimed) => respond(200, CDApi.dispatchClaimResponse(claimed))
      case None =>
        response.setStatus(204)
        response.setContentType("application/json; charset=utf-8")
        ""
    }
  }

  // -------------------------------------------------------------------------------------------
  // Authentication/authorization
  // -------------------------------------------------------------------------------------------

  private def resolveApiContext(owner: String, repositoryName: String, session: Session): (RepositoryInfo, Caller) = {
    val repository = getRepository(owner, repositoryName)(session)
      .getOrElse(haltJson(404, s"Repository '$owner/$repositoryName' was not found."))
    Option(request.getHeader("X-CD-Token")).map(_.trim).filter(_.nonEmpty) match {
      case Some(rawToken) =>
        val token = findCDServiceTokenByHash(CDTokenAuth.hashToken(rawToken))(session)
          .filter(t => t.userName == repository.owner && t.repositoryName == repository.name)
          .getOrElse(haltJson(401, "Invalid or revoked CD service token for this repository."))
        touchCDServiceToken(token, new Date())(session)
        (repository, TokenCaller(token))
      case None =>
        val account = context.loginAccount
        if (!isReadable(repository.repository, account)(session)) {
          if (account.isEmpty) {
            haltJson(401, "Authentication is required to read this repository.")
          } else {
            haltJson(403, "You do not have permission to read this repository.")
          }
        }
        (repository, account.map(a => AccountCaller(a)).getOrElse(AnonymousCaller))
    }
  }

  private def requireReportingAccess(caller: Caller): Unit = {
    if (caller.isSiteAdmin || caller.scopes.contains(CDStatus.ScopeReport)) {
      ()
    } else if (caller.isAnonymous) {
      haltJson(401, "Authentication is required to report deployment data.")
    } else {
      haltJson(403, "Reporting requires a site administrator account or a service token with the 'report' scope.")
    }
  }

  private def requireActionAccess(caller: Caller): Unit = {
    if (caller.isSiteAdmin) {
      ()
    } else if (caller.isAnonymous) {
      haltJson(401, "Authentication is required to request operations.")
    } else {
      haltJson(403, "Deployment actions require a site administrator account.")
    }
  }

  private def requireDispatchAccess(caller: Caller): Unit = {
    if (caller.isSiteAdmin || caller.scopes.contains(CDStatus.ScopeDispatch)) {
      ()
    } else if (caller.isAnonymous) {
      haltJson(401, "Authentication is required to claim operations.")
    } else {
      haltJson(403, "Dispatching requires a site administrator account or a service token with the 'dispatch' scope.")
    }
  }

  // -------------------------------------------------------------------------------------------
  // Helpers
  // -------------------------------------------------------------------------------------------

  private def requireJsonRequest(): Unit = {
    val contentType = Option(request.getContentType).getOrElse("").toLowerCase
    if (!contentType.startsWith("application/json")) {
      haltJson(415, "Content-Type must be application/json.")
    }
  }

  private def readBody(): String = {
    if (request.getContentLength > MaxBodyBytes) {
      haltJson(413, "Request body is too large.")
    }
    val bytes = request.getInputStream.readAllBytes()
    if (bytes.length > MaxBodyBytes) {
      haltJson(413, "Request body is too large.")
    }
    new String(bytes, StandardCharsets.UTF_8)
  }

  private def parseOrHalt[T](result: Either[String, T]): T = {
    result match {
      case Right(value) => value
      case Left(message) => haltJson(400, message)
    }
  }

  private def requireTarget(repository: RepositoryInfo, targetKey: String, session: Session): CDTarget = {
    loadCDTarget(repository.owner, repository.name, targetKey)(session)
      .getOrElse(haltJson(404, s"Target '$targetKey' is not configured for this repository."))
  }

  private def requireConfiguredEnvironment(
    repository: RepositoryInfo,
    targetKey: String,
    environment: String,
    session: Session
  ): Unit = {
    val environments = loadCDEnvironmentKeys(repository.owner, repository.name, targetKey)(session)
    if (!environments.contains(environment)) {
      haltJson(400, s"Environment '$environment' is not configured for target '$targetKey'.")
    }
  }

  private def sameVerification(current: CDVerification, payload: CDApi.RecordVerificationRequest): Boolean = {
    current.artifactId == payload.artifactId &&
    current.status == payload.status &&
    current.suite == payload.suite &&
    current.summary == payload.summary &&
    current.buildId == payload.buildId &&
    current.buildUrl == payload.buildUrl &&
    payload.completedAt.forall(value => current.completedAt.contains(value))
  }

  private def haltJson(status: Int, message: String): Nothing = {
    response.setContentType("application/json; charset=utf-8")
    halt(status, CDApi.errorJson(message))
  }

  private def respond(status: Int, value: Any): String = {
    response.setStatus(status)
    response.setContentType("application/json; charset=utf-8")
    CDApi.toJson(value)
  }
}
