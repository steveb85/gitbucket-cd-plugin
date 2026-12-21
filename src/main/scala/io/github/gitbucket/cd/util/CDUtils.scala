package io.github.gitbucket.cd.util

import java.io.File

import gitbucket.core.util.Directory

object CDUtils {

  val ContextName: String = CDStatus.StatusContext
  val OutputFileName: String = "output"

  def getRunDir(userName: String, repositoryName: String, runNumber: Int): File = {
    val dir = Directory.getRepositoryFilesDir(userName, repositoryName)
    new File(dir, s"cd/runs/$runNumber")
  }

  def logFrom(log: StringBuffer, from: Int): (Int, String) = log.synchronized {
    val start = if (from >= 0 && from <= log.length) from else 0
    (start, log.substring(start))
  }
}
