package io.github.gitbucket.cd.model

import gitbucket.core.model._

object Profile extends CoreProfile
  with CDTargetComponent
  with CDArtifactComponent
  with CDVerificationComponent
  with CDEnvironmentStateComponent
  with CDConfigComponent
  with CDRunComponent
  with CDOperationComponent
  with CDServiceTokenComponent
  with CDEnvironmentLockComponent
