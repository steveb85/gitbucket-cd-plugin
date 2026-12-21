package io.github.gitbucket.cd.controller

import java.util.Date

import gitbucket.core.controller.ControllerBase
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.RepositoryService.RepositoryInfo
import gitbucket.core.service.{AccountService, RepositoryService}
import gitbucket.core.util.Directory.getRepositoryDir
import gitbucket.core.util.Implicits._
import gitbucket.core.util._
import io.github.gitbucket.cd.model._
import io.github.gitbucket.cd.service.CDService
import io.github.gitbucket.cd.util.{CDCompare, CDValidation}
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
  with CDService with AccountService with RepositoryService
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
          hasOwnerRole(repository.owner, repository.name, context.loginAccount)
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
