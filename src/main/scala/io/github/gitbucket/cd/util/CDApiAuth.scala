package io.github.gitbucket.cd.util

/**
 * Authentication decisions for the CD reporting API.
 *
 * `/api/cd/v1` is declared in `Plugin.anonymousAccessiblePaths` so service-token requests can
 * reach `CDApiController` when GitBucket's `allow_anonymous_access` setting is disabled. The
 * controller therefore enforces authentication itself.
 */
object CDApiAuth {
  def rejectsAnonymousRequest(
    hasServiceToken: Boolean,
    hasAccount: Boolean,
    allowAnonymousAccess: Boolean
  ): Boolean =
    !hasServiceToken && !hasAccount && !allowAnonymousAccess
}
