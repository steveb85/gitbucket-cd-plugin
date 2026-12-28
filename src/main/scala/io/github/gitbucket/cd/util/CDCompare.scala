package io.github.gitbucket.cd.util

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.{ConcurrentHashMap, TimeUnit}
import java.util.concurrent.atomic.AtomicLong

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.{ObjectId, Repository}
import org.eclipse.jgit.revwalk.{RevCommit, RevWalk}
import org.eclipse.jgit.revwalk.filter.RevFilter

import scala.collection.mutable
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

  private sealed trait GraphResult
  private case class GraphCounts(ahead: Int, behind: Int) extends GraphResult
  private case object GraphDiverged extends GraphResult
  private case object GraphUnknown extends GraphResult

  private case class GitResult(exitCode: Int, output: String)

  private val SharedCache = new ConcurrentHashMap[String, GraphResult]()
  private val MaxSharedCacheEntries = 10000
  private val GraphComputations = new AtomicLong(0L)
  @volatile private var nativeGitDisabled = false

  private def commitWord(count: Int): String = if (count == 1) "commit" else "commits"

  /** Memoize comparison results for the lifetime of one rendered page/request. */
  def memoized(compare: (String, String) => Result): (String, String) => Result = {
    val cache = scala.collection.mutable.HashMap.empty[(String, String), Result]
    (sha: String, ref: String) => {
      val key = (Option(sha).getOrElse("").trim, Option(ref).getOrElse("").trim)
      cache.getOrElseUpdate(key, compare(key._1, key._2))
    }
  }

  /**
   * Per-page comparison session. Resolves each deployed SHA/ref once per page, memoizes results
   * within the page and reuses the process-wide commit-graph cache across page loads.
   */
  def session(repositoryDir: File): Session = new Session(repositoryDir)

  final class Session private[cd] (repositoryDir: File) extends AutoCloseable with ((String, String) => Result) {
    private val repositoryPath = try repositoryDir.getCanonicalPath
    catch { case NonFatal(_) => repositoryDir.getAbsolutePath }

    private val git: Option[Git] =
      if (repositoryDir.exists()) {
        try Some(Git.open(repositoryDir))
        catch { case NonFatal(_) => None }
      } else {
        None
      }
    private val repository: Option[Repository] = git.map(_.getRepository)
    private val resolved = mutable.HashMap.empty[String, Option[ObjectId]]
    private val memo = mutable.HashMap.empty[(String, String), Result]

    private def resolveDeployed(sha: String): Option[ObjectId] =
      resolved.getOrElseUpdate(
        "sha:" + sha,
        repository.flatMap(repo => Option(repo.resolve(s"$sha^{commit}")))
      )

    private def resolveIntegrationRef(ref: String): Option[ObjectId] =
      resolved.getOrElseUpdate(
        "ref:" + ref,
        repository.flatMap { repo =>
          Seq(ref, s"refs/heads/$ref", s"refs/remotes/origin/$ref", s"refs/tags/$ref").iterator
            .map(value => Option(repo.resolve(value)))
            .collectFirst { case Some(id) => id }
        }
      )

    override def apply(deployedSha: String, integrationRef: String): Result = {
      val sha = Option(deployedSha).getOrElse("").trim
      val ref = Option(integrationRef).getOrElse("").trim
      if (sha.isEmpty || ref.isEmpty || repository.isEmpty) {
        Unknown
      } else {
        memo.getOrElseUpdate(
          (sha, ref),
          (resolveDeployed(sha), resolveIntegrationRef(ref)) match {
            case (Some(deployedId), Some(integrationId)) =>
              val graph =
                if (deployedId == integrationId) GraphCounts(0, 0)
                else CDCompare.cachedGraph(repositoryDir, repositoryPath, repository.get, deployedId, integrationId)
              graph match {
                case GraphCounts(ahead, behind) => Counts(ahead, behind, ref)
                case GraphDiverged => Diverged(ref)
                case GraphUnknown => Unknown
              }
            case _ => Unknown
          }
        )
      }
    }

    override def close(): Unit = git.foreach { instance =>
      try instance.close()
      catch { case NonFatal(_) => () }
    }
  }

  def compare(repositoryDir: File, deployedSha: String, integrationRef: String): Result = {
    val sha = Option(deployedSha).getOrElse("").trim
    val ref = Option(integrationRef).getOrElse("").trim
    if (sha.isEmpty || ref.isEmpty || !repositoryDir.exists()) {
      Unknown
    } else {
      try Using.resource(session(repositoryDir))(_.apply(sha, ref))
      catch { case NonFatal(_) => Unknown }
    }
  }

  private def cachedGraph(
    repositoryDir: File,
    repositoryPath: String,
    repository: Repository,
    deployedId: ObjectId,
    integrationId: ObjectId
  ): GraphResult = {
    val key = s"$repositoryPath\u0000${deployedId.name}\u0000${integrationId.name}"
    val cached = SharedCache.get(key)
    if (cached != null) {
      cached
    } else {
      GraphComputations.incrementAndGet()
      val computed = computeGraph(repositoryDir, repository, deployedId, integrationId)
      computed match {
        case GraphUnknown => GraphUnknown
        case value =>
          if (SharedCache.size() >= MaxSharedCacheEntries) {
            SharedCache.clear()
          }
          val existing = SharedCache.putIfAbsent(key, value)
          if (existing != null) existing else value
      }
    }
  }

  private def computeGraph(
    repositoryDir: File,
    repository: Repository,
    deployedId: ObjectId,
    integrationId: ObjectId
  ): GraphResult = {
    nativeGraph(repositoryDir, deployedId.name, integrationId.name).getOrElse {
      try {
        jgitGraph(repository, deployedId, integrationId)
      } catch {
        case NonFatal(_) => GraphUnknown
      }
    }
  }

  private def nativeGraph(repositoryDir: File, left: String, right: String): Option[GraphResult] = {
    runGit(repositoryDir, Seq("merge-base", left, right)) match {
      case Some(GitResult(0, output)) if output.nonEmpty =>
        runGit(repositoryDir, Seq("rev-list", "--left-right", "--count", s"$left...$right")).flatMap {
          case GitResult(0, output) =>
            val parts = output.split("\\s+").filter(_.nonEmpty)
            if (parts.length == 2) {
              try Some(GraphCounts(parts(0).toInt, parts(1).toInt))
              catch { case _: NumberFormatException => None }
            } else {
              None
            }
          case _ => None
        }
      case Some(GitResult(1, _)) =>
        Some(GraphDiverged)
      case _ =>
        None
    }
  }

  private def runGit(repositoryDir: File, args: Seq[String]): Option[GitResult] = {
    if (nativeGitDisabled) return None
    var process: Process = null
    try {
      val command = Seq("git", "-C", repositoryDir.getAbsolutePath, "--no-pager") ++ args
      process = new ProcessBuilder(command: _*).redirectErrorStream(true).start()
      process.getOutputStream.close()
      if (!process.waitFor(15, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        None
      } else {
        val output = new String(process.getInputStream.readAllBytes(), StandardCharsets.UTF_8).trim
        Some(GitResult(process.exitValue(), output))
      }
    } catch {
      case _: java.io.IOException =>
        nativeGitDisabled = true
        None
      case NonFatal(_) =>
        None
    } finally {
      if (process != null) {
        try process.getInputStream.close()
        catch { case NonFatal(_) => () }
        try process.getErrorStream.close()
        catch { case NonFatal(_) => () }
        try process.getOutputStream.close()
        catch { case NonFatal(_) => () }
        if (process.isAlive) {
          process.destroyForcibly()
        }
      }
    }
  }

  private def jgitGraph(repository: Repository, deployedId: ObjectId, integrationId: ObjectId): GraphResult = {
    Using.resource(new RevWalk(repository)) { walk =>
      walk.setRetainBody(false)
      val deployed = walk.parseCommit(deployedId)
      val integration = walk.parseCommit(integrationId)
      if (walk.isMergedInto(deployed, integration)) {
        GraphCounts(0, countCommits(walk, integration, deployed))
      } else if (walk.isMergedInto(integration, deployed)) {
        GraphCounts(countCommits(walk, deployed, integration), 0)
      } else {
        walk.reset()
        walk.setRevFilter(RevFilter.MERGE_BASE)
        walk.markStart(deployed)
        walk.markStart(integration)
        val mergeBase = walk.next()
        if (mergeBase == null) {
          GraphDiverged
        } else {
          GraphCounts(
            countCommits(walk, deployed, mergeBase),
            countCommits(walk, integration, mergeBase)
          )
        }
      }
    }
  }

  private def countCommits(walk: RevWalk, from: RevCommit, exclude: RevCommit): Int = {
    walk.reset()
    walk.setRevFilter(RevFilter.ALL)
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

  private[cd] def clearSharedCacheForTests(): Unit = {
    SharedCache.clear()
    GraphComputations.set(0L)
    nativeGitDisabled = false
  }

  private[cd] def graphComputationsForTests: Long = GraphComputations.get()

  private[cd] def sharedCacheSizeForTests: Int = SharedCache.size()
}
