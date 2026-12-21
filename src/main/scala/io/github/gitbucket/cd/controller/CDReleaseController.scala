package io.github.gitbucket.cd.controller

import gitbucket.core.api.{ApiRelease, CreateARelease, JsonFormat}
import gitbucket.core.controller.{Context, ReleaseController}
import gitbucket.core.model.Account
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.util.Implicits.context2ApiJsonFormatContext
import gitbucket.core.util.{RepositoryName}
import io.github.gitbucket.cd.service.CDReleaseTrigger
import org.scalatra.BadRequest
import org.slf4j.LoggerFactory

import scala.util.control.NonFatal

/**
 * Fallback release route when the CI plugin is not installed (its release controller shadows
 * this route when present and notifies CD through the release listener attribute). If this
 * controller happens to be registered first, it notifies the CI plugin's release listener too.
 */
class CDReleaseController extends ReleaseController {

  private val logger = LoggerFactory.getLogger(classOf[CDReleaseController])

  override def createRelease(owner: String, repository: String, name: String, content: Option[String],
                             tag: String, loginAccount: Account)
                            (implicit context: Context, s: Session): Int = {
    val result = super.createRelease(owner, repository, name, content, tag, loginAccount)
    try {
      CDReleaseTrigger.trigger(owner, repository, tag, name, loginAccount.userName)
    } catch {
      case NonFatal(_) => ()
    }
    notifyCIRelease(owner, repository, tag, name, loginAccount)
    result
  }

  private def notifyCIRelease(owner: String, repository: String, tag: String, name: String, loginAccount: Account): Unit = {
    try {
      Option(request.getServletContext)
        .flatMap(ctx => Option(ctx.getAttribute("gitbucket-ci-release-listener")))
        .foreach { listener =>
          val method = listener.getClass.getMethod(
            "releaseCreated",
            classOf[String], classOf[String], classOf[String], classOf[String], classOf[String]
          )
          method.invoke(listener, owner, repository, tag, name, loginAccount.userName)
        }
    } catch {
      case NonFatal(e) => logger.warn(s"CD: could not notify the CI plugin about release $tag in $owner/$repository", e)
    }
  }

  post("/api/v3/repos/:owner/:repository/releases")(writableUsersOnly { repository =>
    import gitbucket.core.util.Implicits.request2Session
    extractFromJsonBody[CreateARelease].map { data =>
      createRelease(
        repository.owner,
        repository.name,
        data.name.getOrElse(data.tag_name),
        data.body,
        data.tag_name,
        context.loginAccount.get
      )
      val release = getRelease(repository.owner, repository.name, data.tag_name).get
      val assets = getReleaseAssets(repository.owner, repository.name, data.tag_name)
      JsonFormat(ApiRelease(release, assets, context.loginAccount.get, RepositoryName(repository)))
    } getOrElse BadRequest()
  })
}
