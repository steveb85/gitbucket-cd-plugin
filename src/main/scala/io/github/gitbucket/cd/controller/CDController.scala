package io.github.gitbucket.cd.controller

import java.util.{Date, UUID}

import gitbucket.core.controller.ControllerBase
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.RepositoryService.RepositoryInfo
import gitbucket.core.service.{AccountService, CommitStatusService, RepositoryService, SystemSettingsService}
import gitbucket.core.util.Directory.getRepositoryDir
import gitbucket.core.util.Implicits._
import gitbucket.core.util._
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.service.{CDActionService, CDRunControl, CDRunManager, CDRunTriggerService, CDService}
import io.github.gitbucket.cd.util.{CDCompare, CDStatus, CDTokenAuth, CDValidation}
import io.github.gitbucket.cd.view.{CDViews, OverviewView, TargetDetailView}
import org.json4s.jackson.Serialization
import org.scalatra.forms._

import scala.util.Using

object CDController {
  case class TargetForm(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    environments: String,
    description: Option[String]
  )
}

class CDController extends ControllerBase
  with CDService with CDActionService with CDRunControl with CDRunTriggerService
  with AccountService with RepositoryService with CommitStatusService with SystemSettingsService
  with ReferrerAuthenticator with WritableUsersAuthenticator with OwnerAuthenticator with AdminAuthenticator {
  import CDController._

  val targetForm = mapping(
    "targetKey" -> trim(label("Target key", text())),
    "displayName" -> trim(label("Display name", text())),
    "integrationRef" -> trim(label("Integration ref", text())),
    "environments" -> trim(label("Environments", text())),
    "description" -> trim(label("Description", optional(text())))
  )(TargetForm.apply)

  // -------------------------------------------------------------------------------------------
  // Deployment status and runs
  // -------------------------------------------------------------------------------------------

  get("/:owner/:repository/deployments")(referrersOnly { repository =>
    gitbucket.cd.html.deployments(
      repository,
      buildOverview(repository),
      hasOwnerRole(repository.owner, repository.name, context.loginAccount),
      canManualAction(repository)
    )
  })

  get("/:owner/:repository/deployments/:target")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    loadCDTarget(repository.owner, repository.name, params("target")) match {
      case Some(target) =>
        gitbucket.cd.html.target(
          repository,
          buildDetail(repository, target),
          hasOwnerRole(repository.owner, repository.name, context.loginAccount),
          canManualAction(repository),
          loadCDConfig(repository.owner, repository.name)(session).isDefined,
          flash.get("info"),
          flash.get("error")
        )
      case None => NotFound()
    }
  })


  get("/:owner/:repository/deployments/runs")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    gitbucket.cd.html.runs(
      repository,
      loadCDRuns(repository.owner, repository.name)(session),
      canManualAction(repository),
      flash.get("info"),
      flash.get("error")
    )
  })

  get("/:owner/:repository/deployments/runs/:runNumber")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    params("runNumber").toIntOption.flatMap(n => loadCDRun(repository.owner, repository.name, n)(session)) match {
      case Some(run) =>
        gitbucket.cd.html.output(
          repository,
          run,
          currentOutput(run),
          canManualAction(repository),
          flash.get("info"),
          flash.get("error")
        )
      case None => NotFound()
    }
  })

  ajaxGet("/:owner/:repository/deployments/runs/:runNumber/output")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    contentType = formats("json")
    params("runNumber").toIntOption.flatMap(n => loadCDRun(repository.owner, repository.name, n)(session)) match {
      case Some(run) =>
        Serialization.write(Map(
          "runNumber" -> run.runNumber,
          "status" -> run.status,
          "statusLabel" -> CDViews.runStatusLabel(run.status),
          "statusClass" -> CDViews.runStatusClass(run.status),
          "output" -> currentOutput(run),
          "finished" -> isTerminalRun(run.status)
        ))
      case None => NotFound()
    }
  })

  post("/:owner/:repository/deployments/runs/:runNumber/cancel")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    val redirectUrl = params("runNumber").toIntOption
      .map(n => s"${context.path}/${repository.owner}/${repository.name}/deployments/runs/$n")
      .getOrElse(runsUrl(repository))
    if (!canManualAction(repository)) {
      flash.update("error", "You do not have permission to cancel deployment runs.")
    } else {
      params("runNumber").toIntOption match {
        case Some(runNumber) =>
          cancelCDRun(repository.owner, repository.name, runNumber)(session) match {
            case Left(message) => flash.update("error", message)
            case Right(_) => flash.update("info", s"Run #$runNumber canceled.")
          }
        case None => flash.update("error", "Invalid run number.")
      }
    }
    redirect(redirectUrl)
  })

  post("/:owner/:repository/deployments/runs/:runNumber/retry")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    val requestedRunNumber = params("runNumber").toIntOption
    val redirectUrl = requestedRunNumber.map(n => runUrl(repository, n)).getOrElse(runsUrl(repository))
    if (!canManualAction(repository)) {
      flash.update("error", "You do not have permission to retry deployment runs.")
      redirect(redirectUrl)
    } else {
      requestedRunNumber match {
        case Some(runNumber) =>
          val actor = context.loginAccount.map(_.userName).getOrElse("")
          retryCDRun(repository.owner, repository.name, runNumber, actor)(session) match {
            case Left(message) =>
              flash.update("error", message)
              redirect(redirectUrl)
            case Right(retried) =>
              flash.update("info", s"Run #$runNumber retried as run #${retried.runNumber}.")
              redirect(runUrl(repository, retried.runNumber))
          }
        case None =>
          flash.update("error", "Invalid run number.")
          redirect(redirectUrl)
      }
    }
  })

  post("/:owner/:repository/deployments/:target/actions")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    val targetKey = params("target")
    val targetExists = loadCDTarget(repository.owner, repository.name, targetKey)(session).isDefined
    val redirectUrl =
      if (targetExists) targetUrl(repository, targetKey)
      else s"${context.path}/${repository.owner}/${repository.name}/deployments"
    var nextRedirect = redirectUrl

    context.loginAccount match {
      case Some(account) if canManualAction(repository) =>
        val environment = params.getOrElse("environment", "").trim
        val kind = params.getOrElse("kind", "").trim.toLowerCase
        val artifactId = params.getOrElse("artifact", "").trim
        val expectedRaw = params.getOrElse("expectedArtifactId", "").trim
        val expected = if (expectedRaw.isEmpty) None else Some(expectedRaw)
        val operationId = params.getOrElse("operationId", "").trim match {
          case "" => UUID.randomUUID().toString
          case value => value
        }
        val reason = params.get("reason").map(_.trim).filter(_.nonEmpty)
        val confirmed = params.get("confirmed").contains("true")
        launchCDAction(
          userName = repository.owner,
          repositoryName = repository.name,
          targetKey = targetKey,
          environmentKey = environment,
          kind = kind,
          artifactId = artifactId,
          expectedCurrentArtifactId = expected,
          operationId = operationId,
          actor = account.userName,
          reason = reason,
          confirmed = confirmed
        )(session) match {
          case Left(failure) =>
            flash.update("error", failure.message)
          case Right(result) =>
            val runSuffix = result.run.map(run => s" (run #${run.runNumber})").getOrElse("")
            flash.update(
              "info",
              if (result.replayed) s"Operation ${result.operation.operationId} was already requested."
              else s"Operation ${result.operation.operationId} queued for $environment$runSuffix."
            )
            result.run.foreach { run =>
              nextRedirect = runUrl(repository, run.runNumber)
            }
        }
      case Some(_) =>
        flash.update("error", "You do not have permission to request deployment actions.")
      case None =>
        flash.update("error", "Authentication is required to request deployment actions.")
    }
    redirect(nextRedirect)
  })

  post("/:owner/:repository/deployments/:target/operations/:operationId/cancel")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    val targetKey = params("target")
    val operationId = params("operationId")
    val targetExists = loadCDTarget(repository.owner, repository.name, targetKey)(session).isDefined
    val redirectUrl =
      if (targetExists) targetUrl(repository, targetKey)
      else s"${context.path}/${repository.owner}/${repository.name}/deployments"

    if (!canManualAction(repository)) {
      flash.update("error", "You do not have permission to cancel operations.")
    } else {
      cancelCDOperation(repository.owner, repository.name, targetKey, operationId)(session) match {
        case Left(failure) => flash.update("error", failure.message)
        case Right(_) => flash.update("info", s"Operation $operationId canceled.")
      }
    }
    redirect(redirectUrl)
  })

  // -------------------------------------------------------------------------------------------
  // Repository settings: deployment script config, targets/environments
  // -------------------------------------------------------------------------------------------

  get("/:owner/:repository/settings/deployments")(ownerOnly { repository =>
    val session: Session = request2Session(request)
    val targets = loadCDTargets(repository.owner, repository.name)(session)
    val environmentsByTarget = targets.map { target =>
      target.targetKey -> loadCDEnvironmentKeys(repository.owner, repository.name, target.targetKey)(session)
    }.toMap
    val editing = params.get("edit").filter(_.nonEmpty).flatMap(key => targets.find(_.targetKey == key))
    val editingEnvironments = editing.map(t => environmentsByTarget.getOrElse(t.targetKey, Nil)).getOrElse(Nil)
    gitbucket.cd.html.config(
      repository,
      loadCDConfig(repository.owner, repository.name)(session),
      targets,
      environmentsByTarget,
      editing,
      editingEnvironments,
      flash.get("info"),
      flash.get("error")
    )
  })

  post("/:owner/:repository/settings/deployments/config")(ownerOnly { repository =>
    val session: Session = request2Session(request)
    if (!params.get("enableCD").contains("true")) {
      deleteCDConfig(repository.owner, repository.name)(session)
      flash.update("info", "CD has been disabled for this repository.")
    } else {
      val executorType = params.getOrElse("executorType", "")
      val executorValue = params.get("executorValue").getOrElse {
        if (executorType == "file") params.getOrElse("executorFile", "")
        else params.getOrElse("executorScript", "")
      }
      val input = CDValidation.ConfigInput(
        executorType = executorType,
        executorValue = executorValue,
        requiredContexts = params.getOrElse("requiredContexts", "")
      )
      CDValidation.validateConfig(input) match {
        case Left(errors) =>
          flash.update("error", errors.mkString(" "))
        case Right(valid) =>
          val now = new Date()
          val existing = loadCDConfig(repository.owner, repository.name)(session)
          val config = CDConfig(
            userName = repository.owner,
            repositoryName = repository.name,
            executorType = valid.executorType,
            executorValue = valid.executorValue,
            runForkPullRequests = params.get("runForkPullRequests").contains("true"),
            skipBranchPushes = params.get("skipBranchPushes").contains("true"),
            runOnReleases = params.get("runOnReleases").contains("true"),
            restrictManualToAdmins = params.get("restrictManualToAdmins").contains("true"),
            requiredContexts = valid.requiredContexts,
            createdAt = existing.map(_.createdAt).getOrElse(now),
            updatedAt = now
          )
          saveCDConfig(config)(session)
          flash.update("info", "CD configuration has been updated.")
      }
    }
    redirect(settingsUrl(repository))
  })

  post("/:owner/:repository/settings/deployments", targetForm)(ownerOnlyWithForm { (form, repository) =>
    val input = CDValidation.TargetInput(
      targetKey = form.targetKey,
      displayName = form.displayName,
      integrationRef = form.integrationRef,
      description = form.description,
      environments = form.environments
    )
    CDValidation.validate(input) match {
      case Left(errors) =>
        flash.update("error", errors.mkString(" "))
        val key = form.targetKey.trim
        val suffix =
          if (loadCDTarget(repository.owner, repository.name, key).isDefined) s"?edit=$key" else ""
        redirect(settingsUrl(repository) + suffix)
      case Right(valid) =>
        val now = new Date()
        val target = loadCDTarget(repository.owner, repository.name, valid.targetKey) match {
          case Some(current) =>
            current.copy(
              displayName = valid.displayName,
              integrationRef = valid.integrationRef,
              description = valid.description,
              updatedAt = now
            )
          case None =>
            val nextPosition = loadCDTargets(repository.owner, repository.name).map(_.position).maxOption.getOrElse(-1) + 1
            CDTarget(
              userName = repository.owner,
              repositoryName = repository.name,
              targetKey = valid.targetKey,
              displayName = valid.displayName,
              integrationRef = valid.integrationRef,
              description = valid.description,
              position = nextPosition,
              createdAt = now,
              updatedAt = now
            )
        }
        saveCDTarget(target, valid.environments)
        flash.update("info", s"Target ${valid.targetKey} has been saved.")
        redirect(settingsUrl(repository))
    }
  })

  post("/:owner/:repository/settings/deployments/:targetKey/delete")(ownerOnly { repository =>
    val targetKey = params("targetKey")
    deleteCDTarget(repository.owner, repository.name, targetKey)
    flash.update("info", s"Target $targetKey has been deleted.")
    redirect(settingsUrl(repository))
  })

  // -------------------------------------------------------------------------------------------
  // Site-administrator service token management
  // -------------------------------------------------------------------------------------------

  get("/admin/cd")(adminOnly {
    val session: Session = request2Session(request)
    gitbucket.cd.html.admin(
      loadAllCDServiceTokens()(session),
      flash.get("newToken").map(_.toString),
      flash.get("info"),
      flash.get("error")
    )
  })

  post("/admin/cd/tokens")(adminOnly {
    val session: Session = request2Session(request)
    val account = context.loginAccount.get
    val repositoryParam = params.getOrElse("repository", "").trim
    val parts = repositoryParam.split("/", 2).map(_.trim)
    val label = params.getOrElse("label", "").trim
    val scopes = multiParams("scope").toSeq

    val errors = scala.collection.mutable.ArrayBuffer.empty[String]
    if (parts.length != 2 || parts.exists(_.isEmpty)) {
      errors += "Repository must be specified as owner/repository."
    }
    CDValidation.validateServiceTokenLabel(label) match {
      case Left(message) => errors += message
      case Right(_) => ()
    }
    val normalizedScopes = CDTokenAuth.normalizeScopes(scopes) match {
      case Left(message) => errors += message; Seq.empty[String]
      case Right(value) => value
    }
    val repositoryInfo =
      if (parts.length == 2 && parts.forall(_.nonEmpty)) getRepository(parts(0), parts(1))(session)
      else None
    if (parts.length == 2 && parts.forall(_.nonEmpty) && repositoryInfo.isEmpty) {
      errors += s"Repository '$repositoryParam' was not found."
    }

    if (errors.nonEmpty) {
      flash.update("error", errors.mkString(" "))
    } else {
      val rawToken = CDTokenAuth.generateRawToken()
      val now = new Date()
      val token = CDServiceToken(
        userName = parts(0),
        repositoryName = parts(1),
        tokenId = UUID.randomUUID().toString,
        label = label,
        tokenHash = CDTokenAuth.hashToken(rawToken),
        scopes = CDTokenAuth.scopeString(normalizedScopes),
        createdBy = account.userName,
        createdAt = now,
        lastUsedAt = None,
        revokedAt = None
      )
      saveCDServiceToken(token)(session)
      flash.update("newToken", rawToken)
      flash.update("info", s"Created ${normalizedScopes.mkString(", ")} token for ${parts(0)}/${parts(1)}.")
    }
    redirect("/admin/cd")
  })

  post("/admin/cd/tokens/revoke")(adminOnly {
    val session: Session = request2Session(request)
    val owner = params.getOrElse("owner", "").trim
    val repository = params.getOrElse("repository", "").trim
    val tokenId = params.getOrElse("tokenId", "").trim
    loadCDServiceToken(owner, repository, tokenId)(session) match {
      case None =>
        flash.update("error", s"Token '$tokenId' was not found.")
      case Some(token) if token.revokedAt.isDefined =>
        flash.update("info", s"Token '${token.tokenId}' was already revoked.")
      case Some(_) =>
        revokeCDServiceToken(owner, repository, tokenId, new Date())(session)
        flash.update("info", s"Token '$tokenId' has been revoked.")
    }
    redirect("/admin/cd")
  })

  // -------------------------------------------------------------------------------------------

  private def settingsUrl(repository: RepositoryInfo): String =
    s"${context.path}/${repository.owner}/${repository.name}/settings/deployments"

  private def targetUrl(repository: RepositoryInfo, targetKey: String): String =
    s"${context.path}/${repository.owner}/${repository.name}/deployments/$targetKey"

  private def runsUrl(repository: RepositoryInfo): String =
    s"${context.path}/${repository.owner}/${repository.name}/deployments/runs"

  private def runUrl(repository: RepositoryInfo, runNumber: Int): String =
    s"${context.path}/${repository.owner}/${repository.name}/deployments/runs/$runNumber"

  private def canManualAction(repository: RepositoryInfo): Boolean = {
    val session: Session = request2Session(request)
    loadCDConfig(repository.owner, repository.name)(session).exists { config =>
      context.loginAccount.exists { account =>
        account.isAdmin || (!config.restrictManualToAdmins && isWritable(repository.repository, Some(account))(session))
      }
    }
  }

  private def currentOutput(run: CDRun): String = {
    if (run.status == CDStatus.RunRunning) {
      CDRunManager.liveOutput(run.userName, run.repositoryName, run.runNumber)
        .getOrElse(run.logOutput.getOrElse(""))
    } else {
      run.logOutput.getOrElse {
        run.status match {
          case CDStatus.RunWaiting =>
            val contexts = run.requiredContexts.getOrElse("")
            s"Waiting for required status checks: $contexts\n"
          case CDStatus.RunQueued => "Deployment is queued.\n"
          case _ => ""
        }
      }
    }
  }

  private def buildOverview(repository: RepositoryInfo): OverviewView = {
    val session: Session = request2Session(request)
    val targets = loadCDTargets(repository.owner, repository.name)(session)
    val environmentsByTarget = targets.map { target =>
      target.targetKey -> loadCDEnvironmentKeys(repository.owner, repository.name, target.targetKey)(session)
    }.toMap
    val environments = targets.flatMap(t => environmentsByTarget.getOrElse(t.targetKey, Nil)).distinct
    val states = loadCDEnvironmentStates(repository.owner, repository.name)(session)
    val artifactsByTarget = targets.map { target =>
      target.targetKey -> loadCDArtifacts(repository.owner, repository.name, target.targetKey)(session)
    }.toMap
    val repositoryDir = getRepositoryDir(repository.owner, repository.name)
    Using.resource(CDCompare.session(repositoryDir)) { compare =>
      CDViews.overview(
        targets,
        environmentsByTarget,
        environments,
        states,
        artifactsByTarget,
        compare
      )
    }
  }

  private def buildDetail(repository: RepositoryInfo, target: CDTarget): TargetDetailView = {
    val session: Session = request2Session(request)
    val environments = loadCDEnvironmentKeys(repository.owner, repository.name, target.targetKey)(session)
    val states = loadCDEnvironmentStates(repository.owner, repository.name)(session)
    val artifacts = loadCDArtifacts(repository.owner, repository.name, target.targetKey)(session)
    val verifications = loadCDVerifications(repository.owner, repository.name, target.targetKey)(session)
    val operations = loadCDOperations(repository.owner, repository.name, target.targetKey)(session)
    val repositoryDir = getRepositoryDir(repository.owner, repository.name)
    Using.resource(CDCompare.session(repositoryDir)) { compare =>
      CDViews.detail(
        target,
        environments,
        states,
        artifacts,
        verifications,
        operations,
        compare
      )
    }
  }
}
