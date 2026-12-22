package io.github.gitbucket.cd

import java.sql.DriverManager

import com.dimafeng.testcontainers.{MySQLContainer, PostgreSQLContainer}
import io.github.gitbucket.solidbase.Solidbase
import io.github.gitbucket.solidbase.model.Module
import liquibase.database.core.{H2Database, MySQLDatabase, PostgresDatabase}
import org.junit.runner.Description
import org.scalatest.Tag
import org.scalatest.funsuite.AnyFunSuite
import org.testcontainers.utility.DockerImageName

import scala.jdk.CollectionConverters._
import scala.util.Using

object ExternalDBTest extends Tag("ExternalDBTest")

class MigrationSpec extends AnyFunSuite {

  val plugin = Class.forName("Plugin").getDeclaredConstructor().newInstance().asInstanceOf[gitbucket.core.plugin.Plugin]

  private val tables = Seq(
    "CD_TARGET",
    "CD_TARGET_ENVIRONMENT",
    "CD_CONFIG",
    "CD_RUN",
    "CD_RUN_DETAIL",
    "CD_ARTIFACT",
    "CD_VERIFICATION",
    "CD_ENVIRONMENT_STATE",
    "CD_OPERATION",
    "CD_SERVICE_TOKEN",
    "CD_ENVIRONMENT_LOCK"
  )

  test("Migration H2 creates the CD tables with empty defaults") {
    val conn = DriverManager.getConnection("jdbc:h2:mem:cd-migration", "sa", "sa")
    try {
      new Solidbase().migrate(
        conn,
        Thread.currentThread().getContextClassLoader(),
        new H2Database(),
        new Module(plugin.pluginId, plugin.versions.asJava)
      )
      tables.foreach { table =>
        Using.resource(conn.createStatement().executeQuery(s"SELECT * FROM $table")) { rs =>
          assert(!rs.next(), s"$table should start empty")
        }
      }
      Using.resource(conn.createStatement().executeQuery("SELECT RUN_NUMBER FROM CD_OPERATION")) { rs =>
        assert(!rs.next())
      }
      val targetColumns = Using.resource(conn.getMetaData.getColumns(null, null, "CD_TARGET", null)) { rs =>
        val names = scala.collection.mutable.Set.empty[String]
        while (rs.next()) names += rs.getString("COLUMN_NAME").toUpperCase
        names.toSet
      }
      assert(!targetColumns.contains("ADAPTER"))
      val runDetailColumns = Using.resource(conn.getMetaData.getColumns(null, null, "CD_RUN_DETAIL", null)) { rs =>
        val names = scala.collection.mutable.Set.empty[String]
        while (rs.next()) names += rs.getString("COLUMN_NAME").toUpperCase
        names.toSet
      }
      assert(runDetailColumns.contains("RETRY_OF_RUN_NUMBER"))
    } finally {
      conn.close()
    }
  }

  implicit private val suiteDescription: Description = Description.createSuiteDescription(getClass)

  Seq("8.0", "5.7").foreach { tag =>
    test(s"Migration MySQL $tag", ExternalDBTest) {
      val container = new MySQLContainer() {
        override val container = new org.testcontainers.containers.MySQLContainer(s"mysql:$tag") {
          override def getDriverClassName = "org.mariadb.jdbc.Driver"
        }
        container.withCommand("mysqld --default-authentication-plugin=mysql_native_password")
      }
      container.start()
      try {
        new Solidbase().migrate(
          DriverManager.getConnection(s"${container.jdbcUrl}?useSSL=false", container.username, container.password),
          Thread.currentThread().getContextClassLoader(),
          new MySQLDatabase(),
          new Module(plugin.pluginId, plugin.versions.asJava)
        )
      } finally {
        container.stop()
      }
    }
  }

  Seq("16", "11").foreach { tag =>
    test(s"Migration PostgreSQL $tag", ExternalDBTest) {
      val container = PostgreSQLContainer(DockerImageName.parse(s"postgres:$tag"))
      container.start()
      try {
        new Solidbase().migrate(
          DriverManager.getConnection(container.jdbcUrl, container.username, container.password),
          Thread.currentThread().getContextClassLoader(),
          new PostgresDatabase(),
          new Module(plugin.pluginId, plugin.versions.asJava)
        )
      } finally {
        container.stop()
      }
    }
  }
}
