package wiremap.cli.viewer

import java.nio.file.{Files, Path, Paths}

import wiremap.model.{Evidence, Model, Wiremap}

/**
  * Made-up models for the viewer's tests.
  */
object Models {

  def model(text: String): Model = Wiremap.parseModel(text) match {
    case Right(m)       => m
    case Left(problems) => throw new IllegalArgumentException(problems.map(_.render).mkString("\n"))
  }

  def evidence(text: String): Evidence = Wiremap.parseEvidence(text) match {
    case Right(e)       => e
    case Left(problems) => throw new IllegalArgumentException(problems.map(_.render).mkString("\n"))
  }

  private lazy val spec: String = {
    def find(dir: Path): Option[Path] =
      Option(dir).flatMap(d => Some(d.resolve("skills/wiremap/format.md")).filter(Files.isRegularFile(_)).orElse(find(d.getParent)))
    find(Paths.get("").toAbsolutePath).map(Files.readString).getOrElse(throw new IllegalStateException("skills/wiremap/format.md not found"))
  }

  private def block(after: String): String = {
    val start = spec.indexOf(s"`$after`:\n\n```\n")
    val body  = spec.drop(start).dropWhile(_ != '\n').drop(2).drop(4)
    body.take(body.indexOf("```\n"))
  }

  // The example of `skills/wiremap/format.md`.
  lazy val specModel: String    = block("wiremap/model.txt")
  lazy val specEvidence: String = block("wiremap/evidence.txt")

  // Cycles (a call each way, a service that publishes to and consumes from one channel), a channel with many consumers, nested groups,
  // an outside node that starts an edge, planned nodes and edges, a node without edges, long and non-Latin ids, calls from a node to
  // itself, on a service in nested groups and on one beside its store, and techs under the names of services, stores and a channel.
  val tangled: String =
    """service accounts {
      |  call ledger : account
      |  read accounts-db : account
      |}
      |service ledger on scala {
      |  call accounts : account
      |  call ledger : entry
      |  write ledger-db : entry
      |  publish events : entry
      |  consume events : entry
      |}
      |service notifier {
      |  call mail.example.com : account
      |  consume events : entry
      |}
      |service reporting-and-reconciliation-batch-processor {
      |  read ledger-db : entry
      |  consume events : entry
      |}
      |service search on go {
      |  call search : entry
      |  consume events : entry
      |  write search-index : entry
      |}
      |service 注文サービス {
      |  consume events : entry
      |  call ledger planned : entry
      |}
      |service archiver on python planned {
      |  consume events planned : entry
      |}
      |service gateway {
      |  call accounts : account
      |  call ledger : entry
      |}
      |store accounts-db
      |store ledger-db on postgres
      |store search-index
      |store scratch on redis
      |channel events on kafka
      |external mail.example.com outside
      |external partner-webhooks outside {
      |  call gateway : entry
      |}
      |actor user {
      |  call gateway via edge-proxy : account
      |}
      |actor operator {
      |  call reporting-and-reconciliation-batch-processor : entry
      |}
      |
      |data account sensitive pii
      |data entry
      |
      |group core {
      |  member gateway
      |  group money
      |}
      |group money {
      |  member accounts
      |  member accounts-db
      |  group books
      |}
      |group books {
      |  member ledger
      |  member ledger-db
      |}
      |group search-team {
      |  member search
      |  member search-index
      |  member scratch
      |}
      |group overlapping {
      |  member search
      |  member notifier
      |}
      |""".stripMargin

  // A model of about a hundred nodes, generated the same way every time.
  lazy val large: String = {
    var seed                  = 42L
    def next(bound: Int): Int = {
      seed = seed * 6364136223846793005L + 1442695040888963407L
      ((seed >>> 33) % bound).toInt
    }
    val services              = (0 until 60).map(i => f"svc-$i%02d")
    val stores                = (0 until 18).map(i => f"db-$i%02d")
    val channels              = (0 until 10).map(i => f"topic-$i%02d")
    val externals             = (0 until 8).map(i => f"ext-$i%02d.example.com")
    val lines                 = services.zipWithIndex.map { (s, i) =>
      // Calls go to later services, so that most of the graph flows one way, plus a few calls back.
      val calls    = (0 until 2).map(_ => i + 1 + next(8)).filter(_ < services.size).map(services).distinct
      val back     = if (i % 17 == 16) List(services(i / 2)) else Nil
      val write    = if (i % 3 == 0) List(s"  write ${stores(i / 3 % stores.size)} : record") else Nil
      val read     = if (i % 5 == 1) List(s"  read ${stores(next(stores.size))} : record") else Nil
      val publish  = if (i % 4 == 0) List(s"  publish ${channels(next(channels.size))} : event") else Nil
      val consume  = if (i % 4 == 2) List(s"  consume ${channels(next(channels.size))} : event") else Nil
      val external = if (i % 9 == 4) List(s"  call ${externals(next(externals.size))}") else Nil
      val edges    = ((calls ++ back).distinct.sorted.map(c => s"  call $c : record") ++ external).sorted ++ read ++ write ++ publish ++ consume
      val lang     = if (i % 3 == 1) " on scala" else ""
      if (edges.isEmpty) s"service $s$lang" else (s"service $s$lang {" +: edges :+ "}").mkString("\n")
    }
    val actors                = List("actor user {", "  call svc-00 : record", "  call svc-01 : record", "}", "actor operator {", "  call svc-30", "}")
    val groups                = (0 until 10).map { k =>
      val members = (services.slice(k * 6, k * 6 + 4) ++ stores.slice(k * 2, k * 2 + 1)).sorted
      (s"group team-$k {" +: members.map(m => s"  member $m") :+ "}").mkString("\n")
    } :+ "group platform {\n  group team-0\n  group team-1\n}"
    // Every other store and channel has a tech.
    val tech                  = (i: Int, word: String) => if (i % 2 == 0) s" on $word" else ""
    (lines ++ stores.zipWithIndex.map((s, i) => s"store $s${tech(i, "postgres")}") ++ channels.zipWithIndex.map((c, i) =>
      s"channel $c${tech(i, "kafka")}"
    ) ++ externals.map(e => s"external $e outside") ++ actors)
      .mkString("", "\n", "\n\ndata event\ndata record\n\n") + groups.mkString("", "\n", "\n")
  }
}
