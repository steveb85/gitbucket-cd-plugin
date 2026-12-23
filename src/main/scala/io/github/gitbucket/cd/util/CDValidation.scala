package io.github.gitbucket.cd.util

object CDValidation {

  val KeyPattern = "^[a-z0-9][a-z0-9_-]{0,63}$".r
  val FilePathPattern = "^[A-Za-z0-9._/-]+$".r
  val ContextPattern = "^[A-Za-z0-9][A-Za-z0-9_./-]{0,99}$".r
  val MaxEnvironments = 20
  val MaxScriptLength = 100000
  val ActionKinds: Set[String] = Set(CDStatus.Deploy, CDStatus.Promote, CDStatus.Rollback)
  val ExecutorTypes: Set[String] = Set("script", "file")
  val ReservedTokenLabelPrefix = "run:"

  case class TargetInput(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    description: Option[String],
    environments: String
  )

  case class ValidatedTarget(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    description: Option[String],
    environments: Seq[String]
  )

  case class ConfigInput(
    executorType: String,
    executorValue: String,
    requiredContexts: String
  )

  case class ValidatedConfig(
    executorType: String,
    executorValue: String,
    requiredContexts: String,
    requiredContextsSeq: Seq[String]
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

  def parseRequiredContexts(value: String): Seq[String] = {
    Option(value)
      .getOrElse("")
      .split(",")
      .iterator
      .map(_.trim)
      .filter(_.nonEmpty)
      .toSeq
      .distinct
  }

  def validateServiceTokenLabel(value: String): Either[String, String] = {
    val label = Option(value).getOrElse("").trim
    if (label.isEmpty) {
      Left("Label is required.")
    } else if (label.length > 200) {
      Left("Label must be 200 characters or less.")
    } else if (label.toLowerCase(java.util.Locale.ROOT).startsWith(ReservedTokenLabelPrefix)) {
      Left("Labels starting with 'run:' are reserved for temporary run tokens.")
    } else {
      Right(label)
    }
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

    val environments = parseEnvironments(input.environments)
    if (environments.isEmpty) {
      errors += "At least one environment is required (comma-separated, e.g. sandpit, production)."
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
      Right(ValidatedTarget(targetKey, displayName, integrationRef, description, environments))
    }
  }

  def validateConfig(input: ConfigInput): Either[Seq[String], ValidatedConfig] = {
    val errors = scala.collection.mutable.ArrayBuffer.empty[String]

    val executorType = Option(input.executorType).getOrElse("").trim.toLowerCase
    if (!ExecutorTypes.contains(executorType)) {
      errors += "Executor type must be 'script' or 'file'."
    }

    val executorValue = Option(input.executorValue).getOrElse("").trim
    if (executorValue.isEmpty) {
      errors += "Script or file path is required."
    } else if (executorType == "script" && executorValue.length > MaxScriptLength) {
      errors += s"Inline script must be $MaxScriptLength characters or less."
    } else if (executorType == "file") {
      val validPath =
        executorValue.length <= 500 &&
          FilePathPattern.pattern.matcher(executorValue).matches() &&
          !executorValue.startsWith("/") &&
          !executorValue.split("/").contains("..")
      if (!validPath) {
        errors += "File executor value must be a repository-relative path using letters, digits, '.', '_', '-' and '/' without '..'."
      }
    }

    val contexts = parseRequiredContexts(input.requiredContexts)
    if (input.requiredContexts.length > 500) {
      errors += "Required status contexts must be 500 characters or less."
    }
    contexts.filterNot(ctx => ContextPattern.pattern.matcher(ctx).matches()).foreach { ctx =>
      errors += s"Required status context '$ctx' must start with a letter or digit and contain only letters, digits, '/', '.', '_' and '-' (max 100 characters)."
    }
    if (contexts.contains(CDStatus.StatusContext)) {
      errors += s"Required status contexts must not include '${CDStatus.StatusContext}' (the CD plugin's own status)."
    }

    if (errors.nonEmpty) {
      Left(errors.toSeq)
    } else {
      Right(ValidatedConfig(executorType, executorValue, contexts.mkString(","), contexts))
    }
  }
}
