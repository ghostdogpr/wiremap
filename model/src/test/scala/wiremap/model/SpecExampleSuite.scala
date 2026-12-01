package wiremap.model

import java.nio.file.{Files, Path, Paths}

class SpecExampleSuite extends munit.FunSuite {

  private def spec: String = {
    def find(dir: Path): Option[Path] =
      Option(dir).flatMap(d => Some(d.resolve("skills/wiremap/format.md")).filter(Files.isRegularFile(_)).orElse(find(d.getParent)))
    find(Paths.get("").toAbsolutePath) match {
      case Some(path) => Files.readString(path)
      case None       => fail("skills/wiremap/format.md not found")
    }
  }

  private def block(after: String): String = {
    val start = spec.indexOf(s"`$after`:\n\n```\n")
    assert(start >= 0, s"no example for $after")
    val body  = spec.drop(start).dropWhile(_ != '\n').drop(2).drop(4)
    body.take(body.indexOf("```\n"))
  }

  private val schemas = List(
    "proto/cart.proto"  -> "message Cart {}\n",
    "api/billing.yaml"  -> "openapi: 3.0.0\n",
    "proto/order.proto" -> "message Order {}\n"
  )

  test("the spec's example is canonical") {
    assertEquals(Wiremap.parseModel(block("wiremap/model.txt")).map(Wiremap.formatModel), Right(block("wiremap/model.txt")))
    assertEquals(Wiremap.parseEvidence(block("wiremap/evidence.txt")).map(Wiremap.formatEvidence), Right(block("wiremap/evidence.txt")))
  }

  test("the spec's example is valid") {
    val evidence = block("wiremap/evidence.txt")
    assertEquals(Fixture.problems(block("wiremap/model.txt"), evidence, Fixture.filesFor(evidence, schemas*)*), Nil)
  }

  test("the spec's example fails when checkout writes invoices-db") {
    val model    = block("wiremap/model.txt").replace(
      "  write orders-db : customer, order\n",
      "  write invoices-db : invoice\n  write orders-db : customer, order\n"
    )
    val evidence = block("wiremap/evidence.txt").replace(
      "  write orders-db at services/checkout/main.go",
      "  write invoices-db at services/checkout/main.go | invoices := store.Open(cfg.InvoicesDSN)\n  write orders-db at services/checkout/main.go"
    )
    val files    = Fixture.filesFor(evidence, schemas*)
    val anchor   = "\n  at services/checkout/main.go | invoices := store.Open(cfg.InvoicesDSN) (wiremap/evidence.txt:18)"
    assertEquals(
      Fixture.problems(model, evidence, files*),
      List(
        s"wiremap/model.txt:10: checkout write invoices-db breaks `rule no read from group orders to invoices-db` (line 49)$anchor",
        s"wiremap/model.txt:10: checkout write invoices-db breaks `rule no write to invoices-db except from group payments` (line 51)$anchor"
      )
    )
  }
}
