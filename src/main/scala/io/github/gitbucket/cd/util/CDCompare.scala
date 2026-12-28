package io.github.gitbucket.cd.util

import java.io.File

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.{RevCommit, RevWalk}

import scala.util.Using
import scala.util.control.NonFatal

/**
 * Repo-wide commit-graph comparison between a deployed commit and an integration ref.
 * This is deliberately not an affected-application count.
 */
object CDCompare {

  sealed trait Result {
    def label: String
  }

  case object Unknown extends Result {
    override val label: String = "Unknown"
  }

  case class Counts(ahead: Int, behind: Int, integrationRef: String) extends Result {
    override def label: String = (ahead, behind) match {
      case (0, 0) => s"Matches branch $integrationRef"
      case (a, 0) => s"$a ${commitWord(a)} ahead of branch $integrationRef"
      case (0, b) => s"$b ${commitWord(b)} behind branch $integrationRef"
      case (a, b) => s"$a ${commitWord(a)} ahead, $b ${commitWord(b)} behind branch $integrationRef"
    }
  }

  case class Diverged(integrationRef: String) extends Result {
    override val label: String = s"Diverged from branch $integrationRef"
  }

  private def commitWord(count: Int): String = if (count == 1) "commit" else "commits"

  /** Memoize comparison results for the lifetime of one rendered page/request. */
  def memoized(compare: (String, String) => Result): (String, String) => Result = {
    val cache = scala.collection.mutable.HashMap.empty[(String, String), Result]
    (sha: String, ref: String) => {
      val key = (Option(sha).getOrElse("").trim, Option(ref).getOrElse("").trim)
      cache.getOrElseUpdate(key, compare(key._1, key._2))
    }
  }

  def compare(repositoryDir: File, deployedSha: String, integrationRef: String): Result = {
    val sha = Option(deployedSha).getOrElse("").trim
    val ref = Option(integrationRef).getOrElse("").trim
    if (sha.isEmpty || ref.isEmpty || !repositoryDir.exists()) {
      Unknown
    } else {
      try {
        Using.resource(Git.open(repositoryDir)) { git =>
          val repository = git.getRepository
          val deployedId = Option(repository.resolve(s"$sha^{commit}"))
          val integrationId = Seq(
            ref,
            s"refs/heads/$ref",
            s"refs/remotes/origin/$ref",
            s"refs/tags/$ref"
          ).iterator
            .map(repository.resolve)
            .find(_ != null)
          (deployedId, integrationId) match {
            case (Some(deployed), Some(integration)) =>
              Using.resource(new RevWalk(repository)) { walk =>
                val deployedCommit = walk.parseCommit(deployed)
                val integrationCommit = walk.parseCommit(integration)
                if (!haveCommonCommit(walk, deployedCommit, integrationCommit)) {
                  Diverged(ref)
                } else {
                  val ahead = countCommits(walk, deployedCommit, integrationCommit)
                  val behind = countCommits(walk, integrationCommit, deployedCommit)
                  Counts(ahead, behind, ref)
                }
              }
            case _ => Unknown
          }
        }
      } catch {
        case NonFatal(_) => Unknown
      }
    }
  }

  private def haveCommonCommit(walk: RevWalk, a: RevCommit, b: RevCommit): Boolean = {
    walk.reset()
    walk.markStart(a)
    val reachable = scala.collection.mutable.HashSet.empty[ObjectId]
    var commit = walk.next()
    while (commit != null) {
      reachable += commit.getId
      commit = walk.next()
    }
    walk.reset()
    walk.markStart(b)
    commit = walk.next()
    while (commit != null && !reachable.contains(commit.getId)) {
      commit = walk.next()
    }
    commit != null
  }

  private def countCommits(walk: RevWalk, from: RevCommit, exclude: RevCommit): Int = {
    walk.reset()
    walk.markStart(from)
    walk.markUninteresting(exclude)
    var count = 0
    var commit = walk.next()
    while (commit != null) {
      count += 1
      commit = walk.next()
    }
    count
  }
}
