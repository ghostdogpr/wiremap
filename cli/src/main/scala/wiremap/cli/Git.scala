package wiremap.cli

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

import scala.util.Try

/**
  * The git repository that holds a directory, read through the `git` command, with paths relative to the directory.
  */
final private[cli] class Git(directory: Path) {

  def contains(revision: String, path: String): Either[String, Boolean] =
    run("ls-tree", "--end-of-options", s"$revision^{commit}", path).map(_.nonEmpty)

  def file(revision: String, path: String): Either[String, Array[Byte]] = run("cat-file", "blob", s"$revision^{commit}:./$path")

  // The real path has the case git knows the directory by, whatever case it was typed in. A git hook runs with GIT_DIR set, which would
  // stop git from looking for the repository above the directory.
  private def run(args: String*): Either[String, Array[Byte]] =
    Try {
      val builder = new ProcessBuilder(("git" :: args.toList)*).directory(directory.toRealPath().toFile)
      List("GIT_DIR", "GIT_WORK_TREE").foreach(builder.environment().remove(_): Unit)
      val process = builder.start()
      // Read at the same time as stdout: git would wait forever on a full pipe that nothing reads.
      val err     = CompletableFuture.supplyAsync(() => new String(process.getErrorStream.readAllBytes(), UTF_8))
      val out     = process.getInputStream.readAllBytes()
      val code    = process.waitFor()
      Either.cond(code == 0, out, err.join().linesIterator.nextOption().fold(s"git exited with $code")(_.stripPrefix("fatal: ")))
    }.toEither.left.map(_.getMessage).flatten
}
