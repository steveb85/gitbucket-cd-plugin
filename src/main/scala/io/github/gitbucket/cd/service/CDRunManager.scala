package io.github.gitbucket.cd.service

import java.io.{BufferedReader, File, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.util.{Date, UUID}
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicReference}

import gitbucket.core.model.CommitState
import gitbucket.core.model.Profile.profile.blockingApi._
import gitbucket.core.service.{AccountService, CommitStatusService, RepositoryService, SystemSettingsService}
import gitbucket.core.servlet.Database
import gitbucket.core.util.Directory.getRepositoryDir
import io.github.gitbucket.cd.model.{CDRun, CDServiceToken}
import io.github.gitbucket.cd.util.{CDGitCheckout, CDRunEnvironment, CDStatus, CDTokenAuth, CDUtils}
import org.apache.commons.io.FileUtils
import org.slf4j.LoggerFactory

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

case class CDRunJob(run: CDRun, apiBaseUrl: String)

object CDRunManager {

  private val logger = LoggerFactory.getLogger(CDRunManager.getClass)
  private val queue = new LinkedBlockingQueue[CDRunJob]()
  private val workers = new LinkedBlockingQueue[CDRunWorker]()
  private val workerCount = 2
  private val workerCounter = new AtomicInteger(0)
  @volatile private var stopping = false

  def start(): Unit = synchronized {
    stopping = false
    ensureWorkersLocked()
  }

  private def ensureWorkersLocked(): Unit = {
    if (!stopping) {
      workers.asScala.filterNot(_.isAlive).foreach(workers.remove)
      (workers.size until workerCount).foreach { _ =>
        val worker = new CDRunWorker(queue, workers)
        worker.setName(s"gitbucket-cd-worker-${workerCounter.incrementAndGet()}")
        worker.setDaemon(true)
        workers.add(worker)
        worker.start()
      }
    }
  }

  private[service] def workerExited(worker: CDRunWorker): Unit = synchronized {
    workers.remove(worker)
    ensureWorkersLocked()
  }

  def shutdown(): Unit = synchronized {
    stopping = true
    workers.asScala.foreach(_.interrupt())
  }

  def submit(run: CDRun, apiBaseUrl: String): Unit = {
    queue.add(CDRunJob(run, apiBaseUrl))
  }

  def cancel(userName: String, repositoryName: String, runNumber: Int): Boolean = {
    workers.asScala
      .find(_.currentJob.exists(job =>
        job.run.userName == userName && job.run.repositoryName == repositoryName && job.run.runNumber == runNumber
      ))
      .exists { worker =>
        worker.cancel()
        true
      }
  }

  def liveOutput(userName: String, repositoryName: String, runNumber: Int): Option[String] = {
    workers.asScala
      .find(_.currentJob.exists(job =>
        job.run.userName == userName && job.run.repositoryName == repositoryName && job.run.runNumber == runNumber
      ))
      .map(_.currentOutput)
  }
}

class CDRunWorker(queue: LinkedBlockingQueue[CDRunJob], workers: LinkedBlockingQueue[CDRunWorker])
  extends Thread
  with CDService with AccountService with RepositoryService with CommitStatusService
  with SystemSettingsService with CDRunControl {

  private val logger = LoggerFactory.getLogger(classOf[CDRunWorker])
  private val runningJob = new AtomicReference[Option[CDRunJob]](None)
  private val processRef = new AtomicReference[Option[Process]](None)
  private val canceled = new AtomicBoolean(false)
  private val sb = new StringBuffer()

  def currentJob: Option[CDRunJob] = runningJob.get()
  def currentOutput: String = sb.toString

  def cancel(): Unit = {
    canceled.set(true)
    processRef.get().foreach { process =>
      try {
        process.destroyForcibly()
      } catch {
        case NonFatal(_) => ()
      }
    }
  }

  private class CDRunCanceledException extends RuntimeException("Deployment canceled.")

  override def run(): Unit = {
    try {
      while (!Thread.currentThread().isInterrupted) {
        val job = queue.poll(500, TimeUnit.MILLISECONDS)
        if (job != null) {
          try {
            processJob(job)
          } catch {
            case NonFatal(error) => logger.error(s"CD run failed unexpectedly: ${job.run.userName}/${job.run.repositoryName}#${job.run.runNumber}", error)
          }
        }
      }
    } catch {
      case _: InterruptedException => ()
      case error: Throwable =>
        try logger.error(s"CD worker ${Thread.currentThread().getName} terminated unexpectedly", error)
        catch { case _: Throwable => () }
    } finally {
      CDRunManager.workerExited(this)
    }
  }

  private def processJob(job: CDRunJob): Unit = {
    runningJob.set(Some(job))
    canceled.set(false)
    processRef.set(None)
    sb.setLength(0)
    try {
      claimQueuedRun(job.run).foreach { run =>
        val startTime = new Date()
        if (run.retryOfRunNumber.isDefined) {
          sb.append(s"Retry of run #${run.retryOfRunNumber.get} requested by ${run.actor}\n")
        }
        val runDir = CDUtils.getRunDir(run.userName, run.repositoryName, run.runNumber)
        val workspace = new File(runDir, "workspace")
        val reportToken = CDTokenAuth.generateRawToken()
        var exitCode: Option[Int] = None
        var finalStatus: String = CDStatus.RunFailure
        var timedOut = false

        try {
          Database() withTransaction { implicit session =>
            saveCDServiceToken(CDServiceToken(
              userName = run.userName,
              repositoryName = run.repositoryName,
              tokenId = UUID.randomUUID().toString,
              label = runTokenLabel(run),
              tokenHash = CDTokenAuth.hashToken(reportToken),
              scopes = CDTokenAuth.scopeString(Seq(CDStatus.ScopeReport)),
              createdBy = run.actor,
              createdAt = startTime,
              lastUsedAt = None,
              revokedAt = None
            ))
          }

          val artifactSha: Option[String] = Database() withTransaction { implicit session =>
            (for {
              targetKey <- run.targetKey
              artifactId <- run.artifactId
            } yield loadCDArtifacts(run.userName, run.repositoryName, targetKey)
              .find(_.artifactId == artifactId)
              .map(_.sourceSha)).flatten
          }

          val env = CDRunEnvironment.build(run, runDir, workspace, job.apiBaseUrl, reportToken, artifactSha)
          runDir.mkdirs()
          prepareWorkspace(run, workspace)
          val command = prepareCommand(run, runDir, workspace)
          val result = executeProcess(command, workspace, env)
          exitCode = Some(result.exitCode)
          timedOut = result.timedOut
          finalStatus =
            if (canceled.get()) CDStatus.RunCanceled
            else if (result.timedOut || result.exitCode != 0) CDStatus.RunFailure
            else CDStatus.RunSuccess
        } catch {
          case _: CDRunCanceledException =>
            finalStatus = CDStatus.RunCanceled
          case error: OutOfMemoryError =>
            sb.append(s"OutOfMemoryError: ${Option(error.getMessage).getOrElse("Java heap space")}\n")
            try logger.error(
              s"CD run ${run.userName}/${run.repositoryName}#${run.runNumber} ran out of memory: " +
                Option(error.getMessage).getOrElse("Java heap space")
            ) catch { case _: Throwable => () }
            finalStatus = if (canceled.get()) CDStatus.RunCanceled else CDStatus.RunFailure
          case NonFatal(error) =>
            if (!canceled.get()) {
              sb.append(Option(error.getMessage).getOrElse(error.toString)).append("\n")
              logger.warn(s"CD run ${run.userName}/${run.repositoryName}#${run.runNumber} failed", error)
            }
            finalStatus = if (canceled.get()) CDStatus.RunCanceled else CDStatus.RunFailure
        } finally {
          val endTime = new Date()
          val output = sb.toString
          try {
            Database() withTransaction { implicit session =>
              val finalRun = run.copy(
                status = finalStatus,
                endTime = Some(endTime),
                exitCode = exitCode,
                logOutput = Some(output)
              )
              saveCDRun(finalRun)
              val description = finalStatus match {
                case CDStatus.RunSuccess => "Deployment succeeded"
                case CDStatus.RunCanceled => "Deployment canceled"
                case _ if timedOut => "Deployment timed out"
                case _ => exitCode.map(code => s"Deployment failed (exit $code)").getOrElse("Deployment failed")
              }
              updateCDRunCommitStatus(
                finalRun,
                if (finalStatus == CDStatus.RunSuccess) CommitState.SUCCESS else CommitState.FAILURE,
                Some(description)
              )
              completeCDRun(finalRun, finalStatus, endTime)
            }
          } finally {
            FileUtils.deleteQuietly(runDir)
          }
        }
      }
    } finally {
      runningJob.set(None)
      processRef.set(None)
    }
  }

  private def claimQueuedRun(candidate: CDRun): Option[CDRun] = {
    val deadline = System.currentTimeMillis() + 5000L
    var claimed: Option[CDRun] = None
    var done = false
    while (!done && claimed.isEmpty && System.currentTimeMillis() < deadline) {
      Database() withTransaction { implicit session =>
        loadCDRun(candidate.userName, candidate.repositoryName, candidate.runNumber) match {
          case Some(current) if current.status == CDStatus.RunQueued =>
            val started = current.copy(status = CDStatus.RunRunning, startTime = Some(new Date()))
            saveCDRun(started)
            updateCDRunCommitStatus(started, CommitState.PENDING, Some("Deployment running"))
            claimed = Some(started)
            done = true
          case Some(_) => done = true
          case None => ()
        }
      }
      if (!done && claimed.isEmpty) {
        try Thread.sleep(100) catch { case _: InterruptedException => Thread.currentThread().interrupt(); done = true }
      }
    }
    claimed
  }

  private def prepareWorkspace(run: CDRun, workspace: File): Unit = {
    if (workspace.exists()) {
      FileUtils.deleteDirectory(workspace)
    }
    workspace.getParentFile.mkdirs()
    val sourceDir = getRepositoryDir(run.sourceUserName, run.sourceRepositoryName)
    val commands = Seq(
      CDGitCheckout.cloneCommand(sourceDir, workspace),
      CDGitCheckout.checkoutCommand(workspace, run.sha)
    )
    commands.foreach { command =>
      if (canceled.get()) {
        sb.append("Deployment canceled.\n")
        throw new CDRunCanceledException
      }
      val result = executeCommand(
        command = command,
        directory = workspace.getParentFile,
        extraEnv = CDGitCheckout.Environment,
        timeoutMillis = CDGitCheckout.TimeoutMillis,
        timeoutMessage = "DEPLOY TIMEOUT: git checkout time limit exceeded, killing the process\n",
        appendExitCodeOnFailure = false
      )
      if (canceled.get()) throw new CDRunCanceledException
      if (result.timedOut) throw new IllegalStateException("Git checkout timed out.")
      if (result.exitCode != 0) throw new IllegalStateException(s"Git checkout failed (exit ${result.exitCode}).")
    }
  }

  private def prepareCommand(run: CDRun, runDir: File, workspace: File): String = {
    run.executorType match {
      case "script" =>
        val scriptFile = new File(runDir, "cd-run.sh")
        val content = "#!/bin/sh\n" + run.executorValue.replace("\r\n", "\n")
        FileUtils.writeStringToFile(scriptFile, content, StandardCharsets.UTF_8)
        scriptFile.setExecutable(true)
        scriptFile.getAbsolutePath
      case "file" =>
        val file = new File(workspace, run.executorValue)
        if (!file.isFile) {
          throw new IllegalArgumentException(s"Deployment script file '${run.executorValue}' was not found in the checkout.")
        }
        "./" + run.executorValue
      case other =>
        throw new IllegalArgumentException(s"Unsupported executor type '$other'.")
    }
  }

  private case class ProcessResult(exitCode: Int, timedOut: Boolean)

  private val ScriptTimeoutMillis = 60L * 60L * 1000L

  private def executeProcess(command: String, workspace: File, env: Map[String, String]): ProcessResult =
    executeCommand(
      command = Seq(command),
      directory = workspace,
      extraEnv = env,
      timeoutMillis = ScriptTimeoutMillis,
      timeoutMessage = "DEPLOY TIMEOUT: deployment time limit exceeded, killing the process\n",
      appendExitCodeOnFailure = true
    )

  private def executeCommand(
    command: Seq[String],
    directory: File,
    extraEnv: Map[String, String],
    timeoutMillis: Long,
    timeoutMessage: String,
    appendExitCodeOnFailure: Boolean
  ): ProcessResult = {
    val builder = new ProcessBuilder(command.asJava)
      .directory(directory)
      .redirectErrorStream(true)
    builder.environment().putAll(extraEnv.asJava)
    val process = builder.start()
    processRef.set(Some(process))
    try {
      val reader = new Thread(new Runnable {
        override def run(): Unit = {
          val input = new BufferedReader(new InputStreamReader(process.getInputStream))
          try {
            var line = input.readLine()
            while (line != null) {
              sb.append(line).append("\n")
              line = input.readLine()
            }
          } finally {
            input.close()
          }
        }
      }, "gitbucket-cd-run-output")
      reader.setDaemon(true)
      reader.start()

      val deadline = System.currentTimeMillis() + timeoutMillis
      var timedOut = false
      while (process.isAlive && !canceled.get() && !timedOut) {
        if (System.currentTimeMillis() >= deadline) {
          timedOut = true
          sb.append(timeoutMessage)
        }
        try {
          Thread.sleep(100)
        } catch {
          case _: InterruptedException =>
            Thread.currentThread().interrupt()
            canceled.set(true)
        }
        if (timedOut || canceled.get()) {
          process.destroyForcibly()
        }
      }
      val exitCode = if (process.isAlive) -1 else process.exitValue()
      try reader.join(2000) catch { case _: InterruptedException => () }
      if (canceled.get()) {
        sb.append("Deployment canceled.\n")
      } else if (exitCode != 0 && !timedOut && appendExitCodeOnFailure) {
        sb.append(s"EXIT CODE: $exitCode\n")
      }
      ProcessResult(exitCode, timedOut)
    } finally {
      processRef.set(None)
    }
  }
}
