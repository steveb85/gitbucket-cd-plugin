package io.github.gitbucket.cd.controller

import java.util.{Date, UUID}

import gitbucket.core.controller.ControllerBase
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.RepositoryService.RepositoryInfo
import gitbucket.core.service.{AccountService, RepositoryService}
import gitbucket.core.util.Directory.getRepositoryDir
import gitbucket.core.util.Implicits._
import gitbucket.core.util._
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.service.{CDActionService, CDService}
import io.github.gitbucket.cd.util.{CDCompare, CDTokenAuth, CDValidation}
import io.github.gitbucket.cd.view.{CDViews, OverviewView, TargetDetailView}
import org.scalatra.forms._

object CDController {
  case class TargetForm(
    targetKey: String,
    displayName: String,
    integrationRef: String,
    adapter: Option[String],
    environments: String,
    description: Option[String]
  )
}

class CDController extends ControllerBase
  with CDService with CDActionService with AccountService with RepositoryService
  with ReferrerAuthenticator with WritableUsersAuthenticator with OwnerAuthenticator with AdminAuthenticator {
  import CDController._

  val targetForm = mapping(
    "targetKey" -> trim(label("Target key", text())),
    "displayName" -> trim(label("Display name", text())),
    "integrationRef" -> trim(label("Integration ref", text())),
    "adapter" -> trim(label("Adapter", optional(text()))),
    "environments" -> trim(label("Environments", text())),
    "description" -> trim(label("Description", optional(text())))
  )(TargetForm.apply)

  get("/:owner/:repository/deployments")(referrersOnly { repository =>
    gitbucket.cd.html.deployments(
      repository,
      buildOverview(repository),
      hasOwnerRole(repository.owner, repository.name, context.loginAccount)
    )
  })

  get("/:owner/:repository/deployments/:target")(referrersOnly { repository =>
    loadCDTarget(repository.owner, repository.name, params("target")) match {
      case Some(target) =>
        gitbucket.cd.html.target(
          repository,
          buildDetail(repository, target),
          hasOwnerRole(repository.owner, repository.name, context.loginAccount),
          context.loginAccount.exists(_.isAdmin),
          flash.get("info"),
          flash.get("error")
        )
      case None => NotFound()
    }
  })

  get("/:owner/:repository/settings/deployments")(ownerOnly { repository =>
    val targets = loadCDTargets(repository.owner, repository.name)
    val environmentsByTarget = targets.map { target =>
      target.targetKey -> loadCDEnvironmentKeys(repository.owner, repository.name, target.targetKey)
    }.toMap
    val editing = params.get("edit").filter(_.nonEmpty).flatMap(key => targets.find(_.targetKey == key))
    val editingEnvironments = editing.map(t => environmentsByTarget.getOrElse(t.targetKey, Nil)).getOrElse(Nil)
    gitbucket.cd.html.config(
      repository,
      targets,
      environmentsByTarget,
      editing,
      editingEnvironments,
      flash.get("info"),
      flash.get("error")
    )
  })

  post("/:owner/:repository/settings/deployments", targetForm)(ownerOnlyWithForm { (form, repository) =>
    val input = CDValidation.TargetInput(
      targetKey = form.targetKey,
      displayName = form.displayName,
      integrationRef = form.integrationRef,
      adapter = form.adapter.getOrElse(""),
      environments = form.environments,
      description = form.description
    )
    CDValidation.validate(input) match {
      case Left(errors) =>
        flash.update("error", errors.mkString(" "))
        val key = form.targetKey.trim
        val suffix =
          if (loadCDTarget(repository.owner, repository.name, key).isDefined) s"?edit=$key" else ""
        redirect(s"${context.path}/${repository.owner}/${repository.name}/settings/deployments$suffix")
      case Right(valid) =>
        val now = new Date()
        val target = loadCDTarget(repository.owner, repository.name, valid.targetKey) match {
          case Some(current) =>
            current.copy(
              displayName = valid.displayName,
              integrationRef = valid.integrationRef,
              adapter = valid.adapter,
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
              adapter = valid.adapter,
              description = valid.description,
              position = nextPosition,
              createdAt = now,
              updatedAt = now
            )
        }
        saveCDTarget(target, valid.environments)
        flash.update("info", s"Target ${valid.targetKey} has been saved.")
        redirect(s"${context.path}/${repository.owner}/${repository.name}/settings/deployments")
    }
  })

  post("/:owner/:repository/settings/deployments/:targetKey/delete")(ownerOnly { repository =>
    val targetKey = params("targetKey")
    deleteCDTarget(repository.owner, repository.name, targetKey)
    flash.update("info", s"Target $targetKey has been deleted.")
    redirect(s"${context.path}/${repository.owner}/${repository.name}/settings/deployments")
  })

  // -------------------------------------------------------------------------------------------
  // Site-administrator deployment actions (web forms)
  // -------------------------------------------------------------------------------------------

  post("/:owner/:repository/deployments/:target/actions")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    val targetKey = params("target")
    val targetExists = loadCDTarget(repository.owner, repository.name, targetKey)(session).isDefined
    val redirectUrl =
      if (targetExists) s"${context.path}/${repository.owner}/${repository.name}/deployments/$targetKey"
      else s"${context.path}/${repository.owner}/${repository.name}/deployments"

    context.loginAccount match {
      case Some(account) if account.isAdmin =>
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
        createCDAction(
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
            flash.update(
              "info",
              if (result.replayed) s"Operation ${result.operation.operationId} was already requested."
              else s"Operation ${result.operation.operationId} queued for $environment."
            )
        }
      case Some(_) =>
        flash.update("error", "Only site administrators can request deployment actions.")
      case None =>
        flash.update("error", "Authentication is required to request deployment actions.")
    }
    redirect(redirectUrl)
  })

  post("/:owner/:repository/deployments/:target/operations/:operationId/cancel")(referrersOnly { repository =>
    val session: Session = request2Session(request)
    val targetKey = params("target")
    val operationId = params("operationId")
    val targetExists = loadCDTarget(repository.owner, repository.name, targetKey)(session).isDefined
    val redirectUrl =
      if (targetExists) s"${context.path}/${repository.owner}/${repository.name}/deployments/$targetKey"
      else s"${context.path}/${repository.owner}/${repository.name}/deployments"

    context.loginAccount match {
      case Some(account) if account.isAdmin =>
        cancelCDOperation(repository.owner, repository.name, targetKey, operationId)(session) match {
          case Left(failure) => flash.update("error", failure.message)
          case Right(_) => flash.update("info", s"Operation $operationId canceled.")
        }
      case Some(_) =>
        flash.update("error", "Only site administrators can cancel operations.")
      case None =>
        flash.update("error", "Authentication is required to cancel operations.")
    }
    redirect(redirectUrl)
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
    if (label.isEmpty) {
      errors += "Label is required."
    } else if (label.length > 200) {
      errors += "Label must be 200 characters or less."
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
    CDViews.overview(
      targets,
      environmentsByTarget,
      environments,
      states,
      artifactsByTarget,
      (sha, ref) => CDCompare.compare(repositoryDir, sha, ref)
    )
  }

  private def buildDetail(repository: RepositoryInfo, target: CDTarget): TargetDetailView = {
    val session: Session = request2Session(request)
    val environments = loadCDEnvironmentKeys(repository.owner, repository.name, target.targetKey)(session)
    val states = loadCDEnvironmentStates(repository.owner, repository.name)(session)
    val artifacts = loadCDArtifacts(repository.owner, repository.name, target.targetKey)(session)
    val verifications = loadCDVerifications(repository.owner, repository.name, target.targetKey)(session)
    val operations = loadCDOperations(repository.owner, repository.name, target.targetKey)(session)
    val repositoryDir = getRepositoryDir(repository.owner, repository.name)
    CDViews.detail(
      target,
      environments,
      states,
      artifacts,
      verifications,
      operations,
      (sha, ref) => CDCompare.compare(repositoryDir, sha, ref)
    )
  }
}
