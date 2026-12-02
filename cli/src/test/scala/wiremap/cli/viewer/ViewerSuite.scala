package wiremap.cli.viewer

class ViewerSuite extends munit.FunSuite {

  private val specPage = Viewer.page(Models.model(Models.specModel), Models.evidence(Models.specEvidence))

  // The page's data: the one JSON value the template's script starts from.
  private def data(page: String): String = {
    val start = page.indexOf("const EMBEDDED = ") + "const EMBEDDED = ".length
    page.slice(start, page.indexOf(";\nconst LINK", start))
  }

  private def str(s: String): String = Json.str(s).render

  test("the page holds every node, edge and group of the model, with both layouts") {
    val model = Models.model(Models.tangled)
    val json  = data(Viewer.page(model, Models.evidence("")))
    model.nodes.foreach(n => assert(json.contains(s""""id":${str(n.id.value)},"kind":"${n.kind.keyword}""""), n.id.value))
    for {
      n <- model.nodes
      e <- n.edges
    } {
      val id = s"${n.id.value} ${e.kind.keyword} ${e.target.value}"
      assert(json.contains(s""""id":${str(id)},"src":${str(n.id.value)},"kind":"${e.kind.keyword}","tgt":${str(e.target.value)}"""), id)
    }
    model.groups.foreach(g => assert(json.contains(s""""id":${str(g.id.value)},"members""""), g.id.value))
    assertEquals("\"h\":\\{\"d\":\"M".r.findAllIn(json).size, model.nodes.map(_.edges.size).sum)
    assertEquals("\"v\":\\{\"d\":\"M".r.findAllIn(json).size, model.nodes.map(_.edges.size).sum)
    // A group that overlaps another without holding it is listed but has no region.
    assert(
      json.contains(
        """"id":"overlapping","members":["notifier","search"],"groups":[],"nodes":["notifier","search"],"anchors":[],"memberAnchors":[],"h":null,"v":null}"""
      )
    )
  }

  test("the page loads nothing from outside: two inline scripts, no links, and the fonts embedded") {
    // One in the head that applies the saved theme before the first paint, and the page's own, a module so that it can wait for a link's
    // data.
    assertEquals("<script>".r.findAllIn(specPage).size, 1)
    assertEquals("<script type=\"module\">".r.findAllIn(specPage).size, 1)
    assertEquals("<script".r.findAllIn(specPage).size, 2)
    assert(!specPage.contains("<script src"))
    assert(!specPage.contains("<link"))
    assert(!"(?i)(src|href)=\"(https?:)?//".r.findFirstIn(specPage).isDefined)
    assertEquals("url\\(data:font/woff2;base64,".r.findAllIn(specPage).size, 2)
    assert(!specPage.contains("/*__"), "a template marker was left")
  }

  test("the theme set before the first paint is the one ?theme= asks for, else the saved one") {
    val head = specPage.slice(specPage.indexOf("<script>"), specPage.indexOf("</script>"))
    assert(head.contains("""const q = params.get("theme");"""), head)
    assert(head.contains("""q === "light" || q === "dark" ? q : localStorage.getItem("wiremap-theme")"""), head)
  }

  test("with ?embed, the page shows only the map card, opens the full page on a click, and tells its host its height") {
    val head = specPage.slice(specPage.indexOf("<script>"), specPage.indexOf("</script>"))
    assert(head.contains("""if (params.has("embed")) document.documentElement.classList.add("embed");"""), head)
    assert(specPage.contains(":root.embed .top, :root.embed .q, :root.embed .panel, :root.embed .zoom { display: none; }"))
    assert(specPage.contains("""u.searchParams.delete("embed");"""))
    assert(specPage.contains("""window.parent.postMessage({ wiremap: "height","""))
  }

  test("the page carries the anchors of nodes, edges and groups") {
    val json = data(specPage)
    assert(
      json.contains(
        """"id":"checkout","kind":"service","name":null,"tech":"go","presence":"built","anchors":[{"file":"deploy/compose.yaml","snippet":"checkout:"}],""" +
          """"techAnchors":[{"file":"services/checkout/go.mod","snippet":"go 1.22"}]"""
      )
    )
    assert(json.contains("""{"known":"subscription billing-orders on order-placed is created by the platform team in the cloud console"}"""))
    assert(json.contains(""""memberAnchors":[["checkout",[{"file":"docs/teams.md","snippet":"- checkout: run by the orders team"}]]"""))
    assert(json.contains(""""via":"ingress-nginx""""))
  }

  test("no text in the model can close the page's script") {
    val model    = Models.model("service a {\n  call b\n}\nservice b\n")
    val evidence = Models.evidence("service a {\n  at x.html | </script><script>alert(1)</script>\n  call b at x.html | <!-- -->\n}\n")
    val page     = Viewer.page(model, evidence)
    assertEquals("<script".r.findAllIn(page).size, 2)
    assertEquals("</script>".r.findAllIn(page).size, 2)
    assert(data(page).contains("\\u003c/script\\u003e\\u003cscript\\u003ealert(1)\\u003c/script\\u003e"))
  }

  test("model ids are never keys of the page's objects, since ids such as constructor or __proto__ are not safe ones in JavaScript") {
    val model    = Models.model("service __proto__\nservice constructor\n\ngroup g {\n  member __proto__\n  member constructor\n}\n")
    val evidence = Models.evidence("group g {\n  member __proto__ at x.md | proto\n}\n")
    val json     = data(Viewer.page(model, evidence, Some(model)))
    assert(!json.contains("\"__proto__\":"), json)
    assert(!json.contains("\"constructor\":"), json)
    assert(json.contains(""""memberAnchors":[["__proto__",[{"file":"x.md","snippet":"proto"}]]]"""), json)
  }

  test("the same model gives the same page") {
    assertEquals(Viewer.page(Models.model(Models.specModel), Models.evidence(Models.specEvidence)), specPage)
  }

  test("a model that references undeclared nodes and groups still exports") {
    val model = Models.model("service a {\n  call ghost\n}\ngroup g {\n  member a\n  member ghost\n  group nowhere\n}\n")
    val json  = data(Viewer.page(model, Models.evidence("")))
    assert(json.contains(""""edges":[]"""), json)
    assert(json.contains(""""id":"g","members":["a"],"groups":["nowhere"],"nodes":["a"]"""), json)
  }

  private val base = Models.model(
    """service checkout {
      |  call payments : order
      |  read orders-db : order
      |}
      |service legacy {
      |  write orders-db : order
      |}
      |service payments
      |store orders-db
      |actor user {
      |  call checkout : order
      |}
      |
      |data order
      |
      |group shop {
      |  member checkout
      |  member legacy
      |}
      |""".stripMargin
  )

  private val head = Models.model(
    """service checkout {
      |  call payments : order, card
      |  write orders-db : order
      |}
      |service fraud {
      |  call payments : card
      |}
      |service payments
      |store orders-db
      |actor user {
      |  call checkout : order
      |}
      |
      |data card sensitive payment
      |data order sensitive pii
      |
      |group shop {
      |  member checkout
      |  member fraud
      |}
      |
      |rule no edge from user to any store
      |""".stripMargin
  )

  test("with a base whose group names an undeclared node, what the group had leaves that node out") {
    val before = Models.model("service a\n\ngroup g {\n  member a\n  member ghost\n}\n")
    val after  = Models.model("service a\nservice b\n\ngroup g {\n  member a\n  member b\n}\n")
    val json   = data(Viewer.page(after, Models.evidence(""), Some(before)))
    assert(json.contains(""""ch":"mod","was":{"members":["a"],"groups":[]}"""), json)
  }

  test("on the Change tab, a read that became a write does not share its line on narrow screens") {
    val before                     = Models.model("service api {\n  read db\n}\nstore db\n")
    val after                      = Models.model("service api {\n  write db\n}\nstore db\n")
    val json                       = data(Viewer.page(after, Models.evidence(""), Some(before)))
    def path(kind: String): String =
      s"\"id\":\"api $kind db\",.*?\"vc\":\\{\"d\":\"([^\"]+)\"".r.findFirstMatchIn(json).fold("")(_.group(1))
    assert(path("read").nonEmpty && path("write").nonEmpty, json)
    assertNotEquals(path("read"), path("write"))
  }

  // The positions of nodes, the paths of edges and the regions of groups, in both layouts.
  private def drawn(json: String): List[String] = "\"[hv]\":\\{[^}]*\\}".r.findAllIn(json).toList

  // The change marked on the item with this id.
  private def change(json: String, id: String): Option[String] =
    s"\"id\":\"$id\",.*?\"ch\":\"(\\w+)\"".r.findFirstMatchIn(json).map(_.group(1))

  test("a node's name is in the page, and a renamed node is marked changed, with the name the base had") {
    val before = Models.model("service ordersapi as OrdersApi {\n  call paymentsapi\n}\nservice paymentsapi\n")
    val after  = Models.model("service ordersapi as OrdersAPI {\n  call paymentsapi\n}\nservice paymentsapi as PaymentsApi\n")
    val json   = data(Viewer.page(after, Models.evidence(""), Some(before)))
    assert(json.contains(""""id":"ordersapi","kind":"service","name":"OrdersAPI","tech":null,"presence":"built""""), json)
    assert(json.contains(""""ch":"mod","was":{"kind":"service","name":"OrdersApi","tech":null,"presence":"built"}"""), json)
    assert(json.contains(""""ch":"mod","was":{"kind":"service","name":null,"tech":null,"presence":"built"}"""), json)
    assertEquals(change(json, "ordersapi call paymentsapi"), None)
  }

  test("a node's tech is in the page with its anchors, and a node whose tech changes is marked changed, with the tech the base had") {
    val before   = Models.model("service orders on scala {\n  write orders-db\n}\nstore orders-db on postgres\nchannel events on kafka outside\n")
    val after    = Models.model("service orders on scala {\n  write orders-db\n}\nstore orders-db on mysql\nchannel events outside\n")
    val evidence = Models.evidence("store orders-db {\n  at compose.yaml | db:\n  on mysql at compose.yaml | image: mysql:8\n}\n")
    val json     = data(Viewer.page(after, evidence, Some(before)))
    assert(
      json.contains(
        """"id":"orders-db","kind":"store","name":null,"tech":"mysql","presence":"built","anchors":[{"file":"compose.yaml","snippet":"db:"}],""" +
          """"techAnchors":[{"file":"compose.yaml","snippet":"image: mysql:8"}]"""
      ),
      json
    )
    assert(json.contains(""""id":"orders","kind":"service","name":null,"tech":"scala","presence":"built","anchors":[],"techAnchors":[]"""), json)
    assertEquals(""""id":"orders",.*?"ch":(null|"\w+")""".r.findFirstMatchIn(json).map(_.group(1)), Some("null"))
    assertEquals(change(json, "orders-db"), Some("mod"))
    assert(json.contains(""""ch":"mod","was":{"kind":"store","name":null,"tech":"postgres","presence":"built"}"""), json)
    assert(json.contains(""""ch":"mod","was":{"kind":"channel","name":null,"tech":"kafka","presence":"outside"}"""), json)
  }

  test("without a base, the page has no change data") {
    val json = data(Viewer.page(head, Models.evidence("")))
    assert(!json.contains("\"ch\":"))
    assert(!json.contains("\"change\":"))
  }

  test("with a base, nodes, edges, data and groups are marked added, removed or changed, with what the base had") {
    val json = data(Viewer.page(head, Models.evidence(""), Some(base)))
    assert(json.contains(""""id":"fraud","kind":"service","name":null,"tech":null,"presence":"built","anchors":[],"techAnchors":[]"""), json)
    assertEquals(change(json, "fraud"), Some("add"))
    assertEquals(change(json, "legacy"), Some("del"))
    assert(json.contains(""""ch":"mod","was":{"planned":false,"via":null,"data":["order"]}"""), json)
    assertEquals(change(json, "checkout read orders-db"), Some("del"))
    assert(json.contains(""""id":"card","sensitive":"payment","schema":null,"from":[],"ch":"add""""), json)
    assert(
      json.contains(""""id":"order","sensitive":"pii","schema":null,"from":[],"ch":"mod","was":{"sensitive":null,"schema":null,"from":[]}"""),
      json
    )
    assert(json.contains(""""ch":"mod","was":{"members":["checkout","legacy"],"groups":[]}"""), json)
    assert(json.contains(""""change":{"rules":{"added":["rule no edge from user to any store"],"removed":[]}}"""), json)
  }

  test("with a base, the Map and Data tabs keep the head's layout, as without a base") {
    val alone = drawn(data(Viewer.page(head, Models.evidence(""))))
    assertEquals(alone.size, 2 * (5 + 4 + 1)) // nodes, edges and the group's region
    assertEquals(drawn(data(Viewer.page(head, Models.evidence(""), Some(base)))), alone)
  }

  test("with a base, the Change tab's layout holds the head and what it removed, with the removed nodes in the groups they were in") {
    val json = data(Viewer.page(head, Models.evidence(""), Some(base)))
    assert(
      """"id":"legacy","kind":"service","name":null,"tech":null,"presence":"built","anchors":\[\],"techAnchors":\[\],"h":null,"v":null,"hc":\{"x"""".r
        .findFirstIn(json)
        .isDefined,
      json
    )
    assert(json.contains(""""id":"shop","members":["checkout","fraud","legacy"]"""), json)
    assertEquals("\"h\":\\{\"d\":\"M".r.findAllIn(json).size, 4)
    assertEquals("\"hc\":\\{\"d\":\"M".r.findAllIn(json).size, 6)
  }

  test("on the Change tab, edges of one kind changed in different ways leave a node on lines of their own") {
    val before                            = Models.model("actor user {\n  call a\n  call b\n}\nservice a\nservice b\nservice c\n\ndata x\n")
    val after                             = Models.model("actor user {\n  call a\n  call b : x\n  call c\n}\nservice a\nservice b\nservice c\n\ndata x\n")
    val json                              = data(Viewer.page(after, Models.evidence(""), Some(before)))
    def starts(key: String): List[String] = List("a", "b", "c").flatMap { t =>
      s"\"id\":\"user call $t\",.*?\"$key\":\\{\"d\":\"M([^ ]+) ".r.findFirstMatchIn(json).map(_.group(1))
    }
    assertEquals(starts("h").size, 3, json)
    assertEquals(starts("h").distinct.size, 1, json)
    assertEquals(starts("hc").distinct.size, 3, json)
  }

  test("on the Change tab, a call a service adds to itself is marked added and drawn as its loop, and no node moves") {
    val before                                        = Models.model("service a {\n  call b\n}\nservice b\n")
    val after                                         = Models.model("service a {\n  call a\n  call b\n}\nservice b\n")
    val json                                          = data(Viewer.page(after, Models.evidence(""), Some(before)))
    def route(key: String): Option[String]            = s"\"id\":\"a call a\",.*?\"$key\":\\{\"d\":\"([^\"]+)\"".r.findFirstMatchIn(json).map(_.group(1))
    def node(id: String, key: String): Option[String] = s"\"id\":\"$id\",\"kind\".*?\"$key\":(\\{[^}]*\\})".r.findFirstMatchIn(json).map(_.group(1))
    assertEquals(change(json, "a call a"), Some("add"))
    assertEquals(change(json, "a call b"), None)
    // The loop sits on the node, as on the Map, since a call to itself plays no part in placing nodes.
    List("h", "v").foreach { k =>
      assert(route(k).nonEmpty, json)
      assertEquals(route(s"${k}c"), route(k))
      List("a", "b").foreach { id =>
        assert(node(id, k).nonEmpty, json)
        assertEquals(node(id, s"${k}c"), node(id, k))
      }
    }
  }

  test("on the Change tab, a call to itself that a service removed while becoming another kind is still drawn as its loop") {
    val before = Models.model("service a planned {\n  call a planned\n}\n")
    List("external a outside", "store a planned", "channel a planned", "actor a").foreach { head =>
      val json = data(Viewer.page(Models.model(head + "\n"), Models.evidence(""), Some(before)))
      assertEquals(change(json, "a call a"), Some("del"), head)
      // A removed edge is drawn only on the Change tab's layouts.
      List("hc", "vc").foreach(k => assert(s"\"id\":\"a call a\",.*?\"$k\":\\{\"d\":\"M".r.findFirstIn(json).nonEmpty, s"$head: $json"))
    }
  }

  // The rules the edge with this id breaks, as the page has them.
  private def breaks(json: String, id: String): Option[String] =
    s"\"id\":\"$id\",.*?\"breaks\":(\\[[^\\]]*\\])".r.findFirstMatchIn(json).map(_.group(1))

  test("each edge carries the rules of the head it breaks, found from the model alone, and none without rules") {
    val model = Models.model(
      """service orders {
        |  call carrier : customer
        |  call payments : card
        |  write orders-db : customer
        |}
        |service shipping {
        |  call carrier : customer
        |}
        |store orders-db
        |external carrier outside
        |external payments outside
        |
        |data card sensitive payment
        |data customer sensitive pii
        |
        |rule no call to any external carrying any pii except from shipping to carrier
        |rule no edge from orders carrying any pii except to orders-db
        |""".stripMargin
    )
    // No evidence and no repository: the rules are evaluated on the model.
    val json  = data(Viewer.page(model, Models.evidence("")))
    assertEquals(
      breaks(json, "orders call carrier"),
      Some(
        """["rule no call to any external carrying any pii except from shipping to carrier","rule no edge from orders carrying any pii except to orders-db"]"""
      )
    )
    assertEquals(breaks(json, "orders call payments"), Some("[]"))
    assertEquals(breaks(json, "orders write orders-db"), Some("[]"))
    assertEquals(breaks(json, "shipping call carrier"), Some("[]"))
    val plain = data(Viewer.page(base, Models.evidence("")))
    assert(!plain.contains("\"breaks\":[\""), plain)
    assertEquals("\"breaks\":\\[\\]".r.findAllIn(plain).size, 4)
  }

  test("with a base, the head's edges carry the rules they break, and what the head removed breaks none") {
    val json = data(Viewer.page(head.copy(rules = head.rules ++ Models.model("rule no write\n").rules), Models.evidence(""), Some(base)))
    assertEquals(breaks(json, "checkout write orders-db"), Some("""["rule no write"]"""))
    assertEquals(change(json, "checkout write orders-db"), Some("add"))
    assertEquals(breaks(json, "legacy write orders-db"), Some("[]"))
    assertEquals(change(json, "legacy write orders-db"), Some("del"))
  }

  // The payload of a link's fragment: base64url, then raw deflate, then UTF-8.
  // A stream cut short fails with an EOFException.
  private def payload(fragment: String): String = {
    val bytes    = new java.io.ByteArrayInputStream(java.util.Base64.getUrlDecoder.decode(fragment))
    val inflater = new java.util.zip.Inflater(true)
    try new String(new java.util.zip.InflaterInputStream(bytes, inflater).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
    finally inflater.end()
  }

  test("a link carries the page's data, deflated in base64url, with the wiremap that made it and the data's format") {
    val viewer   = "https://example.com/view/"
    val change   = Viewer.link(viewer, "1.2.3", head, Models.evidence(""), Some(base))
    assert(change.startsWith(viewer + "#"), change)
    assert(change.endsWith("~change"), change)
    val fragment = change.stripPrefix(viewer + "#").stripSuffix("~change")
    assert(fragment.forall(c => c.isLetterOrDigit || c == '-' || c == '_'), fragment)
    assertEquals(
      payload(fragment),
      s"""{"wiremap":"1.2.3","format":${Viewer.Format},"page":${data(Viewer.page(head, Models.evidence(""), Some(base)))}}"""
    )
    val map      = Viewer.link(viewer, "1.2.3", head, Models.evidence(""))
    assert(map.endsWith("~map"), map)
    assert(payload(map.stripPrefix(viewer + "#").stripSuffix("~map")).endsWith(s""""page":${data(Viewer.page(head, Models.evidence("")))}}"""))
  }

  test("the hosted viewer holds no data, knows its data's format, and loads nothing from outside") {
    val page = Viewer.hosted
    assert(page.contains("const EMBEDDED = /*__DATA__*/null;\nconst LINK"), page.take(200))
    assert(page.contains(s"const FORMAT = ${Viewer.Format};"))
    assert(specPage.contains(s"const FORMAT = ${Viewer.Format};"))
    assert(!page.contains("<script src") && !page.contains("<link"))
    assert(!"(?i)(src|href)=\"(https?:)?//".r.findFirstIn(page).isDefined)
  }

  test("the docs site hosts the viewer of this build: scripts/docs-demo.sh writes it") {
    val root   = Iterator
      .iterate(java.nio.file.Paths.get("").toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p => java.nio.file.Files.exists(p.resolve("build.sbt")))
    val hosted = root.map(_.resolve("docs/public/view/index.html")).filter(java.nio.file.Files.exists(_)).map(java.nio.file.Files.readString)
    assert(hosted.contains(Viewer.hosted), "docs/public/view/index.html is missing or stale: run scripts/docs-demo.sh")
  }

  test("a job is drawn with a shape of its own, notched where nothing arrives, and its tech is a language") {
    val page  = Viewer.page(Models.model("job nightly-report on sql {\n  read orders-db\n}\nstore orders-db\n"), Models.evidence(""))
    assert(data(page).contains(""""id":"nightly-report","kind":"job","name":null,"tech":"sql""""))
    assert(page.contains("--k-job:"))
    assert(page.contains("""const KINDS = ["actor", "service", "job", "store", "channel", "external"];"""))
    assert(page.contains("""job: '<g class="ico">"""))
    assert(page.contains("""n.kind === "service" || n.kind === "job" ? "language" : "engine""""))
    val shape = Shapes.of(wiremap.model.NodeKind.Job, "nightly-report", Mode.Wide)
    assertEquals((shape.in, shape.out), (Point(-shape.halfWidth + 8, 0), Point(shape.halfWidth, 0)))
  }

  // The centre of a node in a layout of a page's data.
  private def at(json: String, id: String, key: String): (Double, Double) = {
    val m = s""""id":"$id",.*?"$key":\\{"x":([-\\d.]+),"y":([-\\d.]+)""".r.findFirstMatchIn(json)
    m.fold(fail(s"$id has no $key position"))(m => (m.group(1).toDouble, m.group(2).toDouble))
  }

  // The box of the boundary's region in a layout of a page's data.
  private def frame(json: String, key: String): List[Double] =
    s""""boundary":\\{.*?"$key":\\{"box":\\[([^\\]]*)\\]""".r
      .findFirstMatchIn(json)
      .fold(fail(s"no boundary in $key"))(_.group(1).split(",").toList.map(_.toDouble))

  test("with no group and an outside node, the Map frames the repository's own nodes, actors aside, in a boundary named after its folder") {
    val text    = "service api {\n  call auth\n  write db\n}\nservice auth outside\nstore db\nactor user {\n  call api\n}\n"
    val model   = Models.model(text)
    val json    = data(Viewer.page(model, Models.evidence(""), folder = Some("shop")))
    assert(json.contains(""""boundary":{"name":"shop","h":{"box":"""), json)
    List("h", "v").foreach { key =>
      frame(json, key) match {
        case List(left, top, width, height) =>
          def inside(id: String): Boolean = { val (x, y) = at(json, id, key); x > left && x < left + width && y > top && y < top + height }
          assert(inside("api") && inside("db"), key)
          assert(!inside("auth") && !inside("user"), key)
        case box                            => fail(s"the boundary's box in $key is $box")
      }
    }
    // It is in no list of groups, and nothing else names it.
    assert(json.contains(""""groups":[]"""), json)
    assertEquals("shop".r.findAllIn(json).size, 1)
    // A change carries it in the Change tab's layouts too.
    assert(data(Viewer.page(model, Models.evidence(""), Some(model), Some("shop"))).contains(""""hc":{"box":"""))
    // Without a folder, with a group or with no outside node, there is none, and the data is what it was.
    val grouped = Models.model(text + "group core {\n  member api\n}\n")
    val own     = Models.model(text.replace(" outside", ""))
    assert(!data(Viewer.page(grouped, Models.evidence(""), folder = Some("shop"))).contains("boundary"))
    assert(!data(Viewer.page(own, Models.evidence(""), folder = Some("shop"))).contains("boundary"))
    assertEquals(data(Viewer.page(own, Models.evidence(""), folder = Some("shop"))), data(Viewer.page(own, Models.evidence(""))))
    assert(!data(Viewer.page(model, Models.evidence(""))).contains("boundary"))
  }

  test("the boundary needs two of the repository's own nodes, actors aside, and fits them however many outside nodes share their layers") {
    val outside = (1 to 20).map(i => if (i % 3 == 0) s"store s$i outside\n" else s"external e$i outside\n").mkString
    val acts    = (1 to 20).map(i => if (i % 3 == 0) s"  read s$i\n" else s"  call e$i\n").mkString
    // One own service: no boundary, and the data is what it is without a folder.
    val one     = Models.model(s"service plausible {\n$acts}\nactor user {\n  call plausible\n}\n$outside")
    assert(!data(Viewer.page(one, Models.evidence(""), folder = Some("shop"))).contains("boundary"))
    assertEquals(data(Viewer.page(one, Models.evidence(""), folder = Some("shop"))), data(Viewer.page(one, Models.evidence(""))))
    // A service and its store, called by an actor with every outside node, so that they share a tall layer with them.
    val two     = Models.model(s"actor user {\n$acts  call api\n}\nservice api {\n  write db\n}\nstore db\n$outside")
    val json    = data(Viewer.page(two, Models.evidence(""), folder = Some("shop")))
    List("h", "v").foreach { key =>
      frame(json, key) match {
        case List(left, top, width, height) =>
          val own            = List("api", "db").map(at(json, _, key))
          own.foreach((x, y) => assert(x > left && x < left + width && y > top && y < top + height, s"$key: $x, $y"))
          // Across the layers, the box is no larger than its nodes, its name and the padding around them.
          val (spread, size) =
            if (key == "h") (own.map(_._2).max - own.map(_._2).min, height) else (own.map(_._1).max - own.map(_._1).min, width)
          assert(size - spread <= 160, s"$key: the box is $size across for nodes $spread apart")
        case box                            => fail(s"the boundary's box in $key is $box")
      }
    }
  }

  test("a node's tech anchors are those that repeat its tech") {
    val model    = Models.model("store db on mysql\n")
    val evidence = Models.evidence("store db {\n  at deploy.yaml | db:\n  on mysql known | the console\n  on postgres known | the old console\n}\n")
    assert(data(Viewer.page(model, evidence)).contains(""""techAnchors":[{"known":"the console"}]"""))
  }
}
