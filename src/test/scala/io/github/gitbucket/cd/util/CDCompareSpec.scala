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
        assert(CDCompare.Counts(0, 0, "staging").label == "Matches branch staging")
        assert(CDCompare.Counts(0, 2, "staging").label == "2 commits behind branch staging")
        assert(CDCompare.Counts(3, 0, "staging").label == "3 commits ahead of branch staging")
        assert(CDCompare.Counts(1, 2, "staging").label == "1 commit ahead, 2 commits behind branch staging")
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

  test("shared comparison cache reuses fixed commits and refreshes when the branch moves") {
    val dir = Files.createTempDirectory("cd-compare-cache").toFile
    try {
      CDCompare.clearSharedCacheForTests()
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
        assert(CDCompare.compare(dir, first, "staging") == CDCompare.Counts(0, 1, "staging"))
        assert(CDCompare.graphComputationsForTests == 1)

        // A fresh session still reuses the shared commit-graph cache.
        assert(CDCompare.compare(dir, first, "staging") == CDCompare.Counts(0, 1, "staging"))
        assert(CDCompare.graphComputationsForTests == 1)

        // Moving the branch resolves to a new OID, so the comparison is recomputed.
        commit("c.txt", "c", "C")
        assert(CDCompare.compare(dir, first, "staging") == CDCompare.Counts(0, 2, "staging"))
        assert(CDCompare.graphComputationsForTests == 2)

        Using.resource(CDCompare.session(dir)) { session =>
          assert(session(second, second) == CDCompare.Counts(0, 0, second))
          assert(CDCompare.graphComputationsForTests == 2)
        }
      }
    } finally {
      CDCompare.clearSharedCacheForTests()
      deleteRecursively(dir)
    }
  }

  test("Counts and Diverged labels describe branch drift explicitly") {
    assert(CDCompare.Counts(0, 0, "staging").label == "Matches branch staging")
    assert(CDCompare.Counts(1, 0, "staging").label == "1 commit ahead of branch staging")
    assert(CDCompare.Counts(0, 1, "staging").label == "1 commit behind branch staging")
    assert(CDCompare.Counts(2, 3, "staging").label == "2 commits ahead, 3 commits behind branch staging")
    assert(CDCompare.Diverged("staging").label == "Diverged from branch staging")
  }

  test("memoized compare caches identical trimmed SHA pairs once per page") {
    val calls = scala.collection.mutable.HashMap.empty[(String, String), Int]
    val memoized = CDCompare.memoized { (sha, ref) =>
      val key = (sha, ref)
      calls.update(key, calls.getOrElse(key, 0) + 1)
      CDCompare.Counts(0, 1, ref)
    }
    val first = memoized(" abc ", " staging ")
    assert(first == CDCompare.Counts(0, 1, "staging"))
    assert(memoized("abc", "staging") == first)
    assert(memoized("abc", "other") == CDCompare.Counts(0, 1, "other"))
    assert(calls.toMap == Map(("abc", "staging") -> 1, ("abc", "other") -> 1))
  }

  private def deleteRecursively(file: File): Unit = {
    if (file.isDirectory) {
      Option(file.listFiles()).foreach(_.foreach(deleteRecursively))
    }
    file.delete()
  }
}
