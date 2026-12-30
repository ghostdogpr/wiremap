package wiremap.model
package reporter

import scala.util.Using

class ReportSuite extends munit.FunSuite {

  private def model(text: String): Model =
    Wiremap.parseModel(text).fold(problems => fail(problems.map(_.render).mkString("\n")), identity)

  private def evidence(text: String): Evidence =
    Wiremap.parseEvidence(text).fold(problems => fail(problems.map(_.render).mkString("\n")), identity)

  private def resource(path: String): String =
    Option(getClass.getResourceAsStream(path)).fold(fail(s"no resource $path"))(Using.resource(_)(s => new String(s.readAllBytes(), "UTF-8")))

  // Checks that the report from `base` to `head` is these lines in its diff block.
  private def reports(base: String, head: String)(lines: String): Unit =
    assertNoDiff(Wiremap.report(model(base), model(head)), s"### Architecture change\n\n```diff\n${lines.stripMargin}\n```\n")

  private val shop =
    """service checkout on go {
      |  call legacy-pay
      |  write orders-db
      |}
      |service legacy-pay {
      |  read orders-db
      |}
      |store orders-db on postgres
      |actor user {
      |  call checkout via ingress
      |}
      |
      |group orders {
      |  member checkout
      |  member orders-db
      |}
      |
      |rule no write to orders-db except from checkout
      |""".stripMargin

  test("each node is followed by its edges, the head's in its order after the ones it removes, and an edge of another kind is another edge") {
    reports(
      shop,
      """store orders-db on postgres
        |service payments on kotlin {
        |  call api.pay.example.com
        |}
        |service checkout on go {
        |  call payments
        |  read orders-db
        |}
        |external api.pay.example.com outside
        |actor user {
        |  call checkout via ingress
        |}
        |
        |group orders {
        |  member checkout
        |  member orders-db
        |}
        |
        |rule no write to orders-db except from checkout
        |""".stripMargin
    )("""- service legacy-pay
        |- legacy-pay read orders-db
        |+ service payments on kotlin
        |+ payments call api.pay.example.com
        |- checkout call legacy-pay
        |- checkout write orders-db
        |+ checkout call payments
        |+ checkout read orders-db
        |+ external api.pay.example.com outside""")
  }

  test("a changed node or edge is its line before, then its line after") {
    reports(
      shop,
      shop
        .replace("service checkout on go", "job checkout as Checkout on java")
        .replace("  write orders-db", "  write orders-db via pgbouncer")
        .replace("service legacy-pay", "service legacy-pay planned")
        .replace("  read orders-db", "  read orders-db planned")
        .replace("  call checkout via ingress", "  call checkout")
    )("""- service checkout on go
        |+ job checkout as Checkout on java
        |- checkout write orders-db
        |+ checkout write orders-db via pgbouncer
        |- service legacy-pay
        |+ service legacy-pay planned
        |- legacy-pay read orders-db
        |+ legacy-pay read orders-db planned
        |- user call checkout via ingress
        |+ user call checkout""")
  }

  test("groups with their members and inner groups, then rules, come after the nodes") {
    reports(
      shop + "group legacy {\n  member legacy-pay\n}\n",
      shop
        .replace("store orders-db on postgres", "store orders-db on mysql")
        .replace("  member orders-db\n", "  member user\n")
        .replace("rule no write to orders-db except from checkout", "group shop {\n  group orders\n}\n\nrule no edge from user to any store")
    )("""- store orders-db on postgres
        |+ store orders-db on mysql
        |- group legacy
        |- group legacy member legacy-pay
        |- group orders member orders-db
        |+ group orders member user
        |+ group shop
        |+ group shop group orders
        |- rule no write to orders-db except from checkout
        |+ rule no edge from user to any store""")
  }

  test("lines that only move, comments and an id's repeats are no change") {
    val moved =
      """# The shop.
        |rule no write to orders-db except from checkout
        |group orders {
        |  member orders-db
        |  member checkout
        |}
        |actor user {
        |  call checkout via ingress
        |}
        |store orders-db on postgres
        |store orders-db on mysql
        |service legacy-pay {
        |  read orders-db
        |}
        |service checkout on go {
        |  # Saves the order.
        |  write orders-db
        |  call legacy-pay
        |}
        |""".stripMargin
    assertEquals(Wiremap.report(model(shop), model(moved)), "### Architecture change\n\nNo architecture change.\n")
  }

  // The base and head models of three otel-demo pull requests: Kafka with accounting and fraud detection (#457), flagd replacing the feature
  // flag service (#1388), and the recommendation service rewritten from Python to Java, which changes only its language (#3966).
  List("457", "1388", "3966").foreach { pr =>
    test(s"otel-demo #$pr: the models are in canonical form, and the report matches the golden one, byte for byte") {
      val base = resource(s"/otel/$pr/base/${Wiremap.ModelFile}")
      val head = resource(s"/otel/$pr/head/${Wiremap.ModelFile}")
      List(base, head).foreach(text => assertEquals(Wiremap.formatModel(model(text)), text))
      assertEquals(Wiremap.report(model(base), model(head)), resource(s"/otel/$pr/report.md"))
    }
  }

  test("otel-demo #457: the evidence, which the release workflow's report reads, is in canonical form") {
    List("base", "head").foreach { side =>
      val text = resource(s"/otel/457/$side/${Wiremap.EvidenceFile}")
      assertEquals(Wiremap.formatEvidence(evidence(text)), text)
    }
  }
}
