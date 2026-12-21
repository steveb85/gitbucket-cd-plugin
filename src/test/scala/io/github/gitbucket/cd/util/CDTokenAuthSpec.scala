package io.github.gitbucket.cd.util

import org.scalatest.funsuite.AnyFunSuite

class CDTokenAuthSpec extends AnyFunSuite {

  test("generateRawToken produces unique prefixed high-entropy tokens") {
    val a = CDTokenAuth.generateRawToken()
    val b = CDTokenAuth.generateRawToken()
    assert(a.startsWith("cdp_"))
    assert(b.startsWith("cdp_"))
    assert(a.length >= 40)
    assert(a != b)
  }

  test("hashToken is deterministic lowercase SHA-256 hex and does not contain the raw token") {
    val raw = "cdp_example-token"
    val hash = CDTokenAuth.hashToken(raw)
    assert(hash == CDTokenAuth.hashToken(raw))
    assert(hash.matches("^[0-9a-f]{64}$"))
    assert(!hash.contains(raw))
    assert(hash != CDTokenAuth.hashToken(raw + "x"))
  }

  test("normalizeScopes accepts known scopes and deduplicates them") {
    assert(CDTokenAuth.normalizeScopes(Seq("REPORT", "dispatch", "report", " ")) == Right(Seq("report", "dispatch")))
    assert(CDTokenAuth.normalizeScopes(Seq("dispatch")) == Right(Seq("dispatch")))
  }

  test("normalizeScopes rejects empty and unknown scopes") {
    assert(CDTokenAuth.normalizeScopes(Seq.empty).isLeft)
    assert(CDTokenAuth.normalizeScopes(Seq("admin")).left.exists(_.contains("Unknown scope")))
    assert(CDTokenAuth.normalizeScopes(Seq("report", "deploy")).isLeft)
  }

  test("scopeString joins normalized scopes with commas") {
    assert(CDTokenAuth.scopeString(Seq("report", "dispatch")) == "report,dispatch")
  }
}
