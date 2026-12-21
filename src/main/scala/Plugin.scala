import gitbucket.core.controller.Context
import gitbucket.core.plugin._
import gitbucket.core.service.RepositoryService.RepositoryInfo
import io.github.gitbucket.cd.controller.{CDApiController, CDController}
import io.github.gitbucket.solidbase.migration.LiquibaseMigration
import io.github.gitbucket.solidbase.model.Version

class Plugin extends gitbucket.core.plugin.Plugin {

  override val pluginId: String = "cd"

  override val pluginName: String = "CD Plugin"

  override val description: String =
    "Adds a read-only deployment overview (targets, environments, artifacts and versions) to GitBucket."

  override val versions: List[Version] = List(
    new Version("0.1.0",
      new LiquibaseMigration("update/gitbucket-cd_0.1.0.xml")),
    new Version("0.2.0"),
    new Version("0.3.0",
      new LiquibaseMigration("update/gitbucket-cd_0.3.0.xml"))
  )

  override val controllers = Seq(
    "/*" -> new CDController(),
    "/api/cd/v1/*" -> new CDApiController()
  )

  override val repositoryMenus = Seq(
    (repository: RepositoryInfo, context: Context) =>
      Some(Link("deployments", "Deployments", "/deployments", Some("package")))
  )

  override val repositorySettingTabs = Seq(
    (repository: RepositoryInfo, context: Context) =>
      Some(Link("deployments", "Deployments", "settings/deployments"))
  )

  override val systemSettingMenus: Seq[(Context) => Option[Link]] = Seq(
    (ctx: Context) => Some(Link("cd", "CD Tokens", "admin/cd", Some("key")))
  )
}
