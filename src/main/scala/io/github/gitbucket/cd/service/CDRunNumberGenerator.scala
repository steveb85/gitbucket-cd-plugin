package io.github.gitbucket.cd.service

import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, RepositoryService}
import io.github.gitbucket.cd.model.Profile._

object CDRunNumberGenerator extends CDService with AccountService with RepositoryService {

  private val counts = scala.collection.mutable.HashMap.empty[(String, String), Int]

  def next(userName: String, repositoryName: String)(implicit s: Session): Int = synchronized {
    val current = counts.getOrElse(
      (userName, repositoryName),
      CDRuns
        .filter(t => t.userName === userName.bind && t.repositoryName === repositoryName.bind)
        .map(_.runNumber)
        .list
        .maxOption
        .getOrElse(0)
    )
    val nextNumber = current + 1
    counts.put((userName, repositoryName), nextNumber)
    nextNumber
  }
}
