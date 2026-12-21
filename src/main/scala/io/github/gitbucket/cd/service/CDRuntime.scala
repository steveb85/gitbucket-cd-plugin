package io.github.gitbucket.cd.service

import javax.servlet.ServletContext

object CDRuntime {
  @volatile var servletContext: ServletContext = _
}
