package io.github.gitbucket.cd.hook

import java.util.Date

import gitbucket.core.model.Profile._
import gitbucket.core.plugin.{PullRequestHook, ReceiveHook, RepositoryHook}
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service._
import gitbucket.core.util.Directory.getRepositoryDir
import io.github.gitbucket.cd.service._
import gitbucket.core.util.JGitUtil
import io.github.gitbucket.cd.util.CDStatus
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.transport.{ReceiveCommand, ReceivePack}
import org.slf4j.LoggerFactory

import scala.util.Using

class CDCommitHook extends ReceiveHook
  with CDService with CDRunControl with CDRunTriggerService
  with AccountService with RepositoryService with CommitStatusService with SystemSettingsService
  with ProtectedBranchService {

  private val logger = LoggerFactory.getLogger(classOf[CDCommitHook])

  override def postReceive(owner: String, repository: String, receivePack: ReceivePack,
                           command: ReceiveCommand, pusher: String, mergePullRequest: Boolean)(implicit session: Session): Unit = {
    val branch = command.getRefName.stripPrefix("refs/heads/")
    if (mergePullRequest) {
      logger.info(s"CD: $owner/$repository@$branch merge deploy handled by the pull request hook")
    } else if (branch != command.getRefName && command.getType != ReceiveCommand.Type.DELETE) {
      loadCDConfig(owner, repository).foreach { config =>
        getRepository(owner, repository).foreach { _ =>
          Using.resource(Git.open(getRepositoryDir(owner, repository))) { git =>
            val sha = command.getNewId.name
            val revCommit = JGitUtil.getRevCommitFromId(git, command.getNewId)
            val beforeSha = Option(command.getOldId).filterNot(_.equals(ObjectId.zeroId)).map(_.name)
            val isProtectedBranch = getProtectedBranchInfo(owner, repository, branch).enabled

            val openPullRequests = PullRequests
              .join(Issues).on { (t1, t2) => t1.byPrimaryKey(t2.userName, t2.repositoryName, t2.issueId) }
              .filter { case (t1, t2) =>
                (t1.requestUserName === owner.bind) && (t1.requestRepositoryName === repository.bind) &&
                  (t1.requestBranch === branch.bind) && (t2.closed === false.bind)
              }
              .list

            if (!isProtectedBranch && openPullRequests.nonEmpty) {
              openPullRequests.foreach { case (pullreq, issue) =>
                triggerCDRun(
                  config = config,
                  triggerType = CDStatus.TriggerPullRequest,
                  action = CDStatus.Deploy,
                  sourceUserName = owner,
                  sourceRepositoryName = repository,
                  buildBranch = branch,
                  sha = sha,
                  commitMessage = revCommit.getShortMessage,
                  commitUserName = revCommit.getCommitterIdent.getName,
                  commitMailAddress = revCommit.getCommitterIdent.getEmailAddress,
                  commitBeforeSha = beforeSha,
                  actor = pusher,
                  pullRequestId = Some(pullreq.issueId),
                  pullRequestTitle = Some(issue.title),
                  pullRequestTargetBranch = Some(pullreq.branch)
                )
              }
            } else if (config.skipBranchPushes && !isProtectedBranch) {
              logger.info(s"CD: $owner/$repository@$branch direct branch push skipped — skipBranchPushes enabled")
            } else {
              triggerCDRun(
                config = config,
                triggerType = CDStatus.TriggerPush,
                action = CDStatus.Deploy,
                sourceUserName = owner,
                sourceRepositoryName = repository,
                buildBranch = branch,
                sha = sha,
                commitMessage = revCommit.getShortMessage,
                commitUserName = revCommit.getCommitterIdent.getName,
                commitMailAddress = revCommit.getCommitterIdent.getEmailAddress,
                commitBeforeSha = beforeSha,
                actor = pusher
              )
            }
          }
        }
      }
    }
  }
}

class CDPullRequestHook extends PullRequestHook
  with PullRequestService with IssuesService with CommitsService with AccountService
  with WebHookService with WebHookPullRequestService with WebHookPullRequestReviewCommentService
  with ActivityService with MergeService with RepositoryService with LabelsService
  with PrioritiesService with MilestonesService with RequestCache
  with CDService with CDRunControl with CDRunTriggerService
  with CommitStatusService with SystemSettingsService {

  private def triggerForPullRequest(issue: gitbucket.core.model.Issue, repository: RepositoryService.RepositoryInfo, merged: Boolean)(implicit session: Session, context: gitbucket.core.controller.Context): Unit = {
    if (issue.isPullRequest) {
      getPullRequest(issue.userName, issue.repositoryName, issue.issueId).foreach { case (_, pullreq) =>
        loadCDConfig(pullreq.userName, pullreq.repositoryName).foreach { config =>
          val isFork = pullreq.requestUserName != pullreq.userName || pullreq.requestRepositoryName != pullreq.repositoryName
          if (merged || !isFork || config.runForkPullRequests) {
            val actor = context.loginAccount.map(_.userName).getOrElse(pullreq.requestUserName)
            if (merged) {
              val baseRepoDir = getRepositoryDir(pullreq.userName, pullreq.repositoryName)
              Using.resource(Git.open(baseRepoDir)) { git =>
                Option(git.getRepository.resolve(pullreq.branch)).foreach { objectId =>
                  val revCommit = JGitUtil.getRevCommitFromId(git, objectId)
                  val beforeSha = if (revCommit.getParentCount > 0) Some(revCommit.getParent(0).getName) else None
                  triggerCDRun(
                    config = config,
                    triggerType = CDStatus.TriggerPullRequestMerged,
                    action = CDStatus.Deploy,
                    sourceUserName = pullreq.userName,
                    sourceRepositoryName = pullreq.repositoryName,
                    buildBranch = pullreq.branch,
                    sha = objectId.name,
                    commitMessage = revCommit.getShortMessage,
                    commitUserName = revCommit.getCommitterIdent.getName,
                    commitMailAddress = revCommit.getCommitterIdent.getEmailAddress,
                    commitBeforeSha = beforeSha,
                    actor = actor,
                    pullRequestId = Some(pullreq.issueId),
                    pullRequestTitle = Some(issue.title),
                    pullRequestTargetBranch = Some(pullreq.branch)
                  )
                }
              }
            } else {
              val sourceRepoDir = getRepositoryDir(pullreq.requestUserName, pullreq.requestRepositoryName)
              Using.resource(Git.open(sourceRepoDir)) { git =>
                Option(git.getRepository.resolve(pullreq.commitIdTo)).foreach { objectId =>
                  val revCommit = JGitUtil.getRevCommitFromId(git, objectId)
                  val beforeSha = if (revCommit.getParentCount > 0) Some(revCommit.getParent(0).getName) else None
                  triggerCDRun(
                    config = config,
                    triggerType = CDStatus.TriggerPullRequest,
                    action = CDStatus.Deploy,
                    sourceUserName = pullreq.requestUserName,
                    sourceRepositoryName = pullreq.requestRepositoryName,
                    buildBranch = pullreq.requestBranch,
                    sha = pullreq.commitIdTo,
                    commitMessage = revCommit.getShortMessage,
                    commitUserName = revCommit.getCommitterIdent.getName,
                    commitMailAddress = revCommit.getCommitterIdent.getEmailAddress,
                    commitBeforeSha = beforeSha,
                    actor = actor,
                    pullRequestId = Some(pullreq.issueId),
                    pullRequestTitle = Some(issue.title),
                    pullRequestTargetBranch = Some(pullreq.branch)
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  override def created(issue: gitbucket.core.model.Issue, repository: RepositoryService.RepositoryInfo)(implicit session: Session, context: gitbucket.core.controller.Context): Unit =
    triggerForPullRequest(issue, repository, merged = false)

  override def reopened(issue: gitbucket.core.model.Issue, repository: RepositoryService.RepositoryInfo)(implicit session: Session, context: gitbucket.core.controller.Context): Unit =
    triggerForPullRequest(issue, repository, merged = false)

  override def merged(issue: gitbucket.core.model.Issue, repository: RepositoryService.RepositoryInfo)(implicit session: Session, context: gitbucket.core.controller.Context): Unit =
    triggerForPullRequest(issue, repository, merged = true)
}

class CDRepositoryHook extends RepositoryHook with CDService with AccountService with RepositoryService {
  override def deleted(owner: String, repository: String)(implicit session: Session): Unit = {
    deleteCDRepositoryData(owner, repository)
  }

  override def renamed(owner: String, repository: String, newRepository: String)(implicit session: Session): Unit = {
    renameCDRepositoryData(owner, repository, newRepository)
  }
}
