package wiremap.cli

import mainargs.{main, ParserForMethods}

object Main {

  @main
  def check(): Unit = notImplemented("check")

  @main
  def report(): Unit = notImplemented("report")

  @main
  def view(): Unit = notImplemented("view")

  private def notImplemented(command: String): Nothing = {
    System.err.println(s"wiremap $command: not implemented yet")
    sys.exit(1)
  }

  private val helpText: String =
    """Usage: wiremap <command> [options]
      |
      |Commands:
      |  check          check the model against the repository (not implemented yet)
      |  report         report on the model (not implemented yet)
      |  view           draw the model (not implemented yet)
      |
      |Options:
      |  -v, --version  print version and exit
      |  -h, --help     print this help""".stripMargin

  private val buildVersion: String =
    Option(getClass.getResourceAsStream("/wiremap-version.txt"))
      .map(is => scala.util.Using.resource(is)(s => new String(s.readAllBytes()).trim))
      .getOrElse("dev")

  val versionText: String = s"wiremap $buildVersion"

  def main(args: Array[String]): Unit =
    if (args.contains("-v") || args.contains("--version")) {
      println(versionText)
      sys.exit(0)
    } else if (args.contains("-h") || args.contains("--help") || args.isEmpty) {
      println(helpText)
      sys.exit(0)
    } else ParserForMethods(this).runOrExit(args.toIndexedSeq): Unit
}
