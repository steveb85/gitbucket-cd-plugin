package io.github.gitbucket.cd.api

import java.net.URI
import java.time.format.DateTimeFormatter
import java.time.{Instant, OffsetDateTime}
import java.util.Date

import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.util.{CDStatus, CDValidation}

import org.json4s._
import org.json4s.jackson.JsonMethods._
import org.json4s.jackson.Serialization

import scala.util.Try
import scala.util.control.NonFatal

object CDApi {

  implicit val formats: Formats = DefaultFormats

  case class ErrorResponse(message: String)

  case class RegisterArtifactRequest(
    artifactId: String,
    sourceSha: String,
    releaseLabel: Option[String],
    buildId: Option[String],
    buildUrl: Option[String],
    available: Option[Boolean]
  )

  case class RecordVerificationRequest(
    artifactId: String,
    verificationId: String,
    status: String,
    sourceSha: String,
    suite: Option[String],
    summary: Option[String],
    buildId: Option[String],
    buildUrl: Option[String],
    completedAt: Option[Date]
  )

  case class ReportStateRequest(
    status: String,
    artifactId: Option[String],
    observedSha: Option[String],
    healthStatus: Option[String],
    previousArtifactId: Option[String],
    checkedSha: Option[String],
    observedAt: Option[Date],
    note: Option[String]
  )

  case class RecordOperationRequest(
    operationId: String,
    environment: String,
    kind: String,
    status: String,
    requestedArtifactId: Option[String],
    priorArtifactId: Option[String],
    reason: Option[String],
    logUrl: Option[String],
    requestedAt: Option[Date],
    startedAt: Option[Date],
    finishedAt: Option[Date]
  )

  case class ActionRequest(
    kind: String,
    artifactId: String,
    expectedCurrentArtifactId: Option[String],
    confirmed: Boolean,
    operationId: Option[String],
    reason: Option[String]
  )

  case class DispatchClaimRequest(
    target: Option[String],
    environment: Option[String]
  )

  case class DispatchClaimResponse(
    operation: OperationResponse,
    target: TargetResponse,
    requestedArtifact: Option[ArtifactResponse],
    priorArtifact: Option[ArtifactResponse]
  )

  case class TargetResponse(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    adapter: String,
    description: Option[String],
    environments: Seq[String],
    createdAt: String,
    updatedAt: String
  )

  case class ArtifactResponse(
    artifactId: String,
    sourceSha: String,
    releaseLabel: Option[String],
    buildId: Option[String],
    buildUrl: Option[String],
    verificationStatus: String,
    verificationSummary: Option[String],
    verifiedAt: Option[String],
    available: Boolean,
    createdAt: String,
    updatedAt: String
  )

  case class VerificationResponse(
    artifactId: String,
    verificationId: String,
    status: String,
    suite: Option[String],
    summary: Option[String],
    buildId: Option[String],
    buildUrl: Option[String],
    createdAt: String,
    completedAt: Option[String]
  )

  case class ArtifactDetailResponse(
    artifact: ArtifactResponse,
    verifications: Seq[VerificationResponse]
  )

  case class VerificationRecordResponse(
    artifact: ArtifactResponse,
    verification: VerificationResponse
  )

  case class EnvironmentStateResponse(
    environment: String,
    artifactId: Option[String],
    observedSha: Option[String],
    status: String,
    healthStatus: Option[String],
    previousArtifactId: Option[String],
    checkedSha: Option[String],
    observedAt: Option[String],
    updatedAt: String,
    note: Option[String]
  )

  case class OperationResponse(
    operationId: String,
    environment: String,
    kind: String,
    status: String,
    requestedArtifactId: Option[String],
    priorArtifactId: Option[String],
    actor: String,
    reason: Option[String],
    logUrl: Option[String],
    requestedAt: String,
    startedAt: Option[String],
    finishedAt: Option[String],
    updatedAt: String,
    claimedBy: Option[String]
  )

  case class TargetDetailResponse(
    target: TargetResponse,
    states: Seq[EnvironmentStateResponse],
    artifacts: Seq[ArtifactDetailResponse],
    operations: Seq[OperationResponse]
  )

  private val HexShaPattern = "^[0-9a-fA-F]{7,64}$".r
  private val HealthStatusPattern = "^[a-z0-9][a-z0-9_-]{0,29}$".r

  private val VerificationStatuses = Set(
    CDStatus.Verified,
    CDStatus.VerificationFailed,
    CDStatus.VerificationPending
  )
  private val StateStatuses = Set(
    CDStatus.Current,
    CDStatus.Deployed,
    CDStatus.DeploymentPending,
    CDStatus.DeploymentFailed,
    CDStatus.RolledBack,
    CDStatus.Unknown
  )
  private val OperationStatuses = Set(
    CDStatus.OperationPending,
    CDStatus.OperationRunning,
    CDStatus.OperationSucceeded,
    CDStatus.OperationFailed
  )
  private val OperationKinds = Set(
    CDStatus.Deploy,
    CDStatus.Promote,
    CDStatus.Rollback
  )

  // -------------------------------------------------------------------------------------------
  // Request parsing and validation
  // -------------------------------------------------------------------------------------------

  def parseRegisterArtifactRequest(body: String): Either[String, RegisterArtifactRequest] = {
    for {
      obj <- parseJsonObject(body)
      artifactId <- requiredString(obj, "artifactId").flatMap(v => requireNoWhitespace(v, "artifactId", 255))
      sourceSha <- requiredString(obj, "sourceSha").flatMap(v => validateSha("sourceSha", v))
      releaseLabel <- optionalString(obj, "releaseLabel").flatMap(v => optionalTrimmed(v, "releaseLabel", 200))
      buildId <- optionalString(obj, "buildId").flatMap(v => optionalTrimmed(v, "buildId", 200))
      buildUrl <- optionalString(obj, "buildUrl").flatMap(v => optionalHttpUrl("buildUrl", v))
      available <- optionalBoolean(obj, "available")
    } yield RegisterArtifactRequest(artifactId, sourceSha, releaseLabel, buildId, buildUrl, available)
  }

  def parseRecordVerificationRequest(body: String): Either[String, RecordVerificationRequest] = {
    for {
      obj <- parseJsonObject(body)
      artifactId <- requiredString(obj, "artifactId").flatMap(v => requireNoWhitespace(v, "artifactId", 255))
      verificationId <- requiredString(obj, "verificationId").flatMap(v => requireNoWhitespace(v, "verificationId", 100))
      statusRaw <- requiredString(obj, "status")
      status <- enumValue("status", statusRaw, VerificationStatuses)
      sourceSha <- requiredString(obj, "sourceSha").flatMap(v => validateSha("sourceSha", v))
      suite <- optionalString(obj, "suite").flatMap(v => optionalTrimmed(v, "suite", 200))
      summary <- optionalString(obj, "summary").flatMap(v => optionalTrimmed(v, "summary", 1000))
      buildId <- optionalString(obj, "buildId").flatMap(v => optionalTrimmed(v, "buildId", 200))
      buildUrl <- optionalString(obj, "buildUrl").flatMap(v => optionalHttpUrl("buildUrl", v))
      completedAt <- optionalDate(obj, "completedAt")
      _ <-
        if (status == CDStatus.VerificationPending && completedAt.isDefined) {
          Left("'completedAt' must not be set for a pending verification.")
        } else {
          Right(())
        }
    } yield RecordVerificationRequest(
      artifactId,
      verificationId,
      status,
      sourceSha,
      suite,
      summary,
      buildId,
      buildUrl,
      completedAt
    )
  }

  def parseReportStateRequest(body: String): Either[String, ReportStateRequest] = {
    for {
      obj <- parseJsonObject(body)
      statusRaw <- requiredString(obj, "status")
      status <- enumValue("status", statusRaw, StateStatuses)
      artifactId <- optionalNoWhitespace(obj, "artifactId", 255)
      observedSha <- optionalSha(obj, "observedSha")
      healthStatus <- optionalString(obj, "healthStatus").flatMap(v => optionalHealthStatus(v))
      previousArtifactId <- optionalNoWhitespace(obj, "previousArtifactId", 255)
      checkedSha <- optionalSha(obj, "checkedSha")
      observedAt <- optionalDate(obj, "observedAt")
      note <- optionalString(obj, "note").flatMap(v => optionalTrimmed(v, "note", 1000))
    } yield ReportStateRequest(
      status,
      artifactId,
      observedSha,
      healthStatus,
      previousArtifactId,
      checkedSha,
      observedAt,
      note
    )
  }

  def parseRecordOperationRequest(body: String): Either[String, RecordOperationRequest] = {
    for {
      obj <- parseJsonObject(body)
      operationId <- requiredString(obj, "operationId").flatMap(v => requireNoWhitespace(v, "operationId", 64))
      environmentRaw <- requiredString(obj, "environment")
      environment <- validateKey("environment", environmentRaw)
      kindRaw <- requiredString(obj, "kind")
      kind <- enumValue("kind", kindRaw, OperationKinds)
      statusRaw <- requiredString(obj, "status")
      status <- enumValue("status", statusRaw, OperationStatuses)
      requestedArtifactId <- optionalNoWhitespace(obj, "requestedArtifactId", 255)
      priorArtifactId <- optionalNoWhitespace(obj, "priorArtifactId", 255)
      reason <- optionalString(obj, "reason").flatMap(v => optionalTrimmed(v, "reason", 1000))
      logUrl <- optionalString(obj, "logUrl").flatMap(v => optionalHttpUrl("logUrl", v))
      requestedAt <- optionalDate(obj, "requestedAt")
      startedAt <- optionalDate(obj, "startedAt")
      finishedAt <- optionalDate(obj, "finishedAt")
      _ <- validateTimeOrder(requestedAt, startedAt, finishedAt)
    } yield RecordOperationRequest(
      operationId,
      environment,
      kind,
      status,
      requestedArtifactId,
      priorArtifactId,
      reason,
      logUrl,
      requestedAt,
      startedAt,
      finishedAt
    )
  }

  def parseActionRequest(body: String): Either[String, ActionRequest] = {
    for {
      obj <- parseJsonObject(body)
      kindRaw <- requiredString(obj, "kind")
      kind <- enumValue("kind", kindRaw, OperationKinds)
      artifactId <- requiredString(obj, "artifactId").flatMap(v => requireNoWhitespace(v, "artifactId", 255))
      expectedCurrentArtifactId <- requiredNullableNoWhitespace(obj, "expectedCurrentArtifactId", 255)
      confirmed <- requiredBoolean(obj, "confirmed")
      _ <-
        if (!confirmed) Left("'confirmed' must be true; explicit confirmation is required.")
        else Right(())
      operationId <- optionalNoWhitespace(obj, "operationId", 64)
      reason <- optionalString(obj, "reason").flatMap(v => optionalTrimmed(v, "reason", 1000))
    } yield ActionRequest(kind, artifactId, expectedCurrentArtifactId, confirmed, operationId, reason)
  }

  def parseDispatchClaimRequest(body: String): Either[String, DispatchClaimRequest] = {
    for {
      obj <- parseJsonObject(body)
      target <- optionalKey(obj, "target")
      environment <- optionalKey(obj, "environment")
    } yield DispatchClaimRequest(target, environment)
  }

  def validateOperationId(raw: String): Either[String, String] = {
    requireNoWhitespace(raw, "operationId", 64)
  }

  // -------------------------------------------------------------------------------------------
  // Response construction
  // -------------------------------------------------------------------------------------------

  def targetResponse(target: CDTarget, environments: Seq[String]): TargetResponse = {
    TargetResponse(
      targetKey = target.targetKey,
      displayName = target.displayName,
      integrationRef = target.integrationRef,
      adapter = target.adapter,
      description = target.description,
      environments = environments,
      createdAt = iso(target.createdAt),
      updatedAt = iso(target.updatedAt)
    )
  }

  def artifactResponse(artifact: CDArtifact): ArtifactResponse = {
    ArtifactResponse(
      artifactId = artifact.artifactId,
      sourceSha = artifact.sourceSha,
      releaseLabel = artifact.releaseLabel,
      buildId = artifact.buildId,
      buildUrl = artifact.buildUrl,
      verificationStatus = artifact.verificationStatus,
      verificationSummary = artifact.verificationSummary,
      verifiedAt = artifact.verifiedAt.map(iso),
      available = artifact.available,
      createdAt = iso(artifact.createdAt),
      updatedAt = iso(artifact.updatedAt)
    )
  }

  def verificationResponse(verification: CDVerification): VerificationResponse = {
    VerificationResponse(
      artifactId = verification.artifactId,
      verificationId = verification.verificationId,
      status = verification.status,
      suite = verification.suite,
      summary = verification.summary,
      buildId = verification.buildId,
      buildUrl = verification.buildUrl,
      createdAt = iso(verification.createdAt),
      completedAt = verification.completedAt.map(iso)
    )
  }

  def artifactDetailResponse(artifact: CDArtifact, verifications: Seq[CDVerification]): ArtifactDetailResponse = {
    ArtifactDetailResponse(
      artifact = artifactResponse(artifact),
      verifications = verifications.map(verificationResponse)
    )
  }

  def verificationRecordResponse(artifact: CDArtifact, verification: CDVerification): VerificationRecordResponse = {
    VerificationRecordResponse(artifactResponse(artifact), verificationResponse(verification))
  }

  def stateResponse(state: CDEnvironmentState): EnvironmentStateResponse = {
    EnvironmentStateResponse(
      environment = state.environmentKey,
      artifactId = state.artifactId,
      observedSha = state.observedSha,
      status = state.status,
      healthStatus = state.healthStatus,
      previousArtifactId = state.previousArtifactId,
      checkedSha = state.checkedSha,
      observedAt = state.observedAt.map(iso),
      updatedAt = iso(state.updatedAt),
      note = state.note
    )
  }

  def operationResponse(operation: CDOperation): OperationResponse = {
    OperationResponse(
      operationId = operation.operationId,
      environment = operation.environmentKey,
      kind = operation.kind,
      status = operation.status,
      requestedArtifactId = operation.requestedArtifactId,
      priorArtifactId = operation.priorArtifactId,
      actor = operation.actor,
      reason = operation.reason,
      logUrl = operation.logUrl,
      requestedAt = iso(operation.requestedAt),
      startedAt = operation.startedAt.map(iso),
      finishedAt = operation.finishedAt.map(iso),
      updatedAt = iso(operation.updatedAt),
      claimedBy = operation.claimedBy
    )
  }

  def dispatchClaimResponse(
    claimed: io.github.gitbucket.cd.service.CDActionService.ClaimedOperation
  ): DispatchClaimResponse = {
    DispatchClaimResponse(
      operation = operationResponse(claimed.operation),
      target = targetResponse(claimed.target, claimed.targetEnvironments),
      requestedArtifact = claimed.requestedArtifact.map(artifactResponse),
      priorArtifact = claimed.priorArtifact.map(artifactResponse)
    )
  }

  def targetDetailResponse(
    target: CDTarget,
    environments: Seq[String],
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact],
    verifications: Seq[CDVerification],
    operations: Seq[CDOperation]
  ): TargetDetailResponse = {
    val verificationsByArtifact = verifications.groupBy(_.artifactId)
    TargetDetailResponse(
      target = targetResponse(target, environments),
      states = states.map(stateResponse),
      artifacts = artifacts.map { artifact =>
        artifactDetailResponse(
          artifact,
          verificationsByArtifact
            .getOrElse(artifact.artifactId, Nil)
            .sortBy(v => (v.createdAt.getTime, v.verificationId))
            .reverse
        )
      },
      operations = operations.map(operationResponse)
    )
  }

  def errorJson(message: String): String = Serialization.write(ErrorResponse(message))

  def toJson(value: Any): String = Serialization.write(value.asInstanceOf[AnyRef])

  // -------------------------------------------------------------------------------------------
  // Parsing helpers
  // -------------------------------------------------------------------------------------------

  def parseJsonObject(body: String): Either[String, JObject] = {
    if (Option(body).forall(_.trim.isEmpty)) {
      Left("Request body must be a JSON object.")
    } else {
      try {
        parse(body) match {
          case obj: JObject => Right(obj)
          case _ => Left("Request body must be a JSON object.")
        }
      } catch {
        case NonFatal(_) => Left("Request body is not valid JSON.")
      }
    }
  }

  private def rawField(obj: JObject, name: String): Option[JValue] = {
    obj.obj.find(_._1 == name).map(_._2)
  }

  private def field(obj: JObject, name: String): Option[JValue] = {
    rawField(obj, name).filterNot(v => v == JNothing || v == JNull)
  }

  private def requiredString(obj: JObject, name: String): Either[String, String] = {
    field(obj, name) match {
      case None => Left(s"'$name' is required.")
      case Some(JString(value)) => Right(value)
      case Some(_) => Left(s"'$name' must be a string.")
    }
  }

  private def optionalString(obj: JObject, name: String): Either[String, Option[String]] = {
    field(obj, name) match {
      case None => Right(None)
      case Some(JString(value)) => Right(Some(value))
      case Some(_) => Left(s"'$name' must be a string.")
    }
  }

  private def requiredBoolean(obj: JObject, name: String): Either[String, Boolean] = {
    rawField(obj, name) match {
      case None | Some(JNothing) | Some(JNull) => Left(s"'$name' is required.")
      case Some(JBool(value)) => Right(value)
      case Some(_) => Left(s"'$name' must be a boolean.")
    }
  }

  private def optionalBoolean(obj: JObject, name: String): Either[String, Option[Boolean]] = {
    field(obj, name) match {
      case None => Right(None)
      case Some(JBool(value)) => Right(Some(value))
      case Some(_) => Left(s"'$name' must be a boolean.")
    }
  }

  private def requiredNullableNoWhitespace(obj: JObject, name: String, maxLength: Int): Either[String, Option[String]] = {
    rawField(obj, name) match {
      case None | Some(JNothing) =>
        Left(s"'$name' is required (use null when there is no current artifact).")
      case Some(JNull) =>
        Right(None)
      case Some(JString(value)) if value.trim.isEmpty =>
        Right(None)
      case Some(JString(value)) =>
        requireNoWhitespace(value, name, maxLength).map(Some(_))
      case Some(_) =>
        Left(s"'$name' must be a string or null.")
    }
  }

  private def optionalDate(obj: JObject, name: String): Either[String, Option[Date]] = {
    optionalString(obj, name).flatMap {
      case None => Right(None)
      case Some(raw) if raw.trim.isEmpty => Left(s"'$name' must be an ISO-8601 timestamp with an offset or Z.")
      case Some(raw) => parseIsoDate(raw.trim).left.map(message => s"'$name' $message").map(Some(_))
    }
  }

  private def parseIsoDate(value: String): Either[String, Date] = {
    val parsed = Try(Date.from(Instant.parse(value))).toOption
      .orElse(Try(Date.from(OffsetDateTime.parse(value).toInstant)).toOption)
    parsed.toRight("must be an ISO-8601 timestamp with an offset or Z.")
  }

  private def requireNoWhitespace(value: String, name: String, maxLength: Int): Either[String, String] = {
    val v = value.trim
    if (v.isEmpty) {
      Left(s"'$name' is required.")
    } else if (v.length > maxLength) {
      Left(s"'$name' must be $maxLength characters or less.")
    } else if (v.exists(c => c.isWhitespace || c.isControl)) {
      Left(s"'$name' must not contain whitespace or control characters.")
    } else {
      Right(v)
    }
  }

  private def optionalNoWhitespace(obj: JObject, name: String, maxLength: Int): Either[String, Option[String]] = {
    optionalString(obj, name).flatMap {
      case None => Right(None)
      case Some(raw) if raw.trim.isEmpty => Right(None)
      case Some(raw) => requireNoWhitespace(raw, name, maxLength).map(Some(_))
    }
  }

  private def optionalTrimmed(value: Option[String], name: String, maxLength: Int): Either[String, Option[String]] = {
    value match {
      case None => Right(None)
      case Some(raw) =>
        val v = raw.trim
        if (v.isEmpty) {
          Right(None)
        } else if (v.length > maxLength) {
          Left(s"'$name' must be $maxLength characters or less.")
        } else {
          Right(Some(v))
        }
    }
  }

  private def validateSha(name: String, raw: String): Either[String, String] = {
    val v = raw.trim.toLowerCase
    if (HexShaPattern.pattern.matcher(v).matches()) {
      Right(v)
    } else {
      Left(s"'$name' must be a 7-64 character hexadecimal commit SHA.")
    }
  }

  private def optionalSha(obj: JObject, name: String): Either[String, Option[String]] = {
    optionalString(obj, name).flatMap {
      case None => Right(None)
      case Some(raw) if raw.trim.isEmpty => Right(None)
      case Some(raw) => validateSha(name, raw).map(Some(_))
    }
  }

  private def optionalKey(obj: JObject, name: String): Either[String, Option[String]] = {
    optionalString(obj, name).flatMap {
      case None => Right(None)
      case Some(raw) if raw.trim.isEmpty => Right(None)
      case Some(raw) => validateKey(name, raw).map(Some(_))
    }
  }

  private def validateKey(name: String, raw: String): Either[String, String] = {
    val v = raw.trim
    if (CDValidation.KeyPattern.pattern.matcher(v).matches()) {
      Right(v)
    } else {
      Left(s"'$name' must start with a lowercase letter or digit and contain only lowercase letters, digits, hyphens and underscores (max 64 characters).")
    }
  }

  private def enumValue(name: String, raw: String, allowed: Set[String]): Either[String, String] = {
    val v = raw.trim.toLowerCase
    if (allowed.contains(v)) {
      Right(v)
    } else {
      Left(s"'$name' must be one of: ${allowed.toSeq.sorted.mkString(", ")}.")
    }
  }

  private def optionalHealthStatus(value: Option[String]): Either[String, Option[String]] = {
    value match {
      case None => Right(None)
      case Some(raw) =>
        val v = raw.trim.toLowerCase
        if (v.isEmpty) {
          Right(None)
        } else if (HealthStatusPattern.pattern.matcher(v).matches()) {
          Right(Some(v))
        } else {
          Left("'healthStatus' must start with a lowercase letter or digit and contain only lowercase letters, digits, hyphens and underscores (max 30 characters).")
        }
    }
  }

  private def optionalHttpUrl(name: String, value: Option[String]): Either[String, Option[String]] = {
    optionalTrimmed(value, name, 500).flatMap {
      case None => Right(None)
      case Some(v) =>
        val valid = Try(new URI(v)).toOption.exists { uri =>
          Option(uri.getScheme).exists(s => s.equalsIgnoreCase("http") || s.equalsIgnoreCase("https")) &&
            Option(uri.getHost).exists(_.nonEmpty)
        }
        if (valid) Right(Some(v)) else Left(s"'$name' must be an absolute http(s) URL.")
    }
  }

  private def validateTimeOrder(
    requestedAt: Option[Date],
    startedAt: Option[Date],
    finishedAt: Option[Date]
  ): Either[String, Unit] = {
    if (requestedAt.exists(req => startedAt.exists(_.before(req)))) {
      Left("'startedAt' must not be before 'requestedAt'.")
    } else if (startedAt.exists(start => finishedAt.exists(_.before(start)))) {
      Left("'finishedAt' must not be before 'startedAt'.")
    } else if (requestedAt.exists(req => finishedAt.exists(_.before(req)))) {
      Left("'finishedAt' must not be before 'requestedAt'.")
    } else {
      Right(())
    }
  }

  private def iso(date: Date): String = DateTimeFormatter.ISO_INSTANT.format(date.toInstant)
}
