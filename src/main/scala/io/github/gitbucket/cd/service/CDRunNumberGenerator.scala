package io.github.gitbucket.cd.service

import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, RepositoryService}

object CDRunNumberGenerator extends CDService with AccountService with RepositoryService {

  private val counts = scala.collection.mutable.HashMap.empty[(String, String), Int]

  def next(userName: String, repositoryName: String)(implicit s: Session): Int = synchronized {
    val current = counts.getOrElse(
      (userName, repositoryName),
      loadCDRuns(userName, repositoryName).map(_.runNumber).maxOption.getOrElse(0)
    )
    val nextNumber = current + 1
    counts.put((userName, repositoryName), nextNumber)
    nextNumber
  }
}
