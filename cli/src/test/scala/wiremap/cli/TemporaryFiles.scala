package wiremap.cli

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, FileVisitResult, Path, SimpleFileVisitor}
import java.nio.file.attribute.BasicFileAttributes

import scala.collection.mutable.ListBuffer

/**
  * A suite whose tests make temporary directories, deleted with everything in them after each test, whether it passes or fails.
  */
trait TemporaryFiles extends munit.FunSuite {

  private val created = ListBuffer.empty[Path]

  // A new directory under the system's temporary directory, named after the suite.
  def temporaryDirectory(): Path = {
    val directory = Files.createTempDirectory(s"wiremap-${getClass.getSimpleName}-")
    created.synchronized(created += directory): Unit
    directory
  }

  protected def git(directory: Path, args: String*): String = {
    val settings = List("user.name=test", "user.email=test@example.com", "commit.gpgsign=false", "tag.gpgsign=false", "core.hooksPath=/dev/null")
    val process  =
      new ProcessBuilder(("git" :: settings.flatMap(List("-c", _)) ++ args)*).directory(directory.toFile).redirectErrorStream(true).start()
    val output   = new String(process.getInputStream.readAllBytes(), UTF_8)
    assertEquals(process.waitFor(), 0, output)
    output.trim
  }

  protected def commit(repository: Path): Unit = {
    git(repository, "add", "-A"): Unit
    git(repository, "commit", "-q", "-m", "change"): Unit
  }

  override def afterEach(context: AfterEach): Unit =
    try super.afterEach(context)
    finally {
      val directories = created.synchronized {
        val all = created.toList
        created.clear()
        all
      }
      directories.foreach(delete)
    }

  // Deletes this directory and what it holds, without following symbolic links: a link goes, never what it points to.
  private def delete(directory: Path): Unit =
    Files.walkFileTree(
      directory,
      new SimpleFileVisitor[Path] {
        override def visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult = {
          Files.delete(file)
          FileVisitResult.CONTINUE
        }

        override def postVisitDirectory(dir: Path, error: IOException): FileVisitResult = {
          if (error != null) throw error
          Files.delete(dir)
          FileVisitResult.CONTINUE
        }
      }
    ): Unit
}
