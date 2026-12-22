package io.github.gitbucket.cd.util

import java.io.File

import org.scalatest.funsuite.AnyFunSuite

class CDGitCheckoutSpec extends AnyFunSuite {

  test("cloneCommand uses shared alternates without hardlinks and absolute paths") {
    val source = new File("/git-data/repositories/root/smoke.git")
    val workspace = new File("/git-data/repositories/root/smoke/cd/runs/6/workspace")
    val command = CDGitCheckout.cloneCommand(source, workspace)
    assert(command == Seq(
      "git",
      "clone",
      "--shared",
      "--no-checkout",
      "--quiet",
      source.getAbsolutePath,
      workspace.getAbsolutePath
    ))
    assert(!command.contains("--local"))
  }

  test("checkoutCommand checks out the exact detached SHA quietly") {
    val workspace = new File("/git-data/repositories/root/smoke/cd/runs/6/workspace")
    assert(CDGitCheckout.checkoutCommand(workspace, "90cef9b1234567890") == Seq(
      "git",
      "-C",
      workspace.getAbsolutePath,
      "-c",
      "advice.detachedHead=false",
      "checkout",
      "--detach",
      "--quiet",
      "90cef9b1234567890"
    ))
  }

  test("checkout environment is non-interactive and deterministic") {
    assert(CDGitCheckout.Environment("GIT_TERMINAL_PROMPT") == "0")
    assert(CDGitCheckout.Environment("LC_ALL") == "C")
    assert(CDGitCheckout.TimeoutMillis > 0)
  }
}
