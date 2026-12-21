package io.github.gitbucket.cd.util

import org.scalatest.funsuite.AnyFunSuite

class CDValidationSpec extends AnyFunSuite {

  import CDValidation._

  private def validInput(
    targetKey: String = "core-be",
    displayName: String = "Core BE",
    integrationRef: String = "staging",
    environments: String = "sandpit, production",
    description: Option[String] = Some("Core backend")
  ): TargetInput =
    TargetInput(targetKey, displayName, integrationRef, description, environments)

  test("accepts a valid target and trims/deduplicates environments") {
    val result = validate(validInput(environments = " sandpit, production ,, sandpit "))
    assert(result == Right(ValidatedTarget("core-be", "Core BE", "staging", Some("Core backend"), Seq("sandpit", "production"))))
  }

  test("rejects an invalid target key") {
    assert(validate(validInput(targetKey = "Core BE")).left.exists(_.exists(_.contains("Target key"))))
    assert(validate(validInput(targetKey = "../core")).isLeft)
    assert(validate(validInput(targetKey = "-core")).isLeft)
    assert(validate(validInput(targetKey = "")).isLeft)
  }

  test("requires a display name and integration ref") {
    assert(validate(validInput(displayName = " ")).left.exists(_.exists(_.contains("Display name"))))
    assert(validate(validInput(integrationRef = "")).left.exists(_.exists(_.contains("Integration ref"))))
    assert(validate(validInput(integrationRef = "staging branch")).left.exists(_.exists(_.contains("whitespace"))))
  }

  test("requires at least one valid environment") {
    assert(validate(validInput(environments = " , ")).left.exists(_.exists(_.contains("At least one environment"))))
    assert(validate(validInput(environments = "sandpit, LIVE")).left.exists(_.exists(_.contains("LIVE"))))
    val tooMany = (1 to 21).map(i => s"env$i").mkString(", ")
    assert(validate(validInput(environments = tooMany)).left.exists(_.exists(_.contains("at most"))))
  }

  test("ignores empty descriptions") {
    val result = validate(validInput(description = Some("  ")))
    assert(result.exists(_.description.isEmpty))
  }

  test("parseEnvironments trims, drops blanks and preserves first-seen order") {
    assert(parseEnvironments(" live, sandpit , live, ") == Seq("live", "sandpit"))
  }

  test("config validation accepts script and file executors with required contexts") {
    assert(validateConfig(ConfigInput("file", " scripts/ci/deploy.sh ", "gitbucket-ci")) ==
      Right(ValidatedConfig("file", "scripts/ci/deploy.sh", "gitbucket-ci", Seq("gitbucket-ci"))))
    val script = validateConfig(ConfigInput("script", "  echo deploy  ", " gitbucket-ci, ci/other , gitbucket-ci"))
    assert(script == Right(ValidatedConfig("script", "echo deploy", "gitbucket-ci,ci/other", Seq("gitbucket-ci", "ci/other"))))
    assert(validateConfig(ConfigInput("script", "echo ok", "")) == Right(ValidatedConfig("script", "echo ok", "", Nil)))
  }

  test("config validation rejects invalid executors, paths and contexts") {
    assert(validateConfig(ConfigInput("ci", "echo", "")).left.exists(_.exists(_.contains("Executor type"))))
    assert(validateConfig(ConfigInput("script", " ", "")).left.exists(_.exists(_.contains("required"))))
    assert(validateConfig(ConfigInput("file", "/etc/passwd", "")).isLeft)
    assert(validateConfig(ConfigInput("file", "../deploy.sh", "")).isLeft)
    assert(validateConfig(ConfigInput("file", "scripts/../deploy.sh", "")).isLeft)
    assert(validateConfig(ConfigInput("file", "scripts/my deploy.sh", "")).isLeft)
    assert(validateConfig(ConfigInput("script", "echo ok", "gitbucket-cd")).left.exists(_.exists(_.contains("own status"))))
    assert(validateConfig(ConfigInput("script", "echo ok", "bad context")).isLeft)
  }
}
