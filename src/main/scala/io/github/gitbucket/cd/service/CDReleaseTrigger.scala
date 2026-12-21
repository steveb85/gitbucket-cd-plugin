package io.github.gitbucket.cd.service

import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, CommitStatusService, RepositoryService, SystemSettingsService}
import gitbucket.core.servlet.Database
import gitbucket.core.util.Directory.getRepositoryDir
import gitbucket.core.util.JGitUtil
import io.github.gitbucket.cd.util.CDStatus
import org.eclipse.jgit.api.Git
import org.slf4j.LoggerFactory

import scala.util.Using
import scala.util.control.NonFatal

/**
 * Optional release-created listener exposed in the ServletContext so other plugins (for example
 * the CI release controller, which shadows the release route when installed) can notify CD.
 */
class CDReleaseListener {
  def releaseCreated(owner: String, repository: String, tag: String, name: String, actor: String): Unit = {
    CDReleaseTrigger.trigger(owner, repository, tag, name, actor)
  }
}

object CDReleaseTrigger {
  val AttributeName = "gitbucket-cd-release-listener"
  private val logger = LoggerFactory.getLogger(CDReleaseTrigger.getClass)

  private object Store extends CDService
    with CDRunControl with CDRunTriggerService
    with AccountService with RepositoryService with CommitStatusService with SystemSettingsService

  def trigger(owner: String, repository: String, tag: String, name: String, actor: String): Unit = {
    try {
      Database() withTransaction { implicit session =>
        Store.loadCDConfig(owner, repository).filter(_.runOnReleases).foreach { config =>
          Using.resource(Git.open(getRepositoryDir(owner, repository))) { git =>
            Option(git.getRepository.resolve(s"refs/tags/$tag")) match {
              case Some(objectId) =>
                val revCommit = JGitUtil.getRevCommitFromId(git, objectId)
                val beforeSha = if (revCommit.getParentCount > 0) Some(revCommit.getParent(0).getName) else None
                Store.triggerCDRun(
                  config = config,
                  triggerType = CDStatus.TriggerRelease,
                  action = CDStatus.Deploy,
                  sourceUserName = owner,
                  sourceRepositoryName = repository,
                  buildBranch = tag,
                  sha = revCommit.getName,
                  commitMessage = revCommit.getShortMessage,
                  commitUserName = revCommit.getCommitterIdent.getName,
                  commitMailAddress = revCommit.getCommitterIdent.getEmailAddress,
                  commitBeforeSha = beforeSha,
                  actor = actor,
                  releaseTag = Some(tag),
                  releaseName = Some(name)
                )
                logger.info(s"CD: release $tag in $owner/$repository queued a deployment of ${revCommit.getName}")
              case None =>
                logger.warn(s"CD: release $tag in $owner/$repository skipped — tag refs/tags/$tag not found")
            }
          }
        }
      }
    } catch {
      case NonFatal(error) =>
        logger.warn(s"CD: could not queue a deployment for release $tag in $owner/$repository", error)
    }
  }
}
