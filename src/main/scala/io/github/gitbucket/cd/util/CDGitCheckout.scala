package io.github.gitbucket.cd.util

import java.io.File

/**
 * Native git commands used to prepare a deployment workspace without parsing repository packs
 * inside the GitBucket JVM heap.
 */
object CDGitCheckout {

  val Executable = "git"
  val TimeoutMillis: Long = 5L * 60L * 1000L
  val Environment: Map[String, String] = Map(
    "GIT_TERMINAL_PROMPT" -> "0",
    "LC_ALL" -> "C"
  )

  def cloneCommand(sourceDir: File, workspace: File): Seq[String] = Seq(
    Executable,
    "clone",
    "--local",
    "--no-checkout",
    "--quiet",
    sourceDir.getAbsoluteFile.getPath,
    workspace.getAbsoluteFile.getPath
  )

  def checkoutCommand(workspace: File, sha: String): Seq[String] = Seq(
    Executable,
    "-C",
    workspace.getAbsoluteFile.getPath,
    "-c",
    "advice.detachedHead=false",
    "checkout",
    "--detach",
    "--quiet",
    sha
  )
}
