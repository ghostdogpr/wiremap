package wiremap.cli

import java.net.URLClassLoader
import java.nio.file.{Files, Path, Paths}

import scala.jdk.CollectionConverters.*
import scala.util.Using

// The GitHub Action's scripts/action.sh, run by bash in a shallow clone of the merge commit of a pull request, as actions/checkout makes it.
// Its bin/wiremap is this build's Main, and the `gh` first on the PATH keeps the pull request's comments as files: no network.
class ActionSuite extends munit.FunSuite with ShellScripts {

  // Answers the calls that the script makes on pull request 7 from the directory $GITHUB, or refuses to write when it holds `read-only`.
  private val gh =
    """#!/bin/sh
      |set -eu
      |path="$2"
      |for filter; do :; done
      |if [ "$path" = repos/bookshop/shop/pulls/7 ]; then
      |  jq -n --arg sha "$(cat "$GITHUB/head")" '{head: {sha: $sha}}' | jq -r "$filter"
      |elif [ "$path" = 'repos/bookshop/shop/issues/7/comments?per_page=100' ]; then
      |  for comment in "$GITHUB"/comments/*; do
      |    [ -e "$comment" ] || continue
      |    name="$(basename "$comment")"
      |    jq -Rs --arg id "${name%%-*}" --arg login "${name#*-}" '{id: ($id | tonumber), user: {login: $login}, body: .}' "$comment"
      |  done | jq -s . | jq -r "$filter"
      |elif [ -e "$GITHUB/read-only" ]; then
      |  echo 'gh: Resource not accessible by integration (HTTP 403)' >&2
      |  exit 1
      |elif [ "$path" = repos/bookshop/shop/issues/7/comments ]; then
      |  cat > "$GITHUB/comments/$(($(ls "$GITHUB/comments" | wc -l) + 1))-github-actions[bot]"
      |else
      |  id="${path#repos/bookshop/shop/issues/comments/}"
      |  cat > "$(ls -d "$GITHUB/comments/$id-"*)"
      |fi
      |""".stripMargin

  // sbt loads the tests' classes in a class loader of its own, so they aren't on the class path of the JVM.
  private val classPath = getClass.getClassLoader match {
    case loader: URLClassLoader => loader.getURLs.map(url => Paths.get(url.toURI)).mkString(":")
    case _                      => System.getProperty("java.class.path")
  }

  private val java = Paths.get(System.getProperty("java.home"), "bin/java")

  private val wiremap =
    s"""#!/bin/sh
       |echo "$$*" >> "$$GITHUB/wiremap"
       |exec '$java' -XX:TieredStopAtLevel=1 -cp '$classPath' wiremap.cli.Main "$$@"
       |""".stripMargin

  /**
    * A run of the action: its exit status, its log, the job summary and the commands it gave wiremap.
    */
  final private case class Run(code: Int, log: String, summary: String, wiremap: List[String])

  /**
    * A repository and pull request 7 on GitHub, from the branch `change`.
    */
  final private class PullRequest {
    val repository: Path = temporaryDirectory()
    val github: Path     = temporaryDirectory()
    private val home     = temporaryDirectory()
    private val action   = temporaryDirectory()

    Files.createDirectories(github.resolve("comments")): Unit
    write(github.resolve("bin/gh"), gh, executable = true): Unit
    write(action.resolve("bin/wiremap"), wiremap, executable = true): Unit
    git("init", "-q", "-b", "main"): Unit

    private val environment = Map("HOME" -> home.toString, "PATH" -> (github.resolve("bin").toString :: systemPath).mkString(":"))

    def git(args: String*): String = ActionSuite.this.git(repository, args*)

    def commit(files: (String, String)*): Unit = {
      files.foreach((path, content) => write(repository.resolve(path), content))
      ActionSuite.this.commit(repository)
    }

    // Merges `change` into `main`, as GitHub does for a pull request, and makes its last commit the pull request's head.
    def push(): Unit = {
      git("switch", "-q", "-C", "merge", "main"): Unit
      git("merge", "-q", "--no-ff", "-m", "merge", "change"): Unit
      git("switch", "-q", "change"): Unit
      write(github.resolve("head"), git("rev-parse", "change")): Unit
    }

    def run(env: Map[String, String] = Map.empty, branch: String = "merge", depth: Int = 2): Run = {
      val clone       = temporaryDirectory()
      val stepSummary = temporaryDirectory().resolve("summary")
      git("clone", "-q", "--depth", depth.toString, "--branch", branch, repository.toUri.toString, clone.toString): Unit
      Files.deleteIfExists(github.resolve("wiremap")): Unit
      val variables   = Map(
        // The checkout of a container job belongs to another user.
        "GIT_TEST_ASSUME_DIFFERENT_OWNER" -> "1",
        "GITHUB"                          -> github.toString,
        "GITHUB_ACTION_PATH"              -> action.toString,
        "GITHUB_EVENT_NAME"               -> "pull_request",
        "GITHUB_REPOSITORY"               -> "bookshop/shop",
        "GITHUB_RUN_ID"                   -> "42",
        "GITHUB_SERVER_URL"               -> "https://github.com",
        "GITHUB_STEP_SUMMARY"             -> stepSummary.toString,
        "PULL_REQUEST"                    -> "7",
        "PULL_REQUEST_HEAD"               -> git("rev-parse", "change"),
        "WIREMAP_VIEWER_URL"              -> ""
      )
      val result      = runIn(clone, environment ++ variables ++ env, "bash", checkout.resolve("scripts/action.sh").toString)
      Run(result.code, result.out + result.err, read(stepSummary), read(github.resolve("wiremap")).linesIterator.toList)
    }

    def comments: List[String] =
      Using.resource(Files.list(github.resolve("comments")))(_.iterator.asScala.toList.sorted.map(Files.readString(_)))
  }

  private def read(file: Path): String = if (Files.exists(file)) Files.readString(file) else ""

  private def model(directory: String, stores: String*): Seq[(String, String)] = {
    val writes  = stores.map(s => s"  write $s\n").mkString
    val anchors = stores.map(s => s"  write $s at main.go | open($s)\n").mkString
    Seq(
      "main.go"              -> s"orders\n${stores.map(s => s"open($s)\n").mkString}",
      "wiremap/model.txt"    -> s"service orders {\n$writes}\n${stores.map(s => s"store $s\n").mkString}",
      "wiremap/evidence.txt" ->
        s"service orders {\n  at main.go | orders\n$anchors}\n${stores.map(s => s"store $s {\n  at main.go | open($s)\n}\n").mkString}"
    ).map((path, content) => s"$directory$path" -> content)
  }

  // A pull request that commits `head` to a repository with the files `base`.
  private def pullRequest(base: Seq[(String, String)], head: Seq[(String, String)]): PullRequest = {
    val pull = new PullRequest
    pull.commit(base*)
    pull.git("switch", "-q", "-c", "change"): Unit
    pull.commit(head*)
    pull.push()
    pull
  }

  // A pull request that adds the store `invoices` to the model in `directory`.
  private def changed(directory: String = ""): PullRequest =
    pullRequest(model(directory, "books") :+ ("README.md" -> "The bookshop\n"), model(directory, "books", "invoices"))

  private val marker = "<!-- wiremap -->\n"

  private val noChange = s"$marker### Architecture change\n\nNo architecture change."

  private val change = "\n\n```diff\n+ orders write invoices\n+ store invoices\n```\n"

  private val unreported = "\n\nThe change can't be reported: see the job's log.\n\n"

  test("a changed model is checked, and its report goes to the job summary and a new comment") {
    val pull   = changed()
    val base   = pull.git("rev-parse", "main")
    // The base branch may have moved since GitHub built the merge commit.
    pull.git("branch", "-f", "main", "change"): Unit
    val result = pull.run()
    assertEquals(result.code, 0, result.log)
    assertEquals(result.wiremap, List("check --root .", s"report --base $base --link --root ."))
    assert(result.summary.startsWith(s"### Architecture change$change"), result.summary)
    assert(result.summary.contains("[Open in the viewer](https://ghostdogpr.github.io/wiremap/view/"), result.summary)
    assertEquals(pull.comments, List(marker + result.summary))
  }

  test("a pull request that changes no folder with a model runs no wiremap, and one that changes no architecture posts nothing") {
    val pull   = pullRequest(model("services/orders/", "books"), Seq("README.md" -> "The bookshop\n"))
    assertEquals(pull.run(), Run(0, "The pull request changes no folder with a Wiremap model.\n", "", Nil))
    assertEquals(pull.comments, Nil)
    pull.commit("services/orders/main.go" -> "package main\norders\nopen(books)\n")
    pull.push()
    val result = pull.run()
    assertEquals((result.code, result.summary, result.wiremap.size), (0, "", 2), result.log)
    assertEquals(pull.comments, Nil)
  }

  test("a later push updates the comment, and says when the architecture doesn't change any more") {
    val pull = changed()
    write(pull.github.resolve("comments/1-reader"), s"${marker}Not the action's comment"): Unit
    assertEquals(pull.run().code, 0)
    pull.commit(model("", "books", "invoices", "ledger")*)
    pull.push()
    val next = pull.run()
    assert(
      next.summary.startsWith("### Architecture change\n\n```diff\n+ orders write invoices\n+ orders write ledger\n+ store invoices\n"),
      next.summary
    )
    assertEquals(pull.comments, List(s"${marker}Not the action's comment", marker + next.summary))
    pull.commit((model("", "books") :+ ("README.md" -> "The best bookshop\n"))*)
    pull.push()
    assertEquals(pull.run().summary, "")
    assertEquals(pull.comments.drop(1), List(noChange))
    // Nothing of the model's folder is left in the pull request.
    pull.commit("README.md" -> "The bookshop\n", "main.go" -> "orders\nopen(books)\n")
    write(pull.github.resolve("comments/2-github-actions[bot]"), s"${marker}An earlier report"): Unit
    pull.push()
    assertEquals(pull.run().wiremap, Nil)
    assertEquals(pull.comments.drop(1), List(noChange))
  }

  test("each changed model is checked and reported, whatever its folder's name, and a stale anchor fails the job at the end") {
    val odd    = "-my $HOME orders"
    val pull   = pullRequest(
      model("", "books") ++ model(s"$odd/", "books") ++ model("services/shipping/", "books"),
      model("", "books", "invoices") ++ model(s"$odd/", "books", "invoices") :+ (s"$odd/main.go" -> "orders\nopen(books)\n")
    )
    val result = pull.run()
    assertEquals(result.code, 1)
    assert(result.log.contains(s"$odd/wiremap/evidence.txt:"), result.log)
    assert(result.summary.startsWith(s"### Architecture change in `$odd`$change"), result.summary)
    assert(result.summary.contains(s"### Architecture change in the repository root$change"), result.summary)
    assert(!result.summary.contains("shipping"), result.summary)
    assertEquals(pull.comments, List(marker + result.summary))
  }

  test("a model that doesn't parse fails the job, is named in the report, and runs no workflow command its folder's name holds") {
    val folder             = "::error::x\n::error::orders"
    val pull               = pullRequest(model(s"$folder/", "books"), Seq(s"$folder/wiremap/model.txt" -> "service orders {\n"))
    val result             = pull.run()
    assertEquals((result.code, result.summary), (1, s"### Architecture change in `$folder`$unreported"))
    assertEquals(pull.comments, List(marker + result.summary))
    val lines              = result.log.linesIterator.toList
    val token              = lines.headOption.getOrElse("").stripPrefix("::stop-commands::")
    assert(token.startsWith("wiremap-"), result.log)
    val (stopped, resumed) = lines.span(_ != s"::$token::")
    // `check` prints the problem to stdout, and `report` to stderr.
    assertEquals(stopped.count(_.startsWith("::error::orders/wiremap/model.txt:")), 2, result.log)
    assertEquals(resumed, List(s"::$token::"))
  }

  test("a pull request that repairs a model that didn't parse passes") {
    val pull   = pullRequest(model("", "books") :+ ("wiremap/model.txt" -> "service orders {\n"), model("", "books"))
    val result = pull.run()
    assertEquals((result.code, result.summary), (0, s"### Architecture change$unreported"), result.log)
    assertEquals(pull.comments, List(marker + result.summary))
  }

  test("a run for a commit that is not the pull request's head any more posts nothing") {
    val pull   = changed()
    write(pull.github.resolve("head"), "0" * 40): Unit
    val result = pull.run()
    assertEquals(result.code, 0, result.log)
    assert(result.summary.nonEmpty)
    assertEquals(pull.comments, Nil)
  }

  test("a refused comment is a warning, with the report in the job summary") {
    val pull   = changed()
    write(pull.github.resolve("read-only"), ""): Unit
    val result = pull.run()
    assertEquals(result.code, 0, result.log)
    assert(result.log.contains("::warning::Wiremap could not comment on the pull request"), result.log)
    assert(result.log.contains("pull-requests: write"), result.log)
    assert(result.summary.startsWith(s"### Architecture change$change"), result.summary)
    assertEquals(pull.comments, Nil)
  }

  test("a report too long for a comment is replaced by a link to the run") {
    val pull   = changed()
    pull.commit(model("", List.tabulate(30)(n => s"${"a" * 1200}-${10 + n}") :+ "books"*)*)
    pull.push()
    val result = pull.run()
    assertEquals(result.code, 0, result.log)
    assert(result.summary.length > 65536, result.summary.length)
    assertEquals(
      pull.comments,
      List(
        s"$marker### Architecture change\n\nThe report is too long for a comment: it is in the [job summary](https://github.com/bookshop/shop/actions/runs/42)."
      )
    )
  }

  test("a checkout that is not the merge commit with its parents, or another event, fails with what to set") {
    val pull = changed()
    List(pull.run(branch = "change"), pull.run(depth = 1), pull.run(env = Map("GITHUB_EVENT_NAME" -> "push"))).foreach { result =>
      assertEquals((result.code, result.wiremap), (1, Nil), result.log)
      assert(result.log.startsWith("::error::"), result.log)
      assert(List("pull_request", "default ref", "fetch-depth: 2").forall(result.log.contains), result.log)
    }
    assertEquals(pull.comments, Nil)
  }

  test("viewer-url is the address of the report's link") {
    val result = changed().run(env = Map("WIREMAP_VIEWER_URL" -> "https://bookshop.example.com/wiremap/"))
    assert(result.summary.contains("[Open in the viewer](https://bookshop.example.com/wiremap/#"), result.summary)
  }
}
