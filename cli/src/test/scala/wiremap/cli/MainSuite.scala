package wiremap.cli

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.nio.file.attribute.{PosixFileAttributeView, PosixFilePermissions}

import scala.collection.mutable.ListBuffer

class MainSuite extends munit.FunSuite with TemporaryFiles {

  /**
    * What a command line printed and returned, and the pages it asked the browser to open.
    */
  final case class Result(code: Int, out: String, err: String, opened: List[Path])

  // Tests never open a browser: `CI` is set unless a test says otherwise, and `open` only records the page.
  private def run(cwd: Path, args: String*): Result = runWith(Map("CI" -> "true"), cwd, args*)

  private def runWith(env: Map[String, String], cwd: Path, args: String*): Result = {
    val out    = new ByteArrayOutputStream
    val err    = new ByteArrayOutputStream
    val opened = ListBuffer.empty[Path]
    val code   = Main.run(args.toList, new PrintStream(out, true, UTF_8), new PrintStream(err, true, UTF_8), env, cwd, opened += _)
    Result(code, out.toString(UTF_8), err.toString(UTF_8), opened.toList)
  }

  private def write(root: Path, path: String, content: String): Unit = {
    val file = root.resolve(path)
    Files.createDirectories(file.getParent): Unit
    Files.write(file, content.getBytes(UTF_8)): Unit
  }

  private def read(root: Path, path: String): String = new String(Files.readAllBytes(root.resolve(path)), UTF_8)

  private val model =
    """service checkout on go {
      |  write orders-db
      |}
      |store orders-db on postgres
      |
      |rule no write to orders-db except from checkout
      |""".stripMargin

  private val evidence =
    """service checkout {
      |  at deploy.yaml | checkout:
      |  on go at go.mod | go 1.22
      |  write orders-db at main.go | db.Open()
      |}
      |store orders-db {
      |  at deploy.yaml | orders-db:
      |  on postgres at deploy.yaml | image: postgres:16
      |}
      |""".stripMargin

  private def repository(model: String = model, evidence: String = evidence, files: Map[String, String] = Map.empty): Path = {
    val root  = temporaryDirectory()
    val known = Map("deploy.yaml" -> "checkout:\norders-db:\n  image: postgres:16\n", "go.mod" -> "go 1.22\n", "main.go" -> "db.Open()\n")
    (known ++ files ++ Map("wiremap/model.txt" -> model, "wiremap/evidence.txt" -> evidence)).foreach((path, content) => write(root, path, content))
    root
  }

  test("the version text reads the version written by the build") {
    assert(Main.versionText.startsWith("wiremap "), Main.versionText)
    assertNotEquals(Main.versionText, "wiremap dev")
  }

  test("no arguments or --help print the usage and exit 0, --version prints the version") {
    val cwd = temporaryDirectory()
    List(Nil, List("--help"), List("view", "-h")).foreach { args =>
      val result = run(cwd, args*)
      assertEquals(result.code, 0)
      assert(result.out.startsWith("Usage: wiremap <command> [options]\n"), result.out)
      assert(List("check", "fmt", "report --base <base>", "view", "--no-open").forall(result.out.contains), result.out)
    }
    assertEquals(run(cwd, "--version"), Result(0, s"${Main.versionText}\n", "", Nil))
  }

  test("-v and -h are an option's value after --root, --base or --out") {
    val cwd = temporaryDirectory()
    assertEquals(run(cwd, "view", "--root", repository().toString, "--out", "-v"), Result(0, s"${cwd.resolve("-v")}\n", "", Nil))
    assertEquals(run(committed(repository()), "report", "--base", "-h"), noCommit("-h"))
  }

  test("a wrong command line exits 2 with the reason on stderr") {
    val root = repository()
    List(
      List("nope")                                -> "unknown command `nope`",
      List("check", "--nope", "x")                -> "Unknown argument",
      List("report", "--root", root.toString)     -> "Missing argument: --base",
      List("check", "--root", root.toString, "x") -> "Unknown argument"
    ).foreach { (args, reason) =>
      val result = run(root, args*)
      assertEquals(result.code, 2, args)
      assertEquals(result.out, "")
      assert(result.err.startsWith("wiremap: ") && result.err.contains(reason), result.err)
    }
  }

  test("check prints nothing and exits 0 on a sound model, from the current directory by default") {
    val root = repository()
    assertEquals(run(root, "check"), Result(0, "", "", Nil))
    assertEquals(run(temporaryDirectory(), "check", "--root", root.toString), Result(0, "", "", Nil))
  }

  test("check prints each problem with its location, rule violations and stale anchors followed by their evidence, then a count") {
    val root = repository(model = model.replace(" except from checkout", ""), files = Map("main.go" -> "db.Dial()\n"))
    assertEquals(
      run(root, "check"),
      Result(
        1,
        """wiremap/model.txt:2: checkout write orders-db breaks `rule no write to orders-db` (line 6)
          |  at main.go | db.Open() (wiremap/evidence.txt:4)
          |wiremap/evidence.txt:4: the snippet does not appear in `main.go`
          |  at main.go | db.Open()
          |2 problems
          |""".stripMargin,
        "",
        Nil
      )
    )
  }

  test("check under --root prefixes each problem with the root as given, and exits 1 when the root isn't a directory") {
    val root    = repository(model = model.replace(" except from checkout", ""), files = Map("main.go" -> "db.Dial()\n"))
    val cwd     = temporaryDirectory()
    val problem = s"$root/wiremap/evidence.txt:4: the snippet does not appear in `main.go`\n  at main.go | db.Open()\n"
    val result  = run(cwd, "check", "--root", s"$root/")
    assertEquals(result.code, 1)
    assert(result.out.contains(problem) && result.out.startsWith(s"$root/wiremap/model.txt:2: "), result.out)
    assertEquals(run(cwd, "check", "--root", "nope"), Result(1, "", "wiremap: `nope` is not a directory\n", Nil))
    assertEquals(run(cwd, "fmt", "--root", "nope"), Result(1, "", "wiremap: `nope` is not a directory\n", Nil))
  }

  test("check fails on a file that isn't canonical and on a root with no model") {
    val root  = repository(model = model.replace("store orders-db on postgres\n", "store orders-db   on postgres\n"))
    assertEquals(
      run(root, "check"),
      Result(1, "wiremap/model.txt:4: not in canonical form (wiremap fmt fixes it): expected `store orders-db on postgres`\n1 problem\n", "", Nil)
    )
    val empty = temporaryDirectory()
    assertEquals(
      run(empty, "check").out,
      "wiremap/model.txt: the file does not exist\nwiremap/evidence.txt: the file does not exist\n2 problems\n"
    )
  }

  test("fmt rewrites the files that aren't canonical, prints them, and changes nothing the second time") {
    val messy =
      "store orders-db   on postgres\r\n# the service\nservice checkout on go {\n    write orders-db\n}\n\n\nrule no write to orders-db except from checkout"
    val root  = repository(model = messy)
    assertEquals(run(root, "fmt"), Result(0, "wiremap/model.txt\n", "", Nil))
    assertEquals(read(root, "wiremap/model.txt"), s"# the service\n$model")
    assertEquals(read(root, "wiremap/evidence.txt"), evidence)
    assertEquals(run(root, "fmt"), Result(0, "", "", Nil))
    assertEquals(read(root, "wiremap/model.txt"), s"# the service\n$model")
    assertEquals(run(root, "check").code, 0)
  }

  test("fmt refuses files that don't parse: it prints their syntax problems and changes nothing") {
    val broken = "service checkout {\n  write orders-db\n"
    val messy  = evidence.replace("  at deploy.yaml | checkout:", "    at deploy.yaml | checkout:")
    val root   = repository(model = broken, evidence = messy)
    val result = run(root, "fmt", "--root", root.toString)
    assertEquals(result.code, 1)
    assert(result.out.startsWith(s"$root/wiremap/model.txt:"), result.out)
    assert(result.out.endsWith("1 problem\n"), result.out)
    assertEquals(read(root, "wiremap/model.txt"), broken)
    assertEquals(read(root, "wiremap/evidence.txt"), messy)
  }

  test("fmt --root link/.. rewrites the parent of the link's target, not the current directory") {
    val messy  = model.replace("store orders-db on postgres\n", "store orders-db   on postgres\n")
    val target = repository(model = messy)
    val cwd    = repository(model = messy)
    Files.createDirectories(target.resolve("sub")): Unit
    Files.createSymbolicLink(cwd.resolve("link"), target.resolve("sub")): Unit
    assertEquals(run(cwd, "fmt", "--root", "link/.."), Result(0, "link/../wiremap/model.txt\n", "", Nil))
    assertEquals(read(target, "wiremap/model.txt"), model)
    assertEquals(read(cwd, "wiremap/model.txt"), messy)
  }

  private val headModel = model.replace("  write orders-db\n", "  write orders-db via pgbouncer\n")

  private val headReport =
    """### Architecture change
      |
      |```diff
      |- checkout write orders-db
      |+ checkout write orders-db via pgbouncer
      |```
      |""".stripMargin

  test("report prints the change from the base to the head in Markdown, the same bytes every time") {
    val base = repository()
    val head = repository(model = headModel)
    assertEquals(run(head, "report", "--base", base.toString), Result(0, headReport, "", Nil))
    assertEquals(run(base, "report", "--base", base.toString, "--root", head.toString), Result(0, headReport, "", Nil))
  }

  // The report of everything in `model` as added.
  private val adoption =
    """### Architecture change
      |
      |```diff
      |+ service checkout on go
      |+ checkout write orders-db
      |+ store orders-db on postgres
      |+ rule no write to orders-db except from checkout
      |```
      |""".stripMargin

  test("report from a base without wiremap/ reports everything as added") {
    assertEquals(run(repository(), "report", "--base", temporaryDirectory().toString), Result(0, adoption, "", Nil))
  }

  test("report exits 1 with the problems on stderr when a model doesn't parse, or the base is neither a directory nor a commit") {
    val base    = repository(model = "service checkout {\n")
    val result  = run(repository(), "report", "--base", base.toString)
    assertEquals(result.code, 1)
    assertEquals(result.out, "")
    assert(result.err.startsWith(s"$base/wiremap/model.txt:"), result.err)
    val missing = base.resolve("missing").toString
    assertEquals(run(committed(repository()), "report", "--base", missing), noCommit(missing))
    val outside = run(repository(), "report", "--base", "main")
    assertEquals((outside.code, outside.out), (1, ""))
    assert(outside.err.startsWith("wiremap: `main` is not a directory and can't be read as a commit: not a git repository"), outside.err)
  }

  private def noCommit(base: String): Result =
    Result(1, "", s"wiremap: `$base` is not a directory and can't be read as a commit: Not a valid object name $base^{commit}\n", Nil)

  // Makes `root` a git repository with everything in it committed on the branch `main`, and returns it.
  private def committed(root: Path): Path = {
    git(root, "init", "-q", "-b", "main"): Unit
    commit(root)
    root
  }

  test("report and view take a branch, a tag or a commit as the base, and the files as they are as the head") {
    val root = committed(repository())
    val base = repository()
    git(root, "tag", "v1"): Unit
    git(root, "switch", "-q", "-c", "feature"): Unit
    write(root, "wiremap/model.txt", headModel)
    List("main", "v1", "HEAD", git(root, "rev-parse", "HEAD"), git(root, "rev-parse", "--short", "HEAD")).foreach { revision =>
      assertEquals(run(root, "report", "--base", revision), Result(0, headReport, "", Nil), revision)
    }
    commit(root)
    assertEquals(run(root, "report", "--base", "HEAD~1"), Result(0, headReport, "", Nil))
    assertEquals(run(temporaryDirectory(), "report", "--base", "main", "--root", root.toString), Result(0, headReport, "", Nil))
    assertEquals(run(root, "view", "--link", "--base", "main"), run(root, "view", "--link", "--base", base.toString))
  }

  test("a base commit is read at the root's path in the git repository, and is an empty model when it has no wiremap/ there") {
    val parent  = committed(repository(model = "service other\n", evidence = ""))
    val root    = parent.resolve("services/checkout")
    write(root, "wiremap/model.txt", model)
    write(root, "wiremap/evidence.txt", evidence)
    commit(parent)
    write(root, "wiremap/model.txt", headModel)
    assertEquals(run(parent, "report", "--base", "main", "--root", "services/checkout"), Result(0, headReport, "", Nil))
    val adopted = adoption.replace("checkout write orders-db", "checkout write orders-db via pgbouncer")
    assertEquals(run(parent, "report", "--base", "main~1", "--root", "services/checkout"), Result(0, adopted, "", Nil))
  }

  test("a directory is the base rather than the branch of the same name, which its full name still gives") {
    val root = committed(repository())
    git(root, "branch", "before"): Unit
    write(root, "before/wiremap/model.txt", headModel)
    write(root, "before/wiremap/evidence.txt", evidence)
    write(root, "wiremap/model.txt", headModel)
    assert(run(root, "report", "--base", "before").out.startsWith("### Architecture change\n\nNo architecture change."))
    assertEquals(run(root, "report", "--base", "refs/heads/before"), Result(0, headReport, "", Nil))
  }

  test("only the model of the base is read: its evidence may be missing or not parse, where the head's may not") {
    val root    = committed(repository(evidence = "service checkout {\n"))
    val broken  = repository(evidence = "service checkout {\n")
    val missing = repository()
    Files.delete(missing.resolve("wiremap/evidence.txt"))
    write(root, "wiremap/model.txt", headModel)
    write(root, "wiremap/evidence.txt", evidence)
    List("main", broken.toString, missing.toString).foreach { base =>
      assertEquals(run(root, "report", "--base", base), Result(0, headReport, "", Nil), base)
      assertEquals(run(root, "view", "--link", "--base", base).code, 0, base)
      assertEquals(run(broken, "report", "--base", base).code, 1, base)
    }
  }

  test("a base with a wiremap/ and no model is a problem, which starts with the base as given") {
    val base   = repository()
    Files.delete(base.resolve("wiremap/model.txt"))
    assertEquals(run(repository(), "report", "--base", base.toString), Result(1, "", s"$base/wiremap/model.txt: the file does not exist\n", Nil))
    val root   = committed(base)
    write(root, "wiremap/model.txt", model)
    val result = run(root, "report", "--base", "main")
    assertEquals((result.code, result.out), (1, ""))
    assert(result.err.startsWith("main:wiremap/model.txt: path 'wiremap/model.txt' "), result.err)
    assert(run(root.getParent, "report", "--base", "main", "--root", root.toString).err.startsWith(s"main:$root/wiremap/model.txt:"))
  }

  test("report exits 1 when the report can't be written to stdout") {
    val full = new java.io.OutputStream { def write(b: Int): Unit = throw new java.io.IOException("no space left on device") }
    val err  = new ByteArrayOutputStream
    val base = repository()
    val code = Main.run(
      List("report", "--base", base.toString),
      new PrintStream(full, true, UTF_8),
      new PrintStream(err, true, UTF_8),
      Map("CI" -> "true"),
      repository(),
      _ => ()
    )
    assertEquals((code, err.toString(UTF_8)), (1, "wiremap: the report can't be written\n"))
  }

  test("report doesn't take a base whose wiremap/ can't be looked up for an empty one") {
    val base = repository()
    assume(Files.getFileStore(base).supportsFileAttributeView(classOf[PosixFileAttributeView]), "the file system has no POSIX permissions")
    Files.setPosixFilePermissions(base, PosixFilePermissions.fromString("rw-------")): Unit
    try {
      assume(!Files.isReadable(base.resolve("wiremap/model.txt")), "the permissions don't apply, as for root")
      val result = run(repository(), "report", "--base", base.toString)
      assertEquals(result.code, 1)
      assertEquals(result.out, "")
    } finally Files.setPosixFilePermissions(base, PosixFilePermissions.fromString("rwx------")): Unit
  }

  test("view writes the page to wiremap.html in the current directory, prints its path, and doesn't open it under CI") {
    val root   = repository()
    val cwd    = temporaryDirectory()
    val result = run(cwd, "view", "--root", root.toString)
    val page   = cwd.resolve("wiremap.html")
    assertEquals(result, Result(0, s"$page\n", "", Nil))
    assert(read(cwd, "wiremap.html").startsWith("<!doctype html>"), read(cwd, "wiremap.html").take(100))
    assert(read(cwd, "wiremap.html").contains("orders-db"))
  }

  test("view names the boundary around a model's own nodes after the repository's folder") {
    val root = repository(model = model + "external pay outside\n")
    val cwd  = temporaryDirectory()
    assertEquals(run(cwd, "view", "--root", root.toString, "--no-open").code, 0)
    assert(read(cwd, "wiremap.html").contains(s""""boundary":{"name":"${root.getFileName}""""))
  }

  test("view with a base writes the change page to --out, the same bytes every time, and --no-open keeps it closed") {
    val base  = repository()
    val head  = repository(model = headModel)
    val out   = temporaryDirectory()
    val first = runWith(Map.empty, head, "view", "--base", base.toString, "--out", out.resolve("a.html").toString, "--no-open")
    assertEquals(first, Result(0, s"${out.resolve("a.html")}\n", "", Nil))
    assertEquals(run(head, "view", "--base", base.toString, "--out", out.resolve("b.html").toString).code, 0)
    assertEquals(read(out, "a.html"), read(out, "b.html"))
    assertNotEquals(
      read(out, "a.html"), {
        run(head, "view", "--out", out.resolve("c.html").toString): Unit
        read(out, "c.html")
      }
    )
  }

  test("view exits 1 when the head has no model") {
    val cwd    = temporaryDirectory()
    val result = run(cwd, "view", "--no-open")
    assertEquals(result.code, 1)
    assertEquals(result.err, "wiremap/model.txt: the file does not exist\nwiremap/evidence.txt: the file does not exist\n")
    assert(!Files.exists(cwd.resolve("wiremap.html")))
  }

  test("report --link ends with a link that opens the change in the hosted viewer, which WIREMAP_VIEWER_URL can point elsewhere") {
    val base   = repository()
    val head   = repository(model = headModel)
    val result = run(head, "report", "--base", base.toString, "--link")
    assertEquals(result.code, 0)
    assert(result.out.startsWith(headReport + "\n[Open in the viewer](https://ghostdogpr.github.io/wiremap/view/#"), result.out)
    assert(result.out.endsWith("~change)\n"), result.out)
    val local  = runWith(Map("CI" -> "true", "WIREMAP_VIEWER_URL" -> "http://localhost:5179/view/"), head, "report", "--base", base.toString, "--link")
    assert(local.out.contains("](http://localhost:5179/view/#"), local.out)
    assertEquals(runWith(Map("CI" -> "true", "WIREMAP_VIEWER_URL" -> ""), head, "report", "--base", base.toString, "--link"), result)
  }

  test("view --link prints the link instead of writing a page, on the Map without a base, never opens it, and doesn't take --out") {
    val root  = repository()
    // Without CI or --no-open, which keep a page closed: printing a link opens nothing.
    val plain = runWith(Map.empty, root, "view", "--link")
    assertEquals(plain.code, 0)
    assertEquals(plain.opened, Nil)
    assert(plain.out.startsWith("https://ghostdogpr.github.io/wiremap/view/#") && plain.out.endsWith("~map\n"), plain.out)
    assert(run(root, "view", "--link", "--base", repository().toString).out.endsWith("~change\n"))
    assert(!Files.exists(root.resolve("wiremap.html")))
    assertEquals(
      run(root, "view", "--link", "--out", "x.html"),
      Result(2, "", "wiremap: --link prints a link and writes no page, so it doesn't take --out\n", Nil)
    )
  }
}
