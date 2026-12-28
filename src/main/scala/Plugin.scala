import javax.servlet.ServletContext

import gitbucket.core.controller.Context
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.plugin._
import gitbucket.core.service.RepositoryService.RepositoryInfo
import gitbucket.core.service.SystemSettingsService
import gitbucket.core.service.SystemSettingsService.SystemSettings
import gitbucket.core.servlet.Database
import io.github.gitbucket.cd.controller.{CDApiController, CDController, CDReleaseController}
import io.github.gitbucket.cd.hook.{CDCommitHook, CDPullRequestHook, CDRepositoryHook}
import io.github.gitbucket.cd.service._
import io.github.gitbucket.solidbase.migration.LiquibaseMigration
import io.github.gitbucket.solidbase.model.Version

class Plugin extends gitbucket.core.plugin.Plugin {

  override val pluginId: String = "cd"

  override val pluginName: String = "CD Plugin"

  override val description: String =
    "Adds deployment runs, logs, deployment status and manual promote/rollback actions to GitBucket."

  override val versions: List[Version] = List(
    new Version("0.1.0",
      new LiquibaseMigration("update/gitbucket-cd_0.1.0.xml")),
    new Version("0.2.0"),
    new Version("0.3.0",
      new LiquibaseMigration("update/gitbucket-cd_0.3.0.xml")),
    new Version("0.4.0",
      new LiquibaseMigration("update/gitbucket-cd_0.4.0.xml")),
    new Version("0.4.1"),
    new Version("0.4.2",
      new LiquibaseMigration("update/gitbucket-cd_0.4.2.xml")),
    new Version("0.4.3"),
    new Version("0.4.4"),
    new Version("0.4.5"),
    new Version("0.4.6"),
    new Version("0.4.7",
      new LiquibaseMigration("update/gitbucket-cd_0.4.7.xml")),
    new Version("0.4.8"),
    new Version("0.4.9"),
    new Version("0.4.10"),
    new Version("0.4.11"),
    new Version("0.4.12")
  )

  override val anonymousAccessiblePaths: Seq[String] = Seq("/api/cd/v1")

  override val controllers = Seq(
    "/*" -> new CDController(),
    "/*" -> new CDReleaseController(),
    "/api/cd/v1/*" -> new CDApiController()
  )

  override val repositoryMenus = Seq(
    (repository: RepositoryInfo, context: Context) =>
      Some(Link("deployments", "Deployments", "/deployments", Some("package"))),
    (repository: RepositoryInfo, context: Context) =>
      Some(Link("deployment-logs", "Deployment logs", "/deployments/runs", Some("list-unordered")))
  )

  override val repositorySettingTabs = Seq(
    (repository: RepositoryInfo, context: Context) =>
      Some(Link("deployments", "Deployments", "settings/deployments"))
  )

  override val systemSettingMenus: Seq[(Context) => Option[Link]] = Seq(
    (ctx: Context) => Some(Link("cd", "CD Tokens", "admin/cd", Some("key")))
  )

  override val receiveHooks: Seq[ReceiveHook] = Seq(new CDCommitHook())
  override val repositoryHooks: Seq[RepositoryHook] = Seq(new CDRepositoryHook())
  override val pullRequestHooks: Seq[PullRequestHook] = Seq(new CDPullRequestHook())

  override def initialize(registry: PluginRegistry, context: ServletContext, settings: SystemSettings): Unit = {
    super.initialize(registry, context, settings)
    CDRuntime.servletContext = context
    context.setAttribute(CDReleaseTrigger.AttributeName, new CDReleaseListener())
    Database() withTransaction { implicit session =>
      CDRunMaintenance.recoverInterruptedCDRuns()
    }
    CDRunManager.start()
    CDRunGate.start()
  }

  override def shutdown(registry: PluginRegistry, context: ServletContext,
                        settings: SystemSettingsService.SystemSettings): Unit = {
    CDRunGate.stop()
    CDRunManager.shutdown()
    context.removeAttribute(CDReleaseTrigger.AttributeName)
    if (CDRuntime.servletContext == context) {
      CDRuntime.servletContext = null
    }
    super.shutdown(registry, context, settings)
  }
}
