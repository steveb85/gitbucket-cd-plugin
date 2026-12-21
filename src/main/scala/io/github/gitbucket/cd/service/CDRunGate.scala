package io.github.gitbucket.cd.service

import java.util.Date

import gitbucket.core.model.CommitState
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, CommitStatusService, RepositoryService, SystemSettingsService}
import gitbucket.core.servlet.Database
import io.github.gitbucket.cd.model.CDRun
import io.github.gitbucket.cd.util.CDStatus
import org.slf4j.LoggerFactory

import scala.util.control.NonFatal

/**
 * Polls runs waiting on required commit status contexts (for example `gitbucket-ci`) and queues
 * them once every required context is successful, or fails them if a required context failed.
 */
object CDRunGate {

  private val logger = LoggerFactory.getLogger(CDRunGate.getClass)
  private val IntervalMillis = 2000L

  @volatile private var thread: Thread = _

  private object Store extends CDService
    with AccountService with RepositoryService with CommitStatusService
    with SystemSettingsService with CDRunControl

  def start(): Unit = synchronized {
    if (thread == null) {
      val worker = new Thread(new Runnable {
        override def run(): Unit = loop()
      }, "gitbucket-cd-run-gate")
      worker.setDaemon(true)
      thread = worker
      worker.start()
    }
  }

  def stop(): Unit = synchronized {
    if (thread != null) {
      thread.interrupt()
      thread = null
    }
  }

  private def loop(): Unit = {
    try {
      while (!Thread.currentThread().isInterrupted) {
        try {
          syncOnce()
        } catch {
          case NonFatal(error) => logger.warn("CD run gate failed", error)
        }
        try {
          Thread.sleep(IntervalMillis)
        } catch {
          case _: InterruptedException => Thread.currentThread().interrupt()
        }
      }
    } catch {
      case _: InterruptedException => ()
    }
  }

  private[service] def syncOnce(): Unit = {
    val toQueue = scala.collection.mutable.ListBuffer.empty[(CDRun, String)]
    Database() withTransaction { implicit session =>
      Store.loadCDWaitingRuns().foreach { run =>
        val contexts = run.requiredContexts.getOrElse("").split(",").iterator.map(_.trim).filter(_.nonEmpty).toSeq.distinct
        if (contexts.isEmpty) {
          val queued = run.copy(status = CDStatus.RunQueued)
          Store.saveCDRun(queued)
          Store.updateCDRunCommitStatus(queued, CommitState.PENDING, Some("Deployment queued"))
          toQueue += ((queued, Store.currentBaseUrl))
        } else {
          val latestByContext = Store.getCommitStatuses(run.userName, run.repositoryName, run.sha)
            .groupBy(_.context)
            .map { case (context, statuses) => context -> statuses.maxBy(_.updatedDate.getTime) }
          val failed = contexts.filter { context =>
            latestByContext.get(context).exists(status =>
              status.state == CommitState.FAILURE || status.state == CommitState.ERROR
            )
          }
          val missing = contexts.filterNot(context =>
            latestByContext.get(context).exists(_.state == CommitState.SUCCESS)
          )
          if (failed.nonEmpty) {
            val now = new Date()
            val failedRun = run.copy(
              status = CDStatus.RunFailure,
              endTime = Some(now),
              logOutput = Some(
                run.logOutput.getOrElse("") +
                  s"Required status checks failed: ${failed.mkString(", ")}\n"
              )
            )
            Store.saveCDRun(failedRun)
            Store.updateCDRunCommitStatus(failedRun, CommitState.FAILURE, Some(s"Required status checks failed: ${failed.mkString(", ")}"))
            Store.completeCDRun(failedRun, CDStatus.RunFailure, now)
          } else if (missing.isEmpty) {
            val queued = run.copy(status = CDStatus.RunQueued)
            Store.saveCDRun(queued)
            Store.updateCDRunCommitStatus(queued, CommitState.PENDING, Some("Deployment queued"))
            toQueue += ((queued, Store.currentBaseUrl))
          }
        }
      }
    }
    toQueue.foreach { case (run, baseUrl) =>
      CDRunManager.submit(run, baseUrl)
    }
  }
}
