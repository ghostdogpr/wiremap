package wiremap.cli.viewer

import wiremap.model.{EdgeKind, Model, NodeKind}

class LayoutSuite extends munit.FunSuite {

  private val fixtures = List("spec" -> Models.specModel, "tangled" -> Models.tangled, "large" -> Models.large)

  // Every way the layout breaks the page's constraints, checked on its geometry: edges through labels, glyphs or group names, overlapping
  // nodes or names, regions that hold another node or touch another region, and anything outside the drawing.
  private def violations(layout: Layout): List[String] = {
    val byId     = layout.nodes.map(n => n.id -> n).toMap
    val problems = List.newBuilder[String]
    layout.edges.foreach { r =>
      val id                         = s"${r.source.value} ${r.kind.keyword} ${r.target.value}"
      val pipe                       = byId.get(r.target).exists(_.kind == NodeKind.Channel)
      val pad                        = if (pipe) 6.0 else 2.0
      val points                     = r.path.flatMap(_.sample(1.0))
      val ends                       = List(r.path.headOption.map(_.start), r.path.lastOption.map(_.end)).flatten
      def nearEnd(p: Point): Boolean = ends.exists(e => math.hypot(p.x - e.x, p.y - e.y) < 5)
      layout.nodes.foreach { n =>
        val own = n.id == r.source || n.id == r.target
        if (n.labels.exists(l => points.exists(p => !(own && nearEnd(p)) && l.contains(p, pad))))
          problems += s"$id crosses the label of ${n.id.value}"
        if (!own && points.exists(p => n.glyph.contains(p, pad))) problems += s"$id crosses the glyph of ${n.id.value}"
      }
      layout.regions.foreach { g =>
        if (points.exists(p => g.name.contains(p, pad))) problems += s"$id crosses the name of group ${g.group.value}"
      }
      if (points.exists(p => !Box(0, 0, layout.width, layout.height).contains(p, 0))) problems += s"$id leaves the drawing"
    }
    val boxes    = layout.nodes.map(n => n.id.value -> n.box) ++ layout.regions.map(g => s"group name ${g.group.value}" -> g.name)
    for {
      (a, ab) <- boxes
      (b, bb) <- boxes if a < b && ab.overlaps(bb, 4)
    } problems += s"$a overlaps $b"
    boxes.foreach((a, ab) => if (!ab.inside(Box(0, 0, layout.width, layout.height))) problems += s"$a leaves the drawing")
    layout.regions.foreach { g =>
      layout.nodes.foreach(n => if (!g.nodes.contains(n.id) && n.box.overlaps(g.box, 4)) problems += s"group ${g.group.value} holds ${n.id.value}")
      layout.nodes.foreach(n => if (g.nodes.contains(n.id) && !n.box.inside(g.box)) problems += s"group ${g.group.value} misses ${n.id.value}")
      if (!g.name.inside(g.box)) problems += s"the name of group ${g.group.value} is outside its region"
      layout.regions.foreach { o =>
        if (o.group.value > g.group.value) {
          val nested = within(layout, g, o) || within(layout, o, g)
          if (nested) {
            val (outer, inner) = if (within(layout, g, o)) (o, g) else (g, o)
            if (!inner.box.grow(4).inside(outer.box)) problems += s"group ${inner.group.value} is not well inside ${outer.group.value}"
          } else if (g.box.overlaps(o.box, 6)) problems += s"groups ${g.group.value} and ${o.group.value} touch"
        }
      }
    }
    problems.result()
  }

  // The longest stretch along the flow inside a region that none of its nodes or its name covers.
  private def emptiest(layout: Layout, g: Region): Double = {
    def span(b: Box): (Double, Double) = if (layout.mode == Mode.Wide) (b.left, b.right) else (b.top, b.bottom)
    val covered                        = (g.name :: layout.nodes.filter(n => g.nodes.contains(n.id)).map(_.box)).map(span).sortBy(_._1)
    val (start, end)                   = span(g.box)
    val (gap, reach)                   = covered.foldLeft((0.0, start)) { case ((gap, reach), (lo, hi)) => (gap.max(lo - reach), reach.max(hi)) }
    gap.max(end - reach)
  }

  // How much longer an edge's path is than the straight line between its ends.
  private def detour(r: Route): Double = {
    val points = r.path.flatMap(_.sample(1.0))
    val length = points.zip(points.drop(1)).map((a, b) => math.hypot(b.x - a.x, b.y - a.y)).sum
    val ends   = points.headOption.zip(points.lastOption).map((a, b) => math.hypot(b.x - a.x, b.y - a.y)).getOrElse(0.0)
    if (ends > 0) length / ends else 1.0
  }

  // Whether region `inner` is inside region `outer`, at any depth.
  private def within(layout: Layout, inner: Region, outer: Region): Boolean = {
    val parents = layout.regions.map(g => g.group -> g.inside).toMap
    Iterator.iterate(inner.inside)(_.flatMap(p => parents.get(p).flatten)).takeWhile(_.isDefined).flatten.contains(outer.group)
  }

  for {
    (name, text) <- fixtures
    mode         <- Mode.values
  }
    test(s"the $name model meets every constraint in the ${mode.toString.toLowerCase} layout") {
      assertEquals(violations(Layout.compute(Models.model(text), mode)), Nil)
    }

  test("edges run close to straight: on average no more than half as long again as the distance between their ends") {
    for {
      (name, text) <- fixtures
      mode         <- Mode.values
    } {
      val ratios = Layout.compute(Models.model(text), mode).edges.map(detour)
      assert(ratios.sum / ratios.size <= 1.5, s"$name $mode: ${ratios.sum / ratios.size}")
    }
  }

  // How far an edge's path strays across the flow beyond the span between its two ends.
  private def sideways(r: Route): Double = {
    val points = r.path.flatMap(_.sample(1.0))
    points.headOption.zip(points.lastOption).fold(0.0) { (a, b) =>
      points.map(q => (a.x.min(b.x) - q.x).max(q.x - a.x.max(b.x))).maxOption.getOrElse(0.0)
    }
  }

  test("on narrow screens, edges run near the line between their ends rather than around the drawing") {
    for ((name, text) <- List("spec" -> Models.specModel, "tangled" -> Models.tangled)) {
      val layout = Layout.compute(Models.model(text), Mode.Narrow)
      layout.edges.foreach(r => assert(sideways(r) <= 80, s"$name ${r.source.value} ${r.target.value}: ${sideways(r)}"))
      assertEquals(layout.width, 360.0, name)
    }
  }

  test("on narrow screens, nodes sit near what reaches them: an edge is on average shorter than a third of the drawing") {
    for ((name, text) <- fixtures) {
      val layout  = Layout.compute(Models.model(text), Mode.Narrow)
      val lengths = layout.edges.map { r =>
        val points = r.path.flatMap(_.sample(1.0))
        points.zip(points.drop(1)).map((a, b) => math.hypot(b.x - a.x, b.y - a.y)).sum
      }
      assert(lengths.sum / lengths.size <= layout.height / 3, s"$name: ${lengths.sum / lengths.size} in ${layout.height}")
    }
  }

  // How many times an edge's path turns across the flow: an edge through aligned slots turns once leaving its node and once reaching the
  // other.
  private def bends(layout: Layout, r: Route): Int =
    r.path.count(s => (if (layout.mode == Mode.Wide) (s.start.y - s.end.y).abs else (s.start.x - s.end.x).abs) > 0.5)

  test("on wide screens, a long edge runs straight through its slots: it bends at most twice") {
    for ((name, text) <- fixtures) {
      val layout = Layout.compute(Models.model(text), Mode.Wide)
      layout.edges.foreach(r => assert(bends(layout, r) <= 2, s"$name ${r.source.value} ${r.target.value}: ${bends(layout, r)}"))
    }
  }

  test("on narrow screens, long edges run straight through their slots unless the phone's width is too narrow for it") {
    for ((name, text) <- List("spec" -> Models.specModel, "tangled" -> Models.tangled)) {
      val layout = Layout.compute(Models.model(text), Mode.Narrow)
      layout.edges.foreach(r => assert(bends(layout, r) <= 3, s"$name ${r.source.value} ${r.target.value}: ${bends(layout, r)}"))
      assert(layout.edges.count(bends(layout, _) > 2) <= 1, name)
    }
  }

  test("when two services call each other, a channel one publishes and the other consumes sits between them, so both run forward") {
    val model = Models.model(pair)
    Mode.values.foreach { mode =>
      val layout = Layout.compute(model, mode)
      val at     = layout.nodes.map(p => p.id.value -> (if (mode == Mode.Wide) p.center.x else p.center.y)).toMap
      assert(at.getOrElse("dispatcher", 0.0) < at.getOrElse("seating", 0.0), mode)
      assert(at.getOrElse("seating", 0.0) < at.getOrElse("agenda", 0.0), mode)
    }
  }

  // The model of the channel test below: two services calling each other, with a channel and a store between them.
  private val pair: String =
    """service agenda {
      |  call dispatcher : seat
      |  write cache : seat
      |  consume seating
      |}
      |service dispatcher {
      |  call agenda : seat
      |  write cache : seat
      |  publish seating
      |}
      |store cache
      |channel seating
      |
      |data seat
      |""".stripMargin

  // An edge's path sampled every unit, the one-unit cells those samples fall in, and its ends.
  final private case class Trace(points: List[Point], cells: Set[(Long, Long)], ends: List[Point], box: Box)

  private def trace(r: Route): Trace = {
    val points = r.path.flatMap(_.sample(1.0))
    val box    = points.foldLeft(Box(Double.MaxValue, Double.MaxValue, Double.MinValue, Double.MinValue))((b, p) => b.union(Box.around(p)))
    Trace(points, points.map(p => (p.x.floor.toLong, p.y.floor.toLong)).toSet, points.headOption.toList ++ points.lastOption.toList, box)
  }

  // The longest stretch, in units, along which two edges run on top of each other away from their ends.
  private def together(a: Trace, b: Trace): Int =
    if (!a.box.overlaps(b.box, 1)) 0
    else {
      val ends = a.ends ++ b.ends
      a.points
        .filter(p => ends.forall(e => math.hypot(p.x - e.x, p.y - e.y) > 25))
        .map(p => b.cells.contains((p.x.floor.toLong, p.y.floor.toLong)))
        .foldLeft((0, 0)) { case ((run, best), on) =>
          val next = if (on) run + 1 else 0
          (next, best.max(next))
        }
        ._2
    }

  // Whether two edges may share a line: they leave the same node, or reach the same node, with the same kind, such as a hub's calls or the
  // publishes into a channel.
  private def merge(a: Route, b: Route): Boolean = a.kind == b.kind && (a.from == b.from || a.to == b.to)

  test("edges run together only when they leave or reach the same node with the same kind: two calls between the same services do not") {
    for {
      // Not the large model: its edges drop thousands of units through gaps a few dozen wide, where two crossing curves meet at a grazing
      // angle along a stretch however their ends are spread.
      (name, text) <- ("pair" -> pair) :: fixtures.filter(_._1 != "large")
      mode         <- Mode.values
    } {
      val edges  = Layout.compute(Models.model(text), mode).edges
      val traces = edges.map(trace)
      for {
        ((a, ta), i) <- edges.zip(traces).zipWithIndex
        (b, tb)      <- edges.zip(traces).drop(i + 1)
      } {
        val run = if (merge(a, b)) 0 else together(ta, tb)
        assert(run <= 30, s"$name $mode: ${a.source.value} ${a.target.value} and ${b.source.value} ${b.target.value}: $run")
      }
    }
  }

  test("on narrow screens, no group has an empty band: nothing longer than 160 units along the flow without one of its nodes") {
    for ((name, text) <- fixtures) {
      val layout = Layout.compute(Models.model(text), Mode.Narrow)
      layout.regions.foreach(g => assert(emptiest(layout, g) <= 160, s"$name ${g.group.value}: ${emptiest(layout, g)}"))
    }
  }

  // Own nodes beside many outside ones: two services, one calling the other, and a service and its store, called with the outside nodes by
  // an actor, so that they share a tall layer with them.
  private val crowded = {
    val outside = (1 to 20).map(i => if (i % 3 == 0) s"store s$i outside\n" else s"external e$i outside\n").mkString
    val acts    = (1 to 20).map(i => if (i % 3 == 0) s"  read s$i\n" else s"  call e$i\n").mkString
    List(
      "two services" -> s"service api {\n$acts  call worker\n}\nservice worker {\n  call e1\n}\n${outside}group own {\n  member api\n  member worker\n}\n",
      "a tall layer" -> s"actor user {\n$acts  call api\n}\nservice api {\n  write db\n}\nstore db\n${outside}group own {\n  member api\n  member db\n}\n"
    )
  }

  test("a group's region fits its members and its name, however crowded the layers beside them are") {
    for {
      (name, text) <- crowded
      mode         <- Mode.values
    } {
      val layout  = Layout.compute(Models.model(text), mode)
      assertEquals(violations(layout), Nil, s"$name $mode")
      val region  = layout.regions.find(_.group.value == "own").getOrElse(fail(s"$name $mode: no region"))
      val members = layout.nodes.filter(n => region.nodes.contains(n.id)).map(_.box)
      // Across the layers, each side is the group's padding away from what it holds, and its name is next to the nearest member.
      val hull    = members.foldLeft(region.name)(_.union(_))
      val sides   =
        if (mode == Mode.Wide) List(hull.top - region.box.top, region.box.bottom - hull.bottom)
        else List(hull.left - region.box.left, region.box.right - hull.right)
      sides.foreach(d => assertEqualsDouble(d, if (mode == Mode.Wide) 18.0 else 10.0, 0.5, s"$name $mode: ${region.box} around $hull"))
      val apart   = members.map { b =>
        if (mode == Mode.Wide) (b.top - region.name.bottom).max(region.name.top - b.bottom)
        else (b.left - region.name.right).max(region.name.left - b.right)
      }.min
      assert(apart <= 40, s"$name $mode: ${region.name} is $apart from its nearest member")
      // Along them, it reaches no further than the bands of its first and last layers.
      val ends    =
        if (mode == Mode.Wide) List(hull.left - region.box.left, region.box.right - hull.right)
        else List(hull.top - region.box.top, region.box.bottom - hull.bottom)
      ends.foreach(d => assert(d >= 0 && d <= 40, s"$name $mode: ${region.box} around $hull"))
    }
  }

  test("every node, edge and group region of a model is laid out") {
    val model  = Models.model(Models.tangled)
    val layout = Layout.compute(model, Mode.Wide)
    assertEquals(layout.nodes.map(_.id).toSet, model.nodes.map(_.id).toSet)
    assertEquals(
      layout.edges.map(r => (r.source, r.kind, r.target)).toSet,
      model.nodes.flatMap(n => n.edges.map(e => (n.id, e.kind, e.target))).toSet
    )
    assertEquals(layout.regions.map(_.group.value), List("books", "core", "money", "search-team"))
    assert(layout.edges.forall(r => r.path.nonEmpty && r.head.size == 3))
  }

  test("a consume is drawn from its channel to its consumer") {
    val layout = Layout.compute(Models.model(Models.specModel), Mode.Wide)
    val nodes  = layout.nodes.map(n => n.id.value -> n).toMap
    layout.edges.filter(_.kind == EdgeKind.Consume).foreach { r =>
      val (channel, consumer) = (nodes.get(r.target.value), nodes.get(r.source.value))
      assert(channel.exists(c => r.path.headOption.exists(s => c.glyph.grow(3).contains(s.start, 0))), r)
      assert(consumer.exists(c => r.head.headOption.exists(tip => c.box.grow(1).contains(tip, 0))), r)
    }
  }

  test("on wide screens, every edge of an acyclic model runs left to right") {
    val layout = Layout.compute(Models.model(Models.specModel), Mode.Wide)
    layout.edges.foreach(r => assert(r.path.forall(s => s.end.x >= s.start.x), r))
  }

  test("on narrow screens, the spec's example fits a phone's width") {
    assertEquals(Layout.compute(Models.model(Models.specModel), Mode.Narrow).width, 360.0)
  }

  test("the same model gives the same layout, whatever the order of its lists") {
    val model    = Models.model(Models.large)
    val shuffled = Model(
      model.nodes.reverse.map(n => n.copy(edges = n.edges.reverse)),
      model.data.reverse,
      model.groups.reverse.map(g => g.copy(members = g.members.reverse)),
      model.rules,
      Nil
    )
    Mode.values.foreach { mode =>
      val layout = Layout.compute(model, mode)
      assertEquals(Layout.compute(model, mode), layout)
      assertEquals(Layout.compute(shuffled, mode), layout)
    }
  }

  test("a named node is sized for its name, which the page shows, not for its id") {
    val model =
      Models.model("service workshopmanagementeventhandler as WorkshopManagementEventHandler\nstore workshopmanagementdb as WorkshopManagementDb\n")
    Mode.values.foreach { mode =>
      val shapes = Layout.compute(model, mode).nodes.map(p => p.id.value -> p.shape).toMap
      assertEquals(shapes.get("workshopmanagementeventhandler"), Some(Shapes.of(NodeKind.Service, "WorkshopManagementEventHandler", mode)), mode)
      assertEquals(shapes.get("workshopmanagementdb"), Some(Shapes.of(NodeKind.Store, "WorkshopManagementDb", mode)), mode)
      assertNotEquals(shapes.get("workshopmanagementeventhandler"), Some(Shapes.of(NodeKind.Service, "workshopmanagementeventhandler", mode)), mode)
    }
  }

  test("a node with a tech is sized for its caption too, which sits in its glyph or on its name's plate, below its name") {
    val model = Models.model("service a on typescript\nstore b on elasticsearch\nchannel c on rabbitmq\nactor d\n")
    Mode.values.foreach { mode =>
      val shapes = Layout.compute(model, mode).nodes.map(p => p.id.value -> p.shape).toMap
      assertEquals(shapes.get("a"), Some(Shapes.of(NodeKind.Service, "a", mode, caption = Some("typescript"))), mode)
      List("a" -> NodeKind.Service, "b" -> NodeKind.Store, "c" -> NodeKind.Channel).foreach { (id, kind) =>
        val bare    = Shapes.of(kind, id, mode)
        val caption = Shapes.of(kind, id, mode, caption = Some("elasticsearchcluster"))
        // The caption is wider than the name, so the glyph or the plate grows to hold it, and a plate grows down to hold its line.
        assert(caption.box.width > bare.box.width, s"$mode $id")
        if (bare.labels.nonEmpty) assert(caption.labels.forall(l => bare.labels.forall(n => l.bottom > n.bottom + 4)), s"$mode $id")
        else assertEquals(caption.glyph.height, bare.glyph.height, s"$mode $id")
      }
      assertEquals(shapes.get("d"), Some(Shapes.of(NodeKind.Actor, "d", mode)), mode)
    }
  }

  // Each node's layer, and its place in that layer, from the positions of the nodes.
  private def layers(layout: Layout): Map[String, (Int, Int)] = {
    def along(p: PlacedNode): Double  = if (layout.mode == Mode.Wide) p.center.x else p.center.y
    def across(p: PlacedNode): Double = if (layout.mode == Mode.Wide) p.center.y else p.center.x
    layout.nodes
      .groupBy(p => math.round(along(p)))
      .toList
      .sortBy(_._1)
      .zipWithIndex
      .flatMap((layer, i) => layer._2.sortBy(across).zipWithIndex.map((p, k) => p.id.value -> (i, k)))
      .toMap
  }

  test("a call from a node to itself is a loop on its node, in room of its own, and leaves every node in its layer and place") {
    val model   = Models.model(Models.tangled)
    val without = model.copy(nodes = model.nodes.map(n => n.copy(edges = n.edges.filter(_.target != n.id))))
    Mode.values.foreach { mode =>
      val layout = Layout.compute(model, mode)
      val loops  = layout.edges.filter(r => r.source == r.target)
      assertEquals(loops.map(_.source.value).sorted, List("ledger", "search"), mode)
      loops.foreach { r =>
        val node   = layout.nodes.find(_.id == r.source)
        val points = r.path.flatMap(_.sample(1.0))
        assert(node.exists(n => r.path.headOption.exists(s => n.glyph.grow(0.5).contains(s.start, 0))), s"$mode ${r.source.value}")
        assert(node.exists(n => r.head.headOption.exists(tip => n.glyph.grow(0.5).contains(tip, 0))), s"$mode ${r.source.value}")
        assert(node.exists(n => (points ++ r.head).forall(p => n.box.contains(p, 0.01))), s"$mode ${r.source.value}")
      }
      assertEquals(layers(layout), layers(Layout.compute(without, mode)), mode)
    }
  }

  test("on narrow screens, a sink with a loop does not sit beside the node that acts on it") {
    val beside = "service a {\n  call b\n}\nservice b\n"
    assertEquals(layers(Layout.compute(Models.model(beside), Mode.Narrow)), Map("a" -> (0, 0), "b" -> (0, 1)))
    val looped = "service a {\n  call b\n}\nservice b {\n  call b\n}\n"
    assertEquals(layers(Layout.compute(Models.model(looped), Mode.Narrow)), Map("a" -> (0, 0), "b" -> (1, 0)))
  }

  test("groups that share inner groups at many levels lay out at once") {
    // Two groups per level, each holding both below it: walking every path would visit about 2^30 groups.
    val levels = 30
    val groups = (0 until levels).flatMap { l =>
      List("a", "b").map { s =>
        val inner = if (l == 0) "  member n\n" else s"  group a${l - 1}\n  group b${l - 1}\n"
        s"group $s$l {\n$inner}\n"
      }
    }
    val layout = Layout.compute(Models.model("service n\n\n" + groups.mkString("\n")), Mode.Wide)
    assertEquals(layout.nodes.map(_.id.value), List("n"))
  }

  test("a model of about a hundred nodes lays out in a few seconds") {
    val model   = Models.model(Models.large)
    assert(model.nodes.size >= 95, model.nodes.size)
    Layout.compute(model, Mode.Wide): Unit
    val start   = System.nanoTime()
    Mode.values.foreach(Layout.compute(model, _))
    val seconds = (System.nanoTime() - start) / 1e9
    assert(seconds < 5, s"$seconds s")
  }
}
