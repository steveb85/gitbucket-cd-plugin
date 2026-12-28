name := "gitbucket-cd-plugin"
organization := "io.github.gitbucket"
version := "0.4.11"
scalaVersion := "2.13.18"
gitbucketVersion := "4.48.0"
scalacOptions ++= Seq("-deprecation", "-Xsource:3-cross", "-Wconf:msg=will always yield:e")
val testcontainersVersion = "1.21.4"

libraryDependencies ++= Seq(
  "org.scalatest"       %% "scalatest"            % "3.2.19" % "test",
  "com.dimafeng"        %% "testcontainers-scala" % "0.43.0" % "test",
  "org.testcontainers"   % "testcontainers"       % testcontainersVersion % "test",
  "org.testcontainers"   % "mysql"                % testcontainersVersion % "test",
  "org.testcontainers"   % "postgresql"           % testcontainersVersion % "test"
)

// Testcontainers 1.21.3 defaults to Docker API 1.32, which current Docker daemons reject
// (minimum API 1.40). 1.21.4 raises the default to 1.44; keep the 1.21.x line compatible
// with testcontainers-scala 0.43.0.
dependencyOverrides ++= Seq(
  "org.testcontainers" % "testcontainers" % testcontainersVersion,
  "org.testcontainers" % "jdbc"           % testcontainersVersion,
  "org.testcontainers" % "mysql"          % testcontainersVersion,
  "org.testcontainers" % "postgresql"     % testcontainersVersion
)
