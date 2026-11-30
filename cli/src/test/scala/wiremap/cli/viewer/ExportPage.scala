package wiremap.cli.viewer

import java.nio.file.{Files, Paths}

/**
  * Writes the viewer's page for a model, for looking at it until the `view` command exists:
  * `sbt "cli/Test/runMain wiremap.cli.viewer.ExportPage <model.txt> <evidence.txt> <page.html> [<base model.txt>]"`, where the base model,
  * when given, adds the Change tab.
  */
object ExportPage {

  def main(args: Array[String]): Unit = args.toList match {
    case model :: evidence :: out :: base if base.size <= 1 =>
      val m                       = Models.model(Files.readString(Paths.get(model)))
      val e                       = Models.evidence(Files.readString(Paths.get(evidence)))
      val b                       = base.headOption.map(f => Models.model(Files.readString(Paths.get(f))))
      def timed(): (String, Long) = {
        val start = System.nanoTime()
        val page  = Viewer.page(m, e, b)
        (page, (System.nanoTime() - start) / 1000000)
      }
      val (page, cold)            = timed()
      val warm                    = (1 to 5).map(_ => timed()._2).min
      Files.writeString(Paths.get(out), page): Unit
      println(s"$out: ${page.length} characters, both layouts and the page in $cold ms cold, $warm ms warm")
    case _                                                  =>
      System.err.println("usage: ExportPage <model.txt> <evidence.txt> <page.html> [<base model.txt>]")
  }
}
