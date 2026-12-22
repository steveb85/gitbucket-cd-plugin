package io.github.gitbucket.cd.util

import org.scalatest.funsuite.AnyFunSuite

class CDApiAuthSpec extends AnyFunSuite {

  test("rejectsAnonymousRequest blocks unauthenticated callers when anonymous access is disabled") {
    assert(CDApiAuth.rejectsAnonymousRequest(hasServiceToken = false, hasAccount = false, allowAnonymousAccess = false))
  }

  test("rejectsAnonymousRequest allows service tokens, accounts and anonymous-access mode") {
    assert(!CDApiAuth.rejectsAnonymousRequest(hasServiceToken = true, hasAccount = false, allowAnonymousAccess = false))
    assert(!CDApiAuth.rejectsAnonymousRequest(hasServiceToken = false, hasAccount = true, allowAnonymousAccess = false))
    assert(!CDApiAuth.rejectsAnonymousRequest(hasServiceToken = false, hasAccount = false, allowAnonymousAccess = true))
    assert(!CDApiAuth.rejectsAnonymousRequest(hasServiceToken = true, hasAccount = true, allowAnonymousAccess = false))
  }
}
