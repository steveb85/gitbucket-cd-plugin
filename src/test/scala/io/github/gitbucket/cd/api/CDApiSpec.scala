package io.github.gitbucket.cd.api

import java.time.Instant
import java.util.Date

import io.github.gitbucket.cd.model._
import org.scalatest.funsuite.AnyFunSuite

class CDApiSpec extends AnyFunSuite {

  // ---------------------------------------------------------------------------------------------
  // Artifact registration
  // ---------------------------------------------------------------------------------------------

  test("register artifact request accepts valid input and normalizes strings") {
    val result = CDApi.parseRegisterArtifactRequest(
      """{
        |  "artifactId": " sha256:abc123 ",
        |  "sourceSha": "ABCDEF1234567",
        |  "releaseLabel": " v2.0.4 ",
        |  "buildId": " build-7 ",
        |  "buildUrl": "https://ci.example.com/build/7",
        |  "available": true
        |}""".stripMargin
    )
    assert(result == Right(CDApi.RegisterArtifactRequest(
      artifactId = "sha256:abc123",
      sourceSha = "abcdef1234567",
      releaseLabel = Some("v2.0.4"),
      buildId = Some("build-7"),
      buildUrl = Some("https://ci.example.com/build/7"),
      available = Some(true)
    )))
  }

  test("register artifact request defaults optional fields and normalizes empty strings to None") {
    val result = CDApi.parseRegisterArtifactRequest(
      """{"artifactId":"img-1","sourceSha":"abcdef1","releaseLabel":"","buildId":"  ","buildUrl":null}"""
    )
    assert(result == Right(CDApi.RegisterArtifactRequest("img-1", "abcdef1", None, None, None, None)))
  }

  test("register artifact request rejects invalid fields") {
    assert(CDApi.parseRegisterArtifactRequest("""{"artifactId":"has space","sourceSha":"abcdef1"}""").left.exists(_.contains("whitespace")))
    assert(CDApi.parseRegisterArtifactRequest("""{"artifactId":"img","sourceSha":"xyz"}""").left.exists(_.contains("hexadecimal")))
    assert(CDApi.parseRegisterArtifactRequest("""{"artifactId":"img","sourceSha":"abcdef1","buildUrl":"javascript:alert(1)"}""").left.exists(_.contains("http(s)")))
    assert(CDApi.parseRegisterArtifactRequest("""{"artifactId":"img","sourceSha":"abcdef1","available":"yes"}""").left.exists(_.contains("boolean")))
    assert(CDApi.parseRegisterArtifactRequest("""{"sourceSha":"abcdef1"}""").left.exists(_.contains("artifactId")))
    assert(CDApi.parseRegisterArtifactRequest("""{"artifactId":"img","sourceSha":"abcdef1","releaseLabel":"x"}""").isRight)
    assert(CDApi.parseRegisterArtifactRequest("[]").isLeft)
    assert(CDApi.parseRegisterArtifactRequest("{not json").isLeft)
    assert(CDApi.parseRegisterArtifactRequest("  ").isLeft)
  }

  // ---------------------------------------------------------------------------------------------
  // Verification evidence
  // ---------------------------------------------------------------------------------------------

  test("verification request accepts terminal evidence with source SHA binding") {
    val result = CDApi.parseRecordVerificationRequest(
      """{
        |  "artifactId": "sha256:abc123",
        |  "verificationId": "unit-123",
        |  "status": "VERIFIED",
        |  "sourceSha": "ABCDEF1234567",
        |  "suite": "unit",
        |  "summary": "42 passed",
        |  "buildId": "build-7",
        |  "completedAt": "2026-12-21T17:00:00Z"
        |}""".stripMargin
    )
    assert(result == Right(CDApi.RecordVerificationRequest(
      artifactId = "sha256:abc123",
      verificationId = "unit-123",
      status = "verified",
      sourceSha = "abcdef1234567",
      suite = Some("unit"),
      summary = Some("42 passed"),
      buildId = Some("build-7"),
      buildUrl = None,
      completedAt = Some(Date.from(Instant.parse("2026-12-21T17:00:00Z")))
    )))
  }

  test("verification request accepts an ISO timestamp with an offset") {
    val result = CDApi.parseRecordVerificationRequest(
      """{"artifactId":"img","verificationId":"v1","status":"failed","sourceSha":"abcdef1","completedAt":"2026-12-21T12:00:00-05:00"}"""
    )
    assert(result.exists(_.completedAt.contains(Date.from(Instant.parse("2026-12-21T17:00:00Z")))))
  }

  test("verification request rejects a completedAt for pending evidence and invalid status") {
    assert(CDApi.parseRecordVerificationRequest(
      """{"artifactId":"img","verificationId":"v1","status":"pending","sourceSha":"abcdef1","completedAt":"2026-12-21T17:00:00Z"}"""
    ).left.exists(_.contains("pending")))
    assert(CDApi.parseRecordVerificationRequest(
      """{"artifactId":"img","verificationId":"v1","status":"passed","sourceSha":"abcdef1"}"""
    ).left.exists(_.contains("must be one of")))
  }

  test("verification request requires artifactId, verificationId, sourceSha and valid date") {
    assert(CDApi.parseRecordVerificationRequest("""{"verificationId":"v1","status":"verified","sourceSha":"abcdef1"}""").left.exists(_.contains("artifactId")))
    assert(CDApi.parseRecordVerificationRequest("""{"artifactId":"img","status":"verified","sourceSha":"abcdef1"}""").left.exists(_.contains("verificationId")))
    assert(CDApi.parseRecordVerificationRequest("""{"artifactId":"img","verificationId":"v1","status":"verified"}""").left.exists(_.contains("sourceSha")))
    assert(CDApi.parseRecordVerificationRequest("""{"artifactId":"img","verificationId":"v1","status":"verified","sourceSha":"abcdef1","completedAt":"yesterday"}""").left.exists(_.contains("completedAt")))
  }

  // ---------------------------------------------------------------------------------------------
  // Environment state
  // ---------------------------------------------------------------------------------------------

  test("state report request accepts full and minimal payloads") {
    val full = CDApi.parseReportStateRequest(
      """{
        |  "status": "Current",
        |  "artifactId": "sha256:abc123",
        |  "observedSha": "ABCDEF1234567",
        |  "healthStatus": "Healthy",
        |  "previousArtifactId": "sha256:old",
        |  "checkedSha": "abcdef999",
        |  "observedAt": "2026-12-21T17:00:00Z",
        |  "note": " rollout checked "
        |}""".stripMargin
    )
    assert(full == Right(CDApi.ReportStateRequest(
      status = "current",
      artifactId = Some("sha256:abc123"),
      observedSha = Some("abcdef1234567"),
      healthStatus = Some("healthy"),
      previousArtifactId = Some("sha256:old"),
      checkedSha = Some("abcdef999"),
      observedAt = Some(Date.from(Instant.parse("2026-12-21T17:00:00Z"))),
      note = Some("rollout checked")
    )))
    val minimal = CDApi.parseReportStateRequest("""{"status":"unknown"}""")
    assert(minimal == Right(CDApi.ReportStateRequest("unknown", None, None, None, None, None, None, None)))
  }

  test("state report request rejects invalid status, health status and SHA") {
    assert(CDApi.parseReportStateRequest("""{"status":"current"}""").isRight)
    assert(CDApi.parseReportStateRequest("""{"status":"running"}""").left.exists(_.contains("must be one of")))
    assert(CDApi.parseReportStateRequest("""{"status":"current","healthStatus":"very bad!"}""").left.exists(_.contains("healthStatus")))
    assert(CDApi.parseReportStateRequest("""{"status":"current","observedSha":"nothex"}""").left.exists(_.contains("observedSha")))
  }

  // ---------------------------------------------------------------------------------------------
  // Operations
  // ---------------------------------------------------------------------------------------------

  test("operation request accepts a lifecycle update and normalizes fields") {
    val result = CDApi.parseRecordOperationRequest(
      """{
        |  "operationId": "op-123",
        |  "environment": " sandpit ",
        |  "kind": "Rollback",
        |  "status": "RUNNING",
        |  "requestedArtifactId": "sha256:old",
        |  "priorArtifactId": "sha256:new",
        |  "reason": " bad release ",
        |  "logUrl": "https://example.com/log",
        |  "requestedAt": "2026-12-21T17:00:00Z",
        |  "startedAt": "2026-12-21T17:01:00Z"
        |}""".stripMargin
    )
    assert(result == Right(CDApi.RecordOperationRequest(
      operationId = "op-123",
      environment = "sandpit",
      kind = "rollback",
      status = "running",
      requestedArtifactId = Some("sha256:old"),
      priorArtifactId = Some("sha256:new"),
      reason = Some("bad release"),
      logUrl = Some("https://example.com/log"),
      requestedAt = Some(Date.from(Instant.parse("2026-12-21T17:00:00Z"))),
      startedAt = Some(Date.from(Instant.parse("2026-12-21T17:01:00Z"))),
      finishedAt = None
    )))
  }

  test("operation request rejects invalid keys, kinds, statuses and timestamp order") {
    val base = """{"operationId":"op-1","environment":"sandpit","kind":"deploy","status":"running"}"""
    assert(CDApi.parseRecordOperationRequest(base).isRight)
    assert(CDApi.parseRecordOperationRequest(base.replace("sandpit", "Sandpit")).left.exists(_.contains("environment")))
    assert(CDApi.parseRecordOperationRequest(base.replace("deploy", "restart")).left.exists(_.contains("kind")))
    assert(CDApi.parseRecordOperationRequest(base.replace("running", "succeeded")).isRight)
    assert(CDApi.parseRecordOperationRequest(base.replace("running", "done")).left.exists(_.contains("status")))
    assert(CDApi.parseRecordOperationRequest(
      """{"operationId":"op-1","environment":"sandpit","kind":"deploy","status":"failed","requestedAt":"2026-12-21T17:00:00Z","startedAt":"2026-12-21T16:59:00Z"}"""
    ).left.exists(_.contains("startedAt")))
    assert(CDApi.parseRecordOperationRequest(
      """{"operationId":"op-1","environment":"sandpit","kind":"deploy","status":"failed","startedAt":"2026-12-21T17:02:00Z","finishedAt":"2026-12-21T17:01:00Z"}"""
    ).left.exists(_.contains("finishedAt")))
  }

  test("action request requires explicit confirmation, kind, artifact and expected current state") {
    val base =
      """{"kind":"promote","artifactId":"sha256:abc","expectedCurrentArtifactId":"sha256:old","confirmed":true,"operationId":"op-1","reason":" promote "}"""
    assert(CDApi.parseActionRequest(base) == Right(CDApi.ActionRequest(
      kind = "promote",
      artifactId = "sha256:abc",
      expectedCurrentArtifactId = Some("sha256:old"),
      confirmed = true,
      operationId = Some("op-1"),
      reason = Some("promote")
    )))
    assert(CDApi.parseActionRequest(base.replace("\"sha256:old\"", "null")).exists(_.expectedCurrentArtifactId.isEmpty))
    assert(CDApi.parseActionRequest(base.replace("\"sha256:old\"", "\"\"")).exists(_.expectedCurrentArtifactId.isEmpty))
    assert(CDApi.parseActionRequest(base.replace(",\"confirmed\":true", "")).left.exists(_.contains("confirmed")))
    assert(CDApi.parseActionRequest(base.replace("\"confirmed\":true", "\"confirmed\":false")).left.exists(_.contains("confirmed")))
    assert(CDApi.parseActionRequest(base.replace(",\"expectedCurrentArtifactId\":\"sha256:old\"", "")).left.exists(_.contains("expectedCurrentArtifactId")))
    assert(CDApi.parseActionRequest(base.replace("promote", "redeploy")).left.exists(_.contains("kind")))
    assert(CDApi.parseActionRequest(base.replace("\"op-1\"", "\"has space\"")).left.exists(_.contains("operationId")))
  }

  test("dispatch claim request filters are optional and validated") {
    assert(CDApi.parseDispatchClaimRequest("{}") == Right(CDApi.DispatchClaimRequest(None, None)))
    assert(CDApi.parseDispatchClaimRequest("""{"target":"core-be","environment":"sandpit"}""") ==
      Right(CDApi.DispatchClaimRequest(Some("core-be"), Some("sandpit"))))
    assert(CDApi.parseDispatchClaimRequest("""{"environment":"Sandpit"}""").left.exists(_.contains("environment")))
    assert(CDApi.parseDispatchClaimRequest("""{"target":"has space"}""").isLeft)
  }

  test("validateOperationId enforces non-empty whitespace-free values up to 64 characters") {
    assert(CDApi.validateOperationId(" op-1 ") == Right("op-1"))
    assert(CDApi.validateOperationId("has space").isLeft)
    assert(CDApi.validateOperationId("").isLeft)
    assert(CDApi.validateOperationId("x" * 65).isLeft)
  }

  // ---------------------------------------------------------------------------------------------
  // Response builders
  // ---------------------------------------------------------------------------------------------

  test("response builders format timestamps as ISO instants and keep optional fields") {
    val date = Date.from(Instant.parse("2026-12-21T17:00:00Z"))
    val target = CDTarget("root", "repo", "core-be", "Core BE", "staging", "core-backend", Some("desc"), 0, date, date)
    val targetJson = CDApi.targetResponse(target, Seq("sandpit", "live"))
    assert(targetJson.createdAt == "2026-12-21T17:00:00Z")
    assert(targetJson.environments == Seq("sandpit", "live"))

    val artifact = CDArtifact("root", "repo", "core-be", "sha256:abc", "abcdef1", Some("v1"), None, None, "verified", Some("42 passed"), Some(date), true, date, date)
    val artifactJson = CDApi.artifactResponse(artifact)
    assert(artifactJson.verifiedAt.contains("2026-12-21T17:00:00Z"))
    assert(artifactJson.verificationStatus == "verified")
    assert(artifactJson.buildId.isEmpty)

    val verification = CDVerification("root", "repo", "core-be", "sha256:abc", "unit", "verified", Some("unit"), Some("42 passed"), None, None, date, Some(date))
    val detail = CDApi.artifactDetailResponse(artifact, Seq(verification))
    assert(detail.verifications.head.completedAt.contains("2026-12-21T17:00:00Z"))
    assert(CDApi.verificationRecordResponse(artifact, verification).verification.verificationId == "unit")

    val state = CDEnvironmentState("root", "repo", "core-be", "sandpit", Some("sha256:abc"), Some("abcdef1"), "current", Some("healthy"), None, None, Some(date), date, None)
    assert(CDApi.stateResponse(state).observedAt.contains("2026-12-21T17:00:00Z"))

    val op = CDOperation("root", "repo", "op-1", "core-be", "sandpit", "deploy", "succeeded", Some("sha256:abc"), None, "root", Some("initial"), Some("https://example.com/log"), date, Some(date), Some(date), date, Some("token:t1 (dispatcher)"))
    val opJson = CDApi.operationResponse(op)
    assert(opJson.finishedAt.contains("2026-12-21T17:00:00Z"))
    assert(opJson.claimedBy.contains("token:t1 (dispatcher)"))
    assert(CDApi.toJson(Seq(targetJson)).startsWith("["))
    assert(CDApi.errorJson("bad").contains("bad"))
  }
}
