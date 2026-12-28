package io.github.gitbucket.cd.view

import java.util.Date

import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.util.{CDActionPolicy, CDCompare, CDStatus}

case class EnvironmentStateView(
  environment: String,
  configured: Boolean,
  isKnown: Boolean,
  statusLabel: String,
  statusClass: String,
  artifactId: Option[String],
  artifactLabel: Option[String],
  observedSha: Option[String],
  shortSha: Option[String],
  observedAt: Option[Date],
  healthLabel: Option[String],
  previousArtifactId: Option[String],
  checkedSha: Option[String],
  note: Option[String],
  comparisonLabel: String,
  compactArtifactId: Option[String] = None,
  previousArtifactLabel: Option[String] = None,
  previousArtifactCompactId: Option[String] = None,
  healthClass: Option[String] = None,
  verificationLabel: Option[String] = None,
  verificationClass: Option[String] = None,
  comparisonClass: String = "label-default"
)

case class EnvironmentDriftView(
  label: String = "Not comparable",
  detail: Option[String] = None,
  cssClass: String = "label-default",
  title: String = "Not comparable"
)

case class ArtifactSummaryView(
  artifactId: String,
  label: String,
  shortSha: String,
  verificationLabel: String,
  verificationClass: String,
  available: Boolean,
  compactId: String = ""
)

case class TargetRowView(
  target: CDTarget,
  cells: Seq[EnvironmentStateView],
  latestArtifact: Option[ArtifactSummaryView],
  comparisonLabel: String,
  statusLabel: String,
  statusClass: String,
  shortStatusLabel: String = "",
  statusTitle: String = "",
  statusDetail: Option[String] = None,
  environmentDrift: EnvironmentDriftView = EnvironmentDriftView()
)

case class OverviewView(
  environments: Seq[String],
  rows: Seq[TargetRowView]
)

case class VerificationView(
  id: String,
  statusLabel: String,
  statusClass: String,
  suite: Option[String],
  summary: Option[String],
  buildId: Option[String],
  buildUrl: Option[String],
  createdAt: Date,
  completedAt: Option[Date]
)

case class ArtifactView(
  artifactId: String,
  releaseLabel: Option[String],
  sourceSha: String,
  shortSha: String,
  verificationLabel: String,
  verificationClass: String,
  verificationSummary: Option[String],
  verifiedAt: Option[Date],
  buildId: Option[String],
  buildUrl: Option[String],
  available: Boolean,
  eligibleForAction: Boolean,
  createdAt: Date,
  verifications: Seq[VerificationView],
  label: String = "",
  compactId: String = "",
  deployedIn: Seq[String] = Nil
)

case class OperationView(
  id: String,
  requestedAt: Date,
  startedAt: Option[Date],
  finishedAt: Option[Date],
  environment: String,
  kindLabel: String,
  statusLabel: String,
  statusClass: String,
  requestedArtifactId: Option[String],
  priorArtifactId: Option[String],
  actor: String,
  reason: Option[String],
  logUrl: Option[String],
  runNumber: Option[Int],
  isActive: Boolean,
  shortId: String = "",
  requestedArtifactLabel: Option[String] = None,
  requestedArtifactCompactId: Option[String] = None,
  priorArtifactLabel: Option[String] = None,
  priorArtifactCompactId: Option[String] = None
)

case class TargetDetailView(
  target: CDTarget,
  environments: Seq[EnvironmentStateView],
  artifacts: Seq[ArtifactView],
  operations: Seq[OperationView],
  environmentDrift: EnvironmentDriftView = EnvironmentDriftView()
)

object CDViews {

  val LabelSuccess = "label-success"
  val LabelDanger = "label-danger"
  val LabelWarning = "label-warning"
  val LabelInfo = "label-info"
  val LabelDefault = "label-default"

  def humanize(value: String): String = {
    val cleaned = Option(value).getOrElse("").trim.replace('_', ' ').replace('-', ' ')
    if (cleaned.isEmpty) {
      "Unknown"
    } else {
      cleaned.split("\\s+").map(_.capitalize).mkString(" ")
    }
  }

  def verificationLabel(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.Verified => "Verified"
    case CDStatus.VerificationFailed => "Failed"
    case CDStatus.VerificationPending => "Pending"
    case CDStatus.Unknown | "" => "Unknown"
    case other => humanize(other)
  }

  def verificationClass(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.Verified => LabelSuccess
    case CDStatus.VerificationFailed => LabelDanger
    case CDStatus.VerificationPending => LabelWarning
    case _ => LabelDefault
  }

  def environmentStatusLabel(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.Current | CDStatus.Deployed => "Deployed"
    case CDStatus.DeploymentPending => "Pending"
    case CDStatus.DeploymentFailed => "Failed"
    case CDStatus.RolledBack => "Rolled back"
    case CDStatus.Unknown | "" => "Unknown"
    case other => humanize(other)
  }

  def environmentStatusClass(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.Current | CDStatus.Deployed => LabelInfo
    case CDStatus.DeploymentFailed => LabelDanger
    case CDStatus.DeploymentPending => LabelWarning
    case CDStatus.RolledBack => LabelDefault
    case _ => LabelDefault
  }

  def healthBadgeClass(health: String): String = Option(health).getOrElse("").trim.toLowerCase match {
    case "healthy" | "ok" | "passing" | "ready" | "up" => LabelSuccess
    case "degraded" | "warning" | "warn" => LabelWarning
    case "unhealthy" | "failed" | "error" | "critical" | "down" => LabelDanger
    case _ => LabelDefault
  }

  def comparisonBadgeClass(result: CDCompare.Result): String = result match {
    case CDCompare.Counts(0, 0, _) => LabelSuccess
    case CDCompare.Counts(_, behind, _) if behind > 0 => LabelWarning
    case CDCompare.Counts(ahead, _, _) if ahead > 0 => LabelInfo
    case CDCompare.Diverged(_) => LabelWarning
    case _ => LabelDefault
  }

  def operationStatusLabel(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.OperationSucceeded => "Succeeded"
    case CDStatus.OperationFailed => "Failed"
    case CDStatus.OperationRunning => "Running"
    case CDStatus.OperationPending => "Pending"
    case CDStatus.RolledBack => "Rolled back"
    case CDStatus.OperationCanceled => "Canceled"
    case CDStatus.Unknown | "" => "Unknown"
    case other => humanize(other)
  }

  def operationStatusClass(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.OperationSucceeded => LabelSuccess
    case CDStatus.OperationFailed => LabelDanger
    case CDStatus.OperationRunning | CDStatus.OperationPending => LabelWarning
    case CDStatus.RolledBack => LabelInfo
    case CDStatus.OperationCanceled => LabelDefault
    case _ => LabelDefault
  }

  def artifactLabel(artifact: CDArtifact): String =
    displayArtifactLabel(artifact.artifactId, artifact.releaseLabel)

  /**
   * Primary human-readable artifact name: the reported release label when present, otherwise a
   * compact fallback instead of a long raw digest/artifact id.
   */
  def displayArtifactLabel(artifactId: String, releaseLabel: Option[String]): String = {
    releaseLabel.map(_.trim).filter(_.nonEmpty).getOrElse {
      val id = Option(artifactId).getOrElse("").trim
      if (id.startsWith("sha256:")) {
        val digest = id.drop("sha256:".length)
        if (digest.isEmpty) "Unknown artifact" else s"artifact ${digest.take(8)}"
      } else if (id.isEmpty) {
        "Unknown artifact"
      } else if (id.length <= 16) {
        id
      } else {
        s"artifact ${id.take(12)}…"
      }
    }
  }

  /** Secondary compact artifact id for display; full value belongs in a title/detail tooltip. */
  def compactArtifactId(artifactId: String): String = {
    val value = Option(artifactId).getOrElse("").trim
    if (value.startsWith("sha256:")) {
      val digest = value.drop("sha256:".length)
      if (digest.length <= 8) value else s"sha256:${digest.take(8)}…"
    } else if (value.length <= 16) {
      value
    } else {
      s"${value.take(12)}…"
    }
  }

  def compactOperationId(operationId: String): String = {
    val value = Option(operationId).getOrElse("").trim
    if (value.length <= 8) value else s"${value.take(8)}…"
  }

  def shortSha(sha: String): String = {
    val value = Option(sha).getOrElse("")
    if (value.length > 7) value.take(7) else value
  }

  def overview(
    targets: Seq[CDTarget],
    environmentsByTarget: Map[String, Seq[String]],
    environments: Seq[String],
    states: Seq[CDEnvironmentState],
    artifactsByTarget: Map[String, Seq[CDArtifact]],
    compare: (String, String) => CDCompare.Result
  ): OverviewView = {
    val rows = targets.map { target =>
      val targetEnvironments = environmentsByTarget.getOrElse(target.targetKey, Nil)
      val targetStates = states.filter(_.targetKey == target.targetKey)
      val targetArtifacts = artifactsByTarget.getOrElse(target.targetKey, Nil)

      val cells = environments.map { environment =>
        if (!targetEnvironments.contains(environment)) {
          EnvironmentStateView(
            environment = environment,
            configured = false,
            isKnown = false,
            statusLabel = "Not configured",
            statusClass = LabelDefault,
            artifactId = None,
            artifactLabel = None,
            observedSha = None,
            shortSha = None,
            observedAt = None,
            healthLabel = None,
            previousArtifactId = None,
            checkedSha = None,
            note = None,
            comparisonLabel = ""
          )
        } else {
          environmentStateView(
            target,
            environment,
            targetStates.find(_.environmentKey == environment),
            targetArtifacts,
            compare
          )
        }
      }

      val latest = targetArtifacts.sortBy(a => (a.createdAt.getTime, a.artifactId)).lastOption
      val compareSha = latestDeployedSha(targetEnvironments, targetStates, targetArtifacts)
        .orElse(latest.map(_.sourceSha))
      val comparisonLabel = compareSha
        .map(sha => compare(sha, target.integrationRef).label)
        .getOrElse(CDCompare.Unknown.label)
      val (statusLabel, statusClass) = targetStatus(latest, targetEnvironments, targetStates, targetArtifacts)
      val rolloutDetail = targetRolloutDetail(latest, targetEnvironments, targetStates, targetArtifacts)
      val statusTitle = rolloutDetail.map(detail => s"$statusLabel — $detail").getOrElse(statusLabel)
      val environmentDrift = buildEnvironmentDrift(target, targetEnvironments, targetStates, targetArtifacts, compare)

      TargetRowView(
        target = target,
        cells = cells,
        latestArtifact = latest.map(artifactSummary),
        comparisonLabel = comparisonLabel,
        statusLabel = statusLabel,
        statusClass = statusClass,
        shortStatusLabel = targetStatusShortLabel(statusLabel),
        statusTitle = statusTitle,
        statusDetail = rolloutDetail,
        environmentDrift = environmentDrift
      )
    }
    OverviewView(environments, rows)
  }

  def detail(
    target: CDTarget,
    targetEnvironments: Seq[String],
    targetStates: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact],
    verifications: Seq[CDVerification],
    operations: Seq[CDOperation],
    compare: (String, String) => CDCompare.Result
  ): TargetDetailView = {
    val targetScopedStates = targetStates.filter(_.targetKey == target.targetKey)
    val environments = targetEnvironments.map { environment =>
      environmentStateView(
        target,
        environment,
        targetScopedStates.find(_.environmentKey == environment),
        artifacts,
        compare
      )
    }
    val verificationsByArtifact = verifications.groupBy(_.artifactId)
    val deployedInByArtifact = targetEnvironments.map { environment =>
      environment -> targetScopedStates
        .find(_.environmentKey == environment)
        .flatMap(_.artifactId)
    }.flatMap { case (environment, artifactId) =>
      artifactId.map(_ -> environment)
    }.groupBy(_._1).view.mapValues(_.map(_._2).distinct).toMap
    val artifactViews = artifacts
      .sortBy(a => (a.createdAt.getTime, a.artifactId))
      .reverse
      .map { artifact =>
        ArtifactView(
          artifactId = artifact.artifactId,
          releaseLabel = artifact.releaseLabel,
          sourceSha = artifact.sourceSha,
          shortSha = shortSha(artifact.sourceSha),
          verificationLabel = verificationLabel(artifact.verificationStatus),
          verificationClass = verificationClass(artifact.verificationStatus),
          verificationSummary = artifact.verificationSummary,
          verifiedAt = artifact.verifiedAt,
          buildId = artifact.buildId,
          buildUrl = safeUrl(artifact.buildUrl),
          available = artifact.available,
          eligibleForAction = artifact.available && artifact.verificationStatus.trim.toLowerCase == CDStatus.Verified,
          createdAt = artifact.createdAt,
          verifications = verificationsByArtifact
            .getOrElse(artifact.artifactId, Nil)
            .sortBy(v => (v.createdAt.getTime, v.verificationId))
            .reverse
            .map(verificationView),
          label = displayArtifactLabel(artifact.artifactId, artifact.releaseLabel),
          compactId = compactArtifactId(artifact.artifactId),
          deployedIn = deployedInByArtifact.getOrElse(artifact.artifactId, Nil)
        )
      }
    val artifactsById = artifacts.map(artifact => artifact.artifactId -> artifact).toMap
    val operationViews = operations
      .filter(_.targetKey == target.targetKey)
      .sortBy(o => (o.requestedAt.getTime, o.operationId))
      .reverse
      .map(operationView(_, artifactsById))
    val environmentDrift = buildEnvironmentDrift(target, targetEnvironments, targetScopedStates, artifacts, compare)
    TargetDetailView(target, environments, artifactViews, operationViews, environmentDrift)
  }

  private def environmentStateView(
    target: CDTarget,
    environment: String,
    state: Option[CDEnvironmentState],
    artifacts: Seq[CDArtifact],
    compare: (String, String) => CDCompare.Result
  ): EnvironmentStateView = {
    state match {
      case None =>
        EnvironmentStateView(
          environment = environment,
          configured = true,
          isKnown = false,
          statusLabel = "Unknown",
          statusClass = LabelDefault,
          artifactId = None,
          artifactLabel = None,
          observedSha = None,
          shortSha = None,
          observedAt = None,
          healthLabel = None,
          previousArtifactId = None,
          checkedSha = None,
          note = None,
          comparisonLabel = CDCompare.Unknown.label
        )
      case Some(value) =>
        val artifact = value.artifactId.flatMap(id => artifacts.find(_.artifactId == id))
        val label = value.artifactId.map(id => artifact.map(artifactLabel).getOrElse(displayArtifactLabel(id, None)))
        val previousLabel = value.previousArtifactId.map { id =>
          artifacts.find(_.artifactId == id).map(artifactLabel).getOrElse(displayArtifactLabel(id, None))
        }
        val sha = value.observedSha.orElse(artifact.map(_.sourceSha))
        val comparisonResult = sha
          .map(value => compare(value, target.integrationRef))
          .getOrElse(CDCompare.Unknown)
        val health = value.healthStatus.map(_.trim).filter(_.nonEmpty)
        EnvironmentStateView(
          environment = environment,
          configured = true,
          isKnown = true,
          statusLabel = environmentStatusLabel(value.status),
          statusClass = environmentStatusClass(value.status),
          artifactId = value.artifactId,
          artifactLabel = label,
          observedSha = sha,
          shortSha = sha.map(shortSha),
          observedAt = value.observedAt,
          healthLabel = Some(health.map(humanize).getOrElse("Unknown")),
          previousArtifactId = value.previousArtifactId,
          checkedSha = value.checkedSha,
          note = value.note.map(_.trim).filter(_.nonEmpty),
          comparisonLabel = comparisonResult.label,
          compactArtifactId = value.artifactId.map(compactArtifactId),
          previousArtifactLabel = previousLabel,
          previousArtifactCompactId = value.previousArtifactId.map(compactArtifactId),
          healthClass = Some(health.map(healthBadgeClass).getOrElse(LabelDefault)),
          verificationLabel = Some(artifact.map(a => verificationLabel(a.verificationStatus)).getOrElse(verificationLabel(CDStatus.Unknown))),
          verificationClass = Some(artifact.map(a => verificationClass(a.verificationStatus)).getOrElse(LabelDefault)),
          comparisonClass = comparisonBadgeClass(comparisonResult)
        )
    }
  }

  private def latestDeployedSha(
    targetEnvironments: Seq[String],
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact]
  ): Option[String] = {
    val relevant = states
      .filter(s => targetEnvironments.contains(s.environmentKey))
      .sortBy(_.observedAt.map(_.getTime).getOrElse(Long.MinValue))
    relevant
      .flatMap { state =>
        state.observedSha.orElse(
          state.artifactId.flatMap(id => artifacts.find(_.artifactId == id).map(_.sourceSha))
        )
      }
      .lastOption
  }

  private def artifactSummary(artifact: CDArtifact): ArtifactSummaryView = {
    ArtifactSummaryView(
      artifactId = artifact.artifactId,
      label = artifactLabel(artifact),
      shortSha = shortSha(artifact.sourceSha),
      verificationLabel = verificationLabel(artifact.verificationStatus),
      verificationClass = verificationClass(artifact.verificationStatus),
      available = artifact.available,
      compactId = compactArtifactId(artifact.artifactId)
    )
  }

  private def capitalizeValue(value: String): String =
    if (value.isEmpty) value else s"${value.head.toUpper}${value.tail}"

  private def displayEnvironments(environments: Seq[String]): String = environments match {
    case Nil => ""
    case single :: Nil => single
    case _ => s"${environments.init.mkString(", ")} and ${environments.last}"
  }

  private def rolloutEnvironmentDetail(
    environment: String,
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact]
  ): String = {
    val displayEnvironment = capitalizeValue(environment)
    states.find(_.environmentKey == environment) match {
      case None =>
        s"$displayEnvironment has no reported state"
      case Some(state) =>
        val stateStatus = Option(state.status).getOrElse("").trim.toLowerCase
        if (stateStatus == CDStatus.DeploymentFailed) {
          s"$displayEnvironment failed"
        } else if (stateStatus == CDStatus.DeploymentPending) {
          s"$displayEnvironment pending"
        } else {
          state.artifactId match {
            case Some(id) =>
              val label = artifacts.find(_.artifactId == id).map(artifactLabel).getOrElse(displayArtifactLabel(id, None))
              s"$displayEnvironment is on $label"
            case None =>
              s"$displayEnvironment has no reported artifact"
          }
        }
    }
  }

  private def commitCountWord(count: Int): String = if (count == 1) "commit" else "commits"

  private def stateSourceSha(state: CDEnvironmentState, artifacts: Seq[CDArtifact]): Option[String] =
    state.observedSha.map(_.trim).filter(_.nonEmpty)
      .orElse(state.artifactId.flatMap(id => artifacts.find(_.artifactId == id).map(_.sourceSha.trim).filter(_.nonEmpty)))

  private def stateMatchesArtifact(
    state: CDEnvironmentState,
    artifact: CDArtifact,
    artifacts: Seq[CDArtifact]
  ): Boolean = {
    val sameArtifactId = state.artifactId.contains(artifact.artifactId)
    val sameSourceSha = stateSourceSha(state, artifacts).exists(_.equalsIgnoreCase(artifact.sourceSha.trim))
    sameArtifactId || sameSourceSha
  }

  private def environmentSourceSha(
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact],
    environment: String
  ): Option[String] =
    states.find(_.environmentKey == environment).flatMap(state => stateSourceSha(state, artifacts))

  private def buildEnvironmentDrift(
    target: CDTarget,
    targetEnvironments: Seq[String],
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact],
    compare: (String, String) => CDCompare.Result
  ): EnvironmentDriftView = {
    if (targetEnvironments.size < 2) {
      EnvironmentDriftView(
        label = "Not comparable",
        detail = Some("Fewer than two environments"),
        cssClass = LabelDefault,
        title = "Environment drift requires at least two configured environments"
      )
    } else {
      val lowerEnvironment = targetEnvironments.head
      val upperEnvironment = targetEnvironments.last
      val lowerName = capitalizeValue(lowerEnvironment)
      val upperName = capitalizeValue(upperEnvironment)
      val lowerSha = environmentSourceSha(states, artifacts, lowerEnvironment)
      val upperSha = environmentSourceSha(states, artifacts, upperEnvironment)
      val missing = Seq(
        if (upperSha.isEmpty) Some(s"$upperName has no reported commit") else None,
        if (lowerSha.isEmpty) Some(s"$lowerName has no reported commit") else None
      ).flatten
      if (missing.nonEmpty) {
        val detail = missing.mkString("; ")
        EnvironmentDriftView("Not comparable", Some(detail), LabelDefault, s"Not comparable: $detail")
      } else {
        val upper = upperSha.get
        val lower = lowerSha.get
        val result =
          if (upper.equalsIgnoreCase(lower)) CDCompare.Counts(0, 0, lower)
          else compare(upper, lower)
        result match {
          case CDCompare.Counts(0, 0, _) =>
            EnvironmentDriftView(
              s"$upperName matches $lowerName",
              None,
              LabelSuccess,
              s"$upperName and $lowerName are on the same source commit"
            )
          case CDCompare.Counts(0, behind, _) =>
            val label = s"$upperName is $behind ${commitCountWord(behind)} behind $lowerName"
            EnvironmentDriftView(label, None, LabelWarning, label)
          case CDCompare.Counts(ahead, 0, _) =>
            val label = s"$upperName is $ahead ${commitCountWord(ahead)} ahead of $lowerName"
            EnvironmentDriftView(label, None, LabelInfo, label)
          case CDCompare.Counts(ahead, behind, _) =>
            val detail = s"$ahead ${commitCountWord(ahead)} ahead, $behind ${commitCountWord(behind)} behind"
            EnvironmentDriftView(
              s"$upperName and $lowerName diverged",
              Some(detail),
              LabelWarning,
              s"$upperName and $lowerName diverged ($detail)"
            )
          case CDCompare.Diverged(_) =>
            EnvironmentDriftView(
              s"$upperName and $lowerName diverged",
              Some("no common history"),
              LabelWarning,
              s"$upperName and $lowerName diverged (no common history)"
            )
          case CDCompare.Unknown =>
            EnvironmentDriftView(
              "Not comparable",
              Some("commits could not be compared"),
              LabelDefault,
              s"Not comparable: could not compare $upperName and $lowerName"
            )
        }
      }
    }
  }

  private def targetRolloutDetail(
    latest: Option[CDArtifact],
    targetEnvironments: Seq[String],
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact]
  ): Option[String] = {
    latest.flatMap { artifact =>
      if (artifact.verificationStatus.trim.toLowerCase == CDStatus.Verified) {
        val deployedTo = targetEnvironments.filter { environment =>
          states.exists(state =>
            state.environmentKey == environment && stateMatchesArtifact(state, artifact, artifacts)
          )
        }
        if (deployedTo.isEmpty) {
          Some("Not reported in any environment")
        } else if (deployedTo.size == targetEnvironments.size) {
          Some(s"Deployed to ${displayEnvironments(targetEnvironments)}")
        } else {
          val others = targetEnvironments.filterNot(deployedTo.contains)
          Some(others.map(environment => rolloutEnvironmentDetail(environment, states, artifacts)).mkString(", "))
        }
      } else {
        None
      }
    }
  }

  private def targetStatus(
    latest: Option[CDArtifact],
    targetEnvironments: Seq[String],
    states: Seq[CDEnvironmentState],
    artifacts: Seq[CDArtifact]
  ): (String, String) = {
    latest match {
      case Some(artifact) =>
        artifact.verificationStatus.trim.toLowerCase match {
          case CDStatus.Verified =>
            val deployedTo = targetEnvironments.filter { environment =>
              states.exists(state =>
                state.environmentKey == environment && stateMatchesArtifact(state, artifact, artifacts)
              )
            }
            if (deployedTo.isEmpty) {
              ("Verified candidate available", LabelInfo)
            } else if (deployedTo.size == targetEnvironments.size) {
              ("Newest artifact deployed to all environments", LabelSuccess)
            } else {
              (s"Newest artifact deployed to ${deployedTo.mkString(", ")} only", LabelInfo)
            }
          case CDStatus.VerificationFailed => ("Newest artifact failed verification", LabelDanger)
          case CDStatus.VerificationPending => ("Newest artifact verification pending", LabelWarning)
          case _ => ("Newest artifact verification unknown", LabelDefault)
        }
      case None =>
        val relevant = states.filter(s => targetEnvironments.contains(s.environmentKey))
        if (relevant.isEmpty) {
          ("Unknown", LabelDefault)
        } else if (relevant.exists(_.status.trim.toLowerCase == CDStatus.DeploymentFailed)) {
          ("Deployment failed", LabelDanger)
        } else if (relevant.forall { s =>
          val status = s.status.trim.toLowerCase
          status == CDStatus.Current || status == CDStatus.Deployed
        }) {
          ("Environments deployed", LabelInfo)
        } else {
          ("State reported", LabelInfo)
        }
    }
  }

  private def verificationView(verification: CDVerification): VerificationView = {
    VerificationView(
      id = verification.verificationId,
      statusLabel = verificationLabel(verification.status),
      statusClass = verificationClass(verification.status),
      suite = verification.suite.filter(_.trim.nonEmpty),
      summary = verification.summary.filter(_.trim.nonEmpty),
      buildId = verification.buildId.filter(_.trim.nonEmpty),
      buildUrl = safeUrl(verification.buildUrl),
      createdAt = verification.createdAt,
      completedAt = verification.completedAt
    )
  }

  private def operationView(operation: CDOperation, artifactsById: Map[String, CDArtifact]): OperationView = {
    def resolveArtifact(id: Option[String]): (Option[String], Option[String]) =
      id.map { value =>
        val label = artifactsById.get(value).map(artifactLabel).getOrElse(displayArtifactLabel(value, None))
        (Some(label), Some(compactArtifactId(value)))
      }.getOrElse((None, None))
    val (requestedLabel, requestedCompact) = resolveArtifact(operation.requestedArtifactId)
    val (priorLabel, priorCompact) = resolveArtifact(operation.priorArtifactId)
    OperationView(
      id = operation.operationId,
      requestedAt = operation.requestedAt,
      startedAt = operation.startedAt,
      finishedAt = operation.finishedAt,
      environment = operation.environmentKey,
      kindLabel = humanize(operation.kind),
      statusLabel = operationStatusLabel(operation.status),
      statusClass = operationStatusClass(operation.status),
      requestedArtifactId = operation.requestedArtifactId,
      priorArtifactId = operation.priorArtifactId,
      actor = operation.actor,
      reason = operation.reason.map(_.trim).filter(_.nonEmpty),
      logUrl = safeUrl(operation.logUrl),
      runNumber = operation.runNumber,
      isActive = CDActionPolicy.ActiveOperationStatuses.contains(operation.status),
      shortId = compactOperationId(operation.operationId),
      requestedArtifactLabel = requestedLabel,
      requestedArtifactCompactId = requestedCompact,
      priorArtifactLabel = priorLabel,
      priorArtifactCompactId = priorCompact
    )
  }

  /**
   * Only absolute HTTP(S) links are rendered as anchors, so reported metadata cannot inject
   * other URL schemes into the UI.
   */
  private def safeUrl(value: Option[String]): Option[String] = {
    value.map(_.trim).filter(value => value.startsWith("http://") || value.startsWith("https://"))
  }

  def runStatusLabel(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.RunWaiting => "Waiting for checks"
    case CDStatus.RunQueued => "Queued"
    case CDStatus.RunRunning => "Running"
    case CDStatus.RunSuccess => "Success"
    case CDStatus.RunFailure => "Failure"
    case CDStatus.RunCanceled => "Canceled"
    case other if other.isEmpty => "Unknown"
    case other => humanize(other)
  }

  def runStatusClass(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.RunSuccess => LabelSuccess
    case CDStatus.RunFailure => LabelDanger
    case CDStatus.RunCanceled => LabelDefault
    case CDStatus.RunWaiting | CDStatus.RunQueued | CDStatus.RunRunning => LabelWarning
    case _ => LabelDefault
  }

  def runStatusBadgeClass(status: String): String = Option(status).getOrElse("").trim.toLowerCase match {
    case CDStatus.RunSuccess => "bg-green"
    case CDStatus.RunFailure => "bg-red"
    case CDStatus.RunCanceled => "bg-gray"
    case CDStatus.RunWaiting | CDStatus.RunQueued | CDStatus.RunRunning => "bg-yellow"
    case _ => "bg-gray"
  }

  def runTriggerLabel(triggerType: String): String = humanize(triggerType)

  def runActionLabel(action: String): String = humanize(action)

  def isoInstant(date: Date): String = date.toInstant.toString

  private def normalized(value: String): String =
    Option(value).getOrElse("").trim.toLowerCase(java.util.Locale.ROOT)

  def iconTextClass(labelClass: String): String = Option(labelClass).getOrElse("") match {
    case LabelSuccess => "text-success"
    case LabelDanger => "text-danger"
    case LabelWarning => "text-warning"
    case LabelInfo => "text-info"
    case _ => "text-muted"
  }

  def environmentStatusIcon(statusLabel: String): String = normalized(statusLabel) match {
    case "deployed" | "current" => "octicon-check"
    case "pending" => "octicon-clock"
    case "failed" => "octicon-x"
    case "rolled back" | "rolled_back" => "octicon-reply"
    case _ => "octicon-question"
  }

  def healthIcon(healthLabel: String): String = normalized(healthLabel) match {
    case "healthy" | "ok" | "passing" | "ready" | "up" => "octicon-heart"
    case "degraded" | "warning" | "warn" | "unhealthy" | "failed" | "error" | "critical" | "down" => "octicon-alert"
    case _ => "octicon-question"
  }

  def verificationIcon(statusLabel: String): String = normalized(statusLabel) match {
    case "verified" => "octicon-verified"
    case "failed" => "octicon-x"
    case "pending" => "octicon-clock"
    case _ => "octicon-question"
  }

  def comparisonIcon(comparisonLabel: String): String = {
    val value = normalized(comparisonLabel)
    if (value.isEmpty || value == "unknown") "octicon-question" else "octicon-git-compare"
  }

  def operationStatusIcon(statusLabel: String): String = normalized(statusLabel) match {
    case "succeeded" => "octicon-check"
    case "failed" => "octicon-x"
    case "running" | "pending" => "octicon-clock"
    case "rolled back" => "octicon-reply"
    case "canceled" => "octicon-circle-slash"
    case _ => "octicon-question"
  }

  def runStatusIcon(status: String): String = normalized(runStatusLabel(status)) match {
    case "success" => "octicon-check"
    case "failure" => "octicon-x"
    case "canceled" => "octicon-circle-slash"
    case "waiting for checks" | "queued" | "running" => "octicon-clock"
    case _ => "octicon-question"
  }

  def triggerIcon(triggerType: String): String = normalized(triggerType) match {
    case CDStatus.TriggerPullRequest => "octicon-git-pull-request"
    case CDStatus.TriggerPullRequestMerged => "octicon-git-merge"
    case CDStatus.TriggerRelease => "octicon-tag"
    case CDStatus.TriggerManual => "octicon-rocket"
    case CDStatus.TriggerPush => "octicon-git-commit"
    case _ => "octicon-git-commit"
  }

  def statusIconForClass(labelClass: String): String = Option(labelClass).getOrElse("") match {
    case LabelSuccess => "octicon-check"
    case LabelDanger => "octicon-x"
    case LabelWarning => "octicon-clock"
    case LabelInfo => "octicon-info"
    case _ => "octicon-question"
  }

  def targetStatusShortLabel(statusLabel: String): String = {
    val label = Option(statusLabel).getOrElse("").trim
    label match {
      case "Verified candidate available" => "Verified candidate"
      case "Newest artifact deployed to all environments" => "All environments"
      case "Newest artifact failed verification" => "Verification failed"
      case "Newest artifact verification pending" => "Verification pending"
      case "Newest artifact verification unknown" => "Verification unknown"
      case "Deployment failed" => "Deployment failed"
      case "Environments deployed" => "Deployed"
      case "State reported" => "State reported"
      case "Unknown" => "Unknown"
      case _ if label.startsWith("Newest artifact deployed to ") && label.endsWith(" only") =>
        val environments = label.stripPrefix("Newest artifact deployed to ").stripSuffix(" only")
        val pretty = environments.split(",").iterator.map(_.trim).filter(_.nonEmpty)
          .map(value => if (value.isEmpty) value else s"${value.head.toUpper}${value.tail}")
          .mkString(", ")
        s"$pretty only"
      case other => other
    }
  }

  def commitSubject(run: CDRun): String =
    Option(run.commitMessage).getOrElse("").linesIterator
      .map(_.trim)
      .find(_.nonEmpty)
      .getOrElse("")

  def truncate(value: String, maxLength: Int): String = {
    val text = Option(value).getOrElse("").trim
    if (text.length <= maxLength) text
    else text.take(math.max(0, maxLength - 1)).trim + "…"
  }

  def runEventSummary(run: CDRun): String = normalized(run.triggerType) match {
    case CDStatus.TriggerPullRequest | CDStatus.TriggerPullRequestMerged =>
      val pr = run.pullRequestId.map(id => s"PR #$id").getOrElse("Pull request")
      val title = run.pullRequestTitle.map(_.trim).filter(_.nonEmpty).map(t => s" \"$t\"").getOrElse("")
      val target = run.pullRequestTargetBranch.map(_.trim).filter(_.nonEmpty).map(b => s" → $b").getOrElse("")
      s"$pr$title$target"
    case CDStatus.TriggerRelease =>
      val tag = run.releaseTag.getOrElse(run.buildBranch)
      val name = run.releaseName.map(_.trim).filter(_.nonEmpty).map(n => s" — $n").getOrElse("")
      s"Release $tag$name"
    case CDStatus.TriggerManual =>
      val kind = humanize(run.action)
      val target = run.targetKey.map(t => s" $t").getOrElse("")
      val environment = run.environmentKey.map(e => s" → $e").getOrElse("")
      val reason = run.reason.map(_.trim).filter(_.nonEmpty).map(r => s" — $r").getOrElse("")
      s"$kind$target$environment$reason"
    case _ =>
      val subject = commitSubject(run)
      if (subject.nonEmpty) s"${run.buildBranch}: $subject" else run.buildBranch
  }
}
