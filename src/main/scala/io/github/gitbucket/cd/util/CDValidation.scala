package io.github.gitbucket.cd.util

object CDValidation {

  val KeyPattern = "^[a-z0-9][a-z0-9_-]{0,63}$".r
  val MaxEnvironments = 20

  case class TargetInput(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    adapter: String,
    environments: String,
    description: Option[String]
  )

  case class ValidatedTarget(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    adapter: String,
    environments: Seq[String],
    description: Option[String]
  )

  def parseEnvironments(value: String): Seq[String] = {
    Option(value)
      .getOrElse("")
      .split(",")
      .iterator
      .map(_.trim)
      .filter(_.nonEmpty)
      .toSeq
      .distinct
  }

  def validate(input: TargetInput): Either[Seq[String], ValidatedTarget] = {
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]

    val targetKey = Option(input.targetKey).getOrElse("").trim
    if (!KeyPattern.pattern.matcher(targetKey).matches()) {
      errors += "Target key must start with a lowercase letter or digit and contain only lowercase letters, digits, hyphens and underscores (max 64 characters)."
    }

    val displayName = Option(input.displayName).getOrElse("").trim
    if (displayName.isEmpty) {
      errors += "Display name is required."
    } else if (displayName.length > 200) {
      errors += "Display name must be 200 characters or less."
    }

    val integrationRef = Option(input.integrationRef).getOrElse("").trim
    if (integrationRef.isEmpty) {
      errors += "Integration ref is required."
    } else if (integrationRef.exists(_.isWhitespace)) {
      errors += "Integration ref must not contain whitespace."
    } else if (integrationRef.length > 200) {
      errors += "Integration ref must be 200 characters or less."
    }

    val adapter = Option(input.adapter).getOrElse("").trim
    if (adapter.length > 200) {
      errors += "Adapter must be 200 characters or less."
    }

    val environments = parseEnvironments(input.environments)
    if (environments.isEmpty) {
      errors += "At least one environment is required (comma-separated, e.g. sandpit, live)."
    } else if (environments.length > MaxEnvironments) {
      errors += s"A target can have at most $MaxEnvironments environments."
    } else {
      environments.filterNot(env => KeyPattern.pattern.matcher(env).matches()).foreach { env =>
        errors += s"Environment '$env' must start with a lowercase letter or digit and contain only lowercase letters, digits, hyphens and underscores (max 64 characters)."
      }
    }

    val description = input.description.map(_.trim).filter(_.nonEmpty)
    description.foreach { value =>
      if (value.length > 1000) {
        errors += "Description must be 1000 characters or less."
      }
    }

    if (errors.nonEmpty) {
      Left(errors.toSeq)
    } else {
      Right(ValidatedTarget(targetKey, displayName, integrationRef, adapter, environments, description))
    }
  }
}
