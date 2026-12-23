package io.github.gitbucket.cd

import org.scalatest.funsuite.AnyFunSuite

class PluginSpec extends AnyFunSuite {

  private val plugin = Class.forName("Plugin").getDeclaredConstructor().newInstance().asInstanceOf[gitbucket.core.plugin.Plugin]

  test("CD API is anonymous-accessible at the GitBucket filter so token auth reaches the controller") {
    assert(plugin.anonymousAccessiblePaths.contains("/api/cd/v1"))
  }

  test("plugin exposes Deployments and Deployment logs repository menus") {
    assert(plugin.repositoryMenus.size == 2)
  }
}
