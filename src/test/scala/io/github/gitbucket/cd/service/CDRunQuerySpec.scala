package io.github.gitbucket.cd.service

import gitbucket.core.model.Profile.profile.blockingApi._
import org.scalatest.funsuite.AnyFunSuite

class CDRunQuerySpec extends AnyFunSuite {

  test("deployment logs summary query omits the LOG_OUTPUT column") {
    val sql = CDService
      .runDetailSummariesQuery("root", "repo")
      .result
      .statements
      .mkString("\n")
      .toUpperCase(java.util.Locale.ROOT)
    assert(sql.contains("CD_RUN_DETAIL"))
    assert(sql.contains("PULL_REQUEST_TITLE"))
    assert(!sql.contains("LOG_OUTPUT"))
  }
}
