package wiremap.cli

import java.io.PrintStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path, Paths}

import scala.util.Try

import mainargs.{main, Flag, ParserForClass}

import wiremap.cli.viewer.Viewer
import wiremap.model.*

/**
  * The options of `wiremap check` and `wiremap fmt`.
  */
@main
final case class RootOptions(root: String = ".")

/**
  * The options of `wiremap report`.
  */
@main
final case class ReportOptions(base: String, link: Flag, root: String = ".")

/**
  * The options of `wiremap view`.
  */
@main
final case class ViewOptions(base: Option[String] = None, out: Option[String] = None, noOpen: Flag, link: Flag, root: String = ".")

object Main {

  private val helpText: String =
    """Usage: wiremap <command> [options]
      |
      |Commands:
      |  check                check the model against the repository
      |  fmt                  rewrite the model and evidence files in canonical form
      |  report --base <base> print the change from the model at <base> to this one, in Markdown
      |  view                 write the viewer page and open it in the browser
      |
      |Options:
      |  --root <dir>         the repository root, the current directory by default
      |  --base <base>        the repository root of the model before the change, or a branch, tag or commit;
      |                       view: also show the change from that model
      |  --link               report: end with a link that opens the change in the hosted viewer;
      |                       view: print that link instead of writing a page
      |  --out <file>         view: the page to write, wiremap.html in the current directory by default
      |  --no-open            view: don't open the page, as when CI is set
      |  -v, --version        print version and exit
      |  -h, --help           print this help
      |
      |Exit status: 0 on success, 1 on model problems or I/O errors, 2 on a wrong command line.""".stripMargin

  val version: String =
    Option(getClass.getResourceAsStream("/wiremap-version.txt"))
      .map(is => scala.util.Using.resource(is)(s => new String(s.readAllBytes()).trim))
      .getOrElse("dev")

  val versionText: String = s"wiremap $version"

  private val valued: Set[String] = Set("--root", "--base", "--out")

  def main(args: Array[String]): Unit = {
    val out  = new PrintStream(System.out, true, UTF_8)
    val err  = new PrintStream(System.err, true, UTF_8)
    val code = run(args.toList, out, err, sys.env, Paths.get("").toAbsolutePath, Browser.open)
    out.flush()
    err.flush()
    sys.exit(code)
  }

  // Runs the command line `args` from the directory `cwd` and returns its exit status. `open` shows a page in the browser.
  def run(args: List[String], out: PrintStream, err: PrintStream, env: Map[String, String], cwd: Path, open: Path => Unit): Int = {
    def usage(message: String): Int                                  = {
      err.print(s"wiremap: $message\nRun `wiremap --help` for usage.\n")
      2
    }
    def parsed[A](result: Either[String, A])(command: A => Int): Int = result.fold(message => usage(message.trim), command)

    // The tokens that aren't an option's value, so that `--out -v` names a file rather than asking for the version.
    val flags = (None :: args.map(Some(_))).zip(args).collect { case (before, arg) if !before.exists(valued) => arg }
    if (flags.contains("-v") || flags.contains("--version")) {
      out.print(s"$versionText\n")
      0
    } else if (flags.contains("-h") || flags.contains("--help") || args.isEmpty) {
      out.print(s"$helpText\n")
      0
    } else {
      val commands = new Commands(out, err, env, cwd, open)
      args match {
        case "check" :: rest  => parsed(ParserForClass[RootOptions].constructEither(rest, printHelpOnExit = false))(commands.check)
        case "fmt" :: rest    => parsed(ParserForClass[RootOptions].constructEither(rest, printHelpOnExit = false))(commands.fmt)
        case "report" :: rest => parsed(ParserForClass[ReportOptions].constructEither(rest, printHelpOnExit = false))(commands.report)
        case "view" :: rest   => parsed(ParserForClass[ViewOptions].constructEither(rest, printHelpOnExit = false))(commands.view)
        case command :: _     => usage(s"unknown command `$command`")
        case Nil              => usage("no command")
      }
    }
  }
}

/**
  * The four commands, which write to `out` and `err` and return their exit status.
  */
final private class Commands(out: PrintStream, err: PrintStream, env: Map[String, String], cwd: Path, open: Path => Unit) {

  private def line(stream: PrintStream, text: String): Unit = stream.print(s"$text\n")

  // A problem's location is relative to the repository at `dir`, so it is prefixed with `dir` unless that is the current directory.
  private def located(dir: String, text: String): String = if (dir == "." || dir.isEmpty) text else s"${dir.stripSuffix("/")}/$text"

  private def counted(dir: String, problems: List[Problem]): Int = {
    problems.foreach(p => line(out, located(dir, p.render)))
    line(out, if (problems.sizeIs == 1) "1 problem" else s"${problems.size} problems")
    1
  }

  // The repository at `dir`, or the exit status once `err` says it isn't a directory. The path isn't normalized, since `link/..` is the
  // parent of where the link points.
  private def directory(dir: String): Either[Int, Path] = {
    val path = cwd.resolve(dir)
    if (Files.isDirectory(path)) Right(path)
    else {
      line(err, s"wiremap: `$dir` is not a directory")
      Left(1)
    }
  }

  def check(options: RootOptions): Int =
    directory(options.root).fold(
      identity,
      Wiremap.validate(_) match {
        case Nil      => 0
        case problems => counted(options.root, problems)
      }
    )

  def fmt(options: RootOptions): Int =
    directory(options.root).fold(
      identity,
      root =>
        Wiremap.load(root) match {
          case Left(problems)           => counted(options.root, problems)
          case Right((model, evidence)) =>
            val files = List(Wiremap.ModelFile -> Wiremap.formatModel(model), Wiremap.EvidenceFile -> Wiremap.formatEvidence(evidence))
            files.foldLeft(0) { case (status, (file, text)) =>
              val path  = root.resolve(file)
              val bytes = text.getBytes(UTF_8)
              Try {
                val same = java.util.Arrays.equals(Files.readAllBytes(path), bytes)
                if (!same) Files.write(path, bytes): Unit
                same
              }.toEither.fold(
                e => { line(err, s"wiremap: ${located(options.root, file)}: can't be written: ${e.getMessage}"); 1 },
                same => { if (!same) line(out, located(options.root, file)); status }
              )
            }
        }
    )

  // Where `--link` points: the viewer the docs site hosts, or WIREMAP_VIEWER_URL, such as the docs' dev server, for testing.
  private def viewer: String = env.get("WIREMAP_VIEWER_URL").filter(_.nonEmpty).getOrElse("https://ghostdogpr.github.io/wiremap/view/")

  def report(options: ReportOptions): Int = {
    val result = for {
      (head, evidence)     <- load(options.root)
      (base, baseEvidence) <- loadBase(options.base, options.root)
    } yield {
      out.print(Wiremap.report(base, baseEvidence, head, evidence))
      if (options.link.value)
        out.print(s"\n[Open in the viewer](${Viewer.link(viewer, Main.version, head, evidence, Some(base), folder(options.root))})\n")
      // A PrintStream keeps its write errors, such as a full disk, to itself until asked.
      if (out.checkError()) {
        line(err, "wiremap: the report can't be written")
        1
      } else 0
    }
    result.merge
  }

  def view(options: ViewOptions): Int =
    if (options.link.value && options.out.isDefined) {
      line(err, "wiremap: --link prints a link and writes no page, so it doesn't take --out")
      2
    } else {
      val result = for {
        (head, evidence) <- load(options.root)
        base             <- options.base.fold(Right(None))(loadBase(_, options.root).map(b => Some(b._1)))
      } yield
        if (options.link.value) {
          line(out, Viewer.link(viewer, Main.version, head, evidence, base, folder(options.root)))
          0
        } else page(options, head, evidence, base)
      result.merge
    }

  private def page(options: ViewOptions, head: Model, evidence: Evidence, base: Option[Model]): Int = {
    val page = cwd.resolve(options.out.getOrElse("wiremap.html"))
    Try(Files.write(page, Viewer.page(head, evidence, base, folder(options.root)).getBytes(UTF_8))).toEither.fold(
      e => {
        line(err, s"wiremap: $page can't be written: ${e.getMessage}")
        1
      },
      _ => {
        line(out, page.toString)
        if (!options.noOpen.value && !env.contains("CI")) open(page)
        0
      }
    )
  }

  // The name of the directory that the repository at `dir` is, with links followed, or none for a file system's root.
  private def folder(dir: String): Option[String] = Try(cwd.resolve(dir).toRealPath()).toOption.flatMap(p => Option(p.getFileName)).map(_.toString)

  // The model and evidence of the repository at `dir`, or the exit status once their problems are on `err`.
  private def load(dir: String): Either[Int, (Model, Evidence)] = directory(dir).flatMap(path => parsed(located(dir, _), Wiremap.load(path)))

  private val empty: (Model, Evidence) = (Model(Nil, Nil, Nil, Nil), Evidence(Nil, Nil, Nil))

  // The model and evidence of the repository at `base`, or those that the repository at `root` had at the commit `base`. A base without
  // `wiremap/` is an empty model, so that the change that adopts Wiremap adds everything. An entry that can't be looked up isn't taken for
  // a missing one.
  private def loadBase(base: String, root: String): Either[Int, (Model, Evidence)] =
    Try(cwd.resolve(base)).toOption.filter(Files.isDirectory(_)) match {
      case None                                                                              => loadCommit(base, root)
      case Some(path) if Files.notExists(path.resolve("wiremap"), LinkOption.NOFOLLOW_LINKS) => Right(empty)
      case Some(path)                                                                        => parsed(located(base, _), Wiremap.load(path))
    }

  private def loadCommit(revision: String, root: String): Either[Int, (Model, Evidence)] = {
    val git = new Git(cwd.resolve(root))
    git.contains(revision, "wiremap") match {
      case Left(reason) =>
        line(err, s"wiremap: `$revision` is not a directory and can't be read as a commit: $reason")
        Left(1)
      case Right(false) => Right(empty)
      case Right(true)  => parsed(p => s"$revision:${located(root, p)}", Wiremap.load(git.file(revision, _)))
    }
  }

  private def parsed(located: String => String, loaded: Either[List[Problem], (Model, Evidence)]): Either[Int, (Model, Evidence)] =
    loaded.left.map { problems =>
      problems.foreach(p => line(err, located(p.render)))
      1
    }
}

/**
  * Opens a file in the default browser through the system's opener, never through java.awt.
  */
object Browser {

  // The system is read when the page is opened, since the native image initializes objects at build time. A failed open is ignored: the
  // path is already printed.
  def open(file: Path): Unit = {
    val os      = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT)
    val command =
      if (os.startsWith("windows")) List("cmd", "/c", "start", "", file.toString)
      else if (os.startsWith("mac")) List("open", file.toString)
      else List("xdg-open", file.toString)
    Try(new ProcessBuilder(command*).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()): Unit
  }
}
