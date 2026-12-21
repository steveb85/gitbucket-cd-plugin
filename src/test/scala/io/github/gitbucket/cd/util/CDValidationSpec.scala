package io.github.gitbucket.cd.util

import org.scalatest.funsuite.AnyFunSuite

class CDValidationSpec extends AnyFunSuite {

  import CDValidation._

  private def validInput(
    targetKey: String = "core-be",
    displayName: String = "Core BE",
    integrationRef: String = "staging",
    adapter: String = "core-backend",
    environments: String = "sandpit, live",
    description: Option[String] = Some("Core backend")
  ): TargetInput =
    TargetInput(targetKey, displayName, integrationRef, adapter, environments, description)

  test("accepts a valid target and trims/deduplicates environments") {
    val result = validate(validInput(environments = " sandpit, live ,, sandpit "))
    assert(result == Right(ValidatedTarget("core-be", "Core BE", "staging", "core-backend", Seq("sandpit", "live"), Some("Core backend"))))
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
}
