package io.github.gitbucket.cd.util

import java.io.File
import java.nio.file.Files

import org.eclipse.jgit.api.Git
import org.scalatest.funsuite.AnyFunSuite

import scala.util.Using

class CDCompareSpec extends AnyFunSuite {

  test("compare reports ahead/behind from the commit graph and Unknown when unresolved") {
    val dir = Files.createTempDirectory("cd-compare").toFile
    try {
      Using.resource(Git.init().setDirectory(dir).setInitialBranch("staging").call()) { git =>
        def commit(file: String, content: String, message: String): String = {
          val target = new File(dir, file)
          Files.write(target.toPath, content.getBytes("UTF-8"))
          git.add().addFilepattern(file).call()
          git.commit()
            .setMessage(message)
            .setAuthor("Test", "test@example.com")
            .setCommitter("Test", "test@example.com")
            .call()
            .getId
            .name
        }

        val first = commit("a.txt", "a", "A")
        val second = commit("b.txt", "b", "B")

        assert(CDCompare.compare(dir, second, "staging") == CDCompare.Counts(0, 0, "staging"))
        assert(CDCompare.Counts(0, 0, "staging").label == "Matches staging")
        assert(CDCompare.Counts(0, 2, "staging").label == "2 behind staging")
        assert(CDCompare.Counts(3, 0, "staging").label == "3 ahead of staging")
        assert(CDCompare.Counts(1, 2, "staging").label == "1 ahead, 2 behind staging")
        assert(CDCompare.compare(dir, first, "staging") == CDCompare.Counts(0, 1, "staging"))

        git.checkout().setCreateBranch(true).setName("deployed").call()
        val deployed = commit("c.txt", "c", "C")
        assert(CDCompare.compare(dir, deployed, "staging") == CDCompare.Counts(1, 0, "staging"))

        git.checkout().setName("staging").call()
        val integration = commit("d.txt", "d", "D")
        assert(CDCompare.compare(dir, deployed, "staging") == CDCompare.Counts(1, 1, "staging"))
        assert(CDCompare.compare(dir, integration, "staging") == CDCompare.Counts(0, 0, "staging"))

        assert(CDCompare.compare(dir, "0000000000000000000000000000000000000000", "staging") == CDCompare.Unknown)
        assert(CDCompare.compare(dir, deployed, "missing-ref") == CDCompare.Unknown)
        assert(CDCompare.compare(dir, "", "staging") == CDCompare.Unknown)
        assert(CDCompare.compare(new File(dir, "missing"), deployed, "staging") == CDCompare.Unknown)
      }
    } finally {
      deleteRecursively(dir)
    }
  }

  private def deleteRecursively(file: File): Unit = {
    if (file.isDirectory) {
      Option(file.listFiles()).foreach(_.foreach(deleteRecursively))
    }
    file.delete()
  }
}
