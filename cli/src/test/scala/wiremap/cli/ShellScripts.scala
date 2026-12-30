package wiremap.cli

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

import scala.jdk.CollectionConverters.*

/**
  * A suite that runs the repository's shell scripts, each with only the environment variables the test gives it.
  */
trait ShellScripts extends TemporaryFiles {

  /**
    * What a command printed and returned.
    */
  final case class Result(code: Int, out: String, err: String)

  private val windows = System.getProperty("os.name", "").toLowerCase.contains("windows")

  protected val checkout: Path = {
    def find(dir: Path): Option[Path] =
      Option(dir).flatMap(d => Some(d).filter(d => Files.isRegularFile(d.resolve("bin/wiremap"))).orElse(find(d.getParent)))
    find(Paths.get("").toAbsolutePath).getOrElse(Paths.get("").toAbsolutePath)
  }

  // The system's directories without any wiremap in them, for the tools the scripts use.
  protected val systemPath: List[String] =
    sys.env.getOrElse("PATH", "").split(':').toList.filter(dir => dir.nonEmpty && !Files.exists(Paths.get(dir).resolve("wiremap")))

  protected def write(file: Path, content: String, executable: Boolean = false): Path = {
    Files.createDirectories(file.getParent): Unit
    Files.write(file, content.getBytes(UTF_8)): Unit
    if (executable) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x")): Unit
    file
  }

  protected def command(cwd: Path, args: String*): Result = runIn(cwd, Map("PATH" -> systemPath.mkString(":")), args*)

  protected def runIn(cwd: Path, env: Map[String, String], args: String*): Result = {
    val output  = temporaryDirectory()
    val out     = output.resolve("out")
    val err     = output.resolve("err")
    val builder = new ProcessBuilder(args*).directory(cwd.toFile).redirectOutput(out.toFile).redirectError(err.toFile)
    builder.environment().clear()
    builder.environment().putAll(env.asJava)
    val process = builder.start()
    if (!process.waitFor(20, TimeUnit.SECONDS)) {
      process.destroyForcibly(): Unit
      fail(s"${args.mkString(" ")} did not finish")
    }
    Result(process.exitValue(), Files.readString(out), Files.readString(err))
  }

  override def beforeEach(context: BeforeEach): Unit = assume(!windows, "the scripts are POSIX shell scripts")
}
