package wiremap.cli.viewer

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import java.util.zip.{Deflater, DeflaterOutputStream}

import scala.util.Using

import wiremap.model.*

/**
  * Exports a model as a self-contained HTML page: the page template, the Geist fonts it uses and the model's data, with both layouts
  * computed here. The page loads nothing else. Given a base model, the page also shows what changed from it, on a layout of its own that
  * holds the head and what the head removed, so that nothing moves while the change plays, with edges changed in different ways on lines
  * of their own. The other tabs keep the head's layout.
  */
object Viewer {

  // The version of the page's data. A link carries it, and the hosted viewer opens only the links of its own version, so it changes with
  // any change to the data that a page of another version would read wrong.
  val Format: Int = 1

  // `folder` is the name of the repository root's directory, which names the boundary the Map draws around the repository's own nodes.
  def page(model: Model, evidence: Evidence, base: Option[Model] = None, folder: Option[String] = None): String =
    hosted.replace("/*__DATA__*/null", data(model, evidence, base, folder).render)

  // A link to the hosted viewer at `viewer` that carries the page's data, made by wiremap `version`, opening on the Change tab with a base
  // and on the Map without one.
  def link(viewer: String, version: String, model: Model, evidence: Evidence, base: Option[Model] = None, folder: Option[String] = None): String = {
    val payload = Json.obj(
      "wiremap" -> Json.str(version),
      "format"  -> Json.Num(Format),
      "page"    -> data(model, evidence, base, folder)
    )
    s"$viewer#${deflated(payload.render)}~${if (base.isDefined) "change" else "map"}"
  }

  // Raw deflate, which the browser's DecompressionStream reads as "deflate-raw", in base64url without padding.
  private def deflated(text: String): String = {
    val out = new ByteArrayOutputStream
    Using.resource(new Deflater(Deflater.BEST_COMPRESSION, true)) { deflater =>
      Using.resource(new DeflaterOutputStream(out, deflater))(_.write(text.getBytes(UTF_8)))
    }
    Base64.getUrlEncoder.withoutPadding.encodeToString(out.toByteArray)
  }

  // The head with what it removed put back: removed nodes with their edges, removed edges on the nodes they start from, and removed nodes
  // in the head's groups they belonged to. Removed groups are not drawn.
  private def union(head: Model, diff: ModelDiff): Model = {
    val gone    = diff.nodes.removed.map(_.id).toSet
    val extra   = diff.edges.removed.filterNot(e => gone(e.source)).groupMap(_.source)(_.edge)
    val joining = diff.members.removed.filter(m => gone(m.node)).groupMap(_.group)(_.node)
    head.copy(
      nodes = head.nodes.map(n => n.copy(edges = n.edges ++ extra.getOrElse(n.id, Nil))) ++ diff.nodes.removed,
      groups = head.groups.map(g => g.copy(members = g.members ++ joining.getOrElse(g.id, Nil).map(Member(_, Nil, 0))))
    )
  }

  // A model with no groups and an outside node has a boundary around its own nodes, actors aside, laid out as a group named `folder`, when
  // it has two or more of them: a box around one node says nothing.
  private def boundary(model: Model, folder: Option[String]): Option[Group] = {
    val own = model.nodes.filter(n => n.presence != Presence.Outside && n.kind != NodeKind.Actor).map(n => Member(n.id, Nil, 0))
    folder
      .filter(_ => model.groups.isEmpty && model.nodes.exists(_.presence == Presence.Outside) && own.size >= 2)
      .map(name => Group(GroupId(name), own, Nil, Nil, Nil, 0))
  }

  // The layout of `model`, with the region of its boundary, if it has one, apart from the regions of its groups.
  private def laidOut(model: Model, folder: Option[String], mode: Mode, apart: (NodeId, EdgeKind, NodeId) => Int): (Layout, Option[Region]) =
    boundary(model, folder).fold((Layout.compute(model, mode, apart), None)) { frame =>
      val layout       = Layout.compute(model.copy(groups = List(frame)), mode, apart)
      val (own, other) = layout.regions.partition(_.group == frame.id)
      (layout.copy(regions = other), own.headOption)
    }

  private def data(headModel: Model, evidence: Evidence, base: Option[Model], folder: Option[String]): Json = {
    val diff  = base.map(Wiremap.diff(_, headModel))
    val model = diff.fold(headModel)(union(headModel, _))

    // Each item the head adds, removes or changes, by key, with what the base had for a change.
    def marks[A, K](pick: ModelDiff => Changes[A], key: A => K)(was: A => Json): Map[K, Mark] =
      diff.fold(Map.empty[K, Mark]) { d =>
        val c       = pick(d)
        val changed = c.changed.map(x => key(x.head) -> Mark.Changed(was(x.base)))
        (c.added.map(key(_) -> Mark.Added) ++ c.removed.map(key(_) -> Mark.Removed) ++ changed).toMap
      }

    val edgeMarks = marks(_.edges, (e: EdgeOf) => (e.source, e.edge.kind, e.edge.target))(e => Json.Obj(edgeFields(e.edge)))
    // The head's layout under each mode's key, and with a base, the Change tab's under the key followed by `c`, where edges added, removed
    // and changed are in sets 1, 2 and 3, apart from the others and from each other.
    val laid      = Mode.values.toList.map(mode => mode.key -> laidOut(headModel, folder, mode, (_, _, _) => 0)) ++
      diff.toList.flatMap(_ =>
        Mode.values.toList.map(mode => s"${mode.key}c" -> laidOut(model, folder, mode, (s, k, t) => edgeMarks.get((s, k, t)).fold(0)(_.ordinal + 1)))
      )
    val layouts   = laid.map((key, l) => key -> l._1)
    val graph     = Graph(model)
    val known     = graph.nodes.map(_.id).toSet
    val anchors   = evidence.nodes.groupBy(_.id)
    val groupDocs = evidence.groups.groupBy(_.id)

    def proof(anchor: Anchor): Json = anchor.proof match {
      case Proof.At(path, snippet) => Json.obj("file" -> Json.str(path), "snippet" -> Json.str(snippet))
      case Proof.Known(text)       => Json.obj("known" -> Json.str(text))
    }

    // `ch` ("add", "del" or "mod"), and `was` for a change, only when there is a base.
    def mark[K](key: K, marks: Map[K, Mark]): List[(String, Json)] =
      if (diff.isEmpty) Nil
      else
        marks.get(key) match {
          case None                    => List("ch" -> Json.Null)
          case Some(Mark.Added)        => List("ch" -> Json.str("add"))
          case Some(Mark.Removed)      => List("ch" -> Json.str("del"))
          case Some(Mark.Changed(was)) => List("ch" -> Json.str("mod"), "was" -> was)
        }

    val nodeMarks  = marks(_.nodes, (n: Node) => n.id)(n => Json.Obj(nodeFields(n).drop(1)))
    val dataMarks  = marks(_.data, (d: DataEntry) => d.id)(d => Json.Obj(dataFields(d).drop(1)))
    val groupMarks = marks(_.groups, (g: Group) => g.id) { g =>
      Json.obj(
        "members" -> Json.arr(g.members.map(_.node).filter(known).map(_.value).distinct.sorted.map(Json.str)),
        "groups"  -> Json.arr(g.groups.map(_.group.value).distinct.sorted.map(Json.str))
      )
    }

    // One field per layout, under its key: the item as that layout draws it, or null where it doesn't.
    def drawn[A, K](items: Layout => List[A], key: A => K)(json: A => Json): K => List[(String, Json)] = {
      val byKey = layouts.map((name, l) => name -> items(l).map(a => key(a) -> a).toMap)
      k => byKey.map((name, m) => name -> m.get(k).fold(Json.Null)(json))
    }
    val nodeAt                                                                                         = drawn(_.nodes, _.id) { p =>
      Json.obj("x" -> Json.Num(p.center.x), "y" -> Json.Num(p.center.y), "hw" -> Json.Num(p.shape.halfWidth))
    }
    val routeAt                                                                                        = drawn(_.edges, r => (r.source, r.kind, r.target))(r => Json.obj("d" -> Json.str(path(r)), "head" -> Json.str(head(r))))
    def region(r: Region): Json                                                                        = Json.obj(
      "box"  -> Json.arr(List(r.box.left, r.box.top, r.box.width, r.box.height).map(Json.Num(_))),
      "name" -> Json.arr(List(r.name.left, r.name.top + Shapes.NameAscent).map(Json.Num(_)))
    )
    val regionAt                                                                                       = drawn(_.regions, _.group)(region)

    val nodes = graph.nodes.map { n =>
      Json.Obj(
        nodeFields(n) ++ List(
          "anchors"     -> Json.arr(anchors.getOrElse(n.id, Nil).flatMap(_.own).map(proof)),
          "techAnchors" -> Json.arr(anchors.getOrElse(n.id, Nil).flatMap(_.tech).filter(a => n.tech.contains(a.tech)).map(a => proof(a.anchor)))
        ) ++ nodeAt(n.id) ++ mark(n.id, nodeMarks)
      )
    }

    // Rules have no id, so the page lists them as the formatter writes them.
    def rules(rs: List[Rule]): Json = Json.arr(rs.map(r => Json.str(Wiremap.formatRule(r))))

    // The rules each of the head's edges breaks. What the head removed breaks none.
    val breaks = Wiremap.violations(headModel).groupMap(v => (v.source, v.edge.kind, v.edge.target))(_.rule)

    val links = graph.edges.map { l =>
      val source = graph.nodes(l.source).id
      val target = graph.nodes(l.target).id
      val key    = (source, l.kind, target)
      val proofs = anchors.getOrElse(source, Nil).flatMap(_.edges).filter(a => a.kind == l.kind && a.target == target).map(a => proof(a.anchor))
      Json.Obj(
        List(
          "id"   -> Json.str(s"${source.value} ${l.kind.keyword} ${target.value}"),
          "src"  -> Json.str(source.value),
          "kind" -> Json.str(l.kind.keyword),
          "tgt"  -> Json.str(target.value)
        ) ++ edgeFields(l.edge) ++ List(
          "anchors" -> Json.arr(proofs),
          "breaks"  -> rules(breaks.getOrElse(key, Nil))
        ) ++ routeAt(key) ++ mark(key, edgeMarks)
      )
    }

    val data = (model.data ++ diff.toList.flatMap(_.data.removed)).distinctBy(_.id).sortBy(_.id.value).map { d =>
      Json.Obj(dataFields(d) ++ mark(d.id, dataMarks))
    }

    val groups = (model.groups ++ diff.toList.flatMap(_.groups.removed)).distinctBy(_.id).sortBy(_.id.value).map { g =>
      val docs = groupDocs.getOrElse(g.id, Nil)
      Json.Obj(
        List(
          "id"            -> Json.str(g.id.value),
          "members"       -> Json.arr(g.members.map(_.node).filter(known).sortBy(_.value).map(m => Json.str(m.value))),
          "groups"        -> Json.arr(g.groups.map(_.group.value).sorted.map(Json.str)),
          "nodes"         -> Json.arr(
            (if (groupMarks.get(g.id).contains(Mark.Removed)) g.members.map(_.node).filter(known).distinct else graph.nodesOf(g.id).toList)
              .sortBy(_.value)
              .map(m => Json.str(m.value))
          ),
          "anchors"       -> Json.arr(docs.flatMap(_.own).map(proof)),
          // Pairs of a node and its anchors rather than an object keyed by node, since an id such as `constructor` or `__proto__` is not a
          // safe key in JavaScript.
          "memberAnchors" -> Json.arr(
            docs
              .flatMap(_.members)
              .groupBy(_.node)
              .toList
              .sortBy(_._1.value)
              .map((m, as) => Json.arr(List(Json.str(m.value), Json.arr(as.map(a => proof(a.anchor))))))
          )
        ) ++ regionAt(g.id) ++ mark(g.id, groupMarks)
      )
    }

    // Only when a layout draws one, so that the data of a model without it stays as it was.
    val frame = folder.filter(_ => laid.exists(_._2._2.isDefined)).toList.map { name =>
      "boundary" -> Json.Obj(("name" -> Json.str(name)) :: laid.map((key, l) => key -> l._2.fold(Json.Null)(region)))
    }

    val change = diff.toList.map { d =>
      "change" -> Json.obj("rules" -> Json.obj("added" -> rules(d.rules.added), "removed" -> rules(d.rules.removed)))
    }

    Json.Obj(
      List(
        "box"    -> Json.Obj(layouts.map((key, l) => key -> Json.arr(List(Json.Num(l.width), Json.Num(l.height))))),
        "nodes"  -> Json.arr(nodes),
        "edges"  -> Json.arr(links),
        "data"   -> Json.arr(data),
        "groups" -> Json.arr(groups)
      ) ++ frame ++ change
    )
  }

  // What the head did to an item. The Change tab's layout puts edges in sets by their ordinal.
  private enum Mark {
    case Added, Removed
    case Changed(was: Json)
  }

  private def presence(p: Presence): String = p match {
    case Presence.Built   => "built"
    case Presence.Outside => "outside"
    case Presence.Planned => "planned"
  }

  private def nodeFields(n: Node): List[(String, Json)] = List(
    "id"       -> Json.str(n.id.value),
    "kind"     -> Json.str(n.kind.keyword),
    "name"     -> n.name.fold(Json.Null)(Json.str),
    "tech"     -> n.tech.fold(Json.Null)(Json.str),
    "presence" -> Json.str(presence(n.presence))
  )

  private def dataFields(d: DataEntry): List[(String, Json)] = List(
    "id"        -> Json.str(d.id.value),
    "sensitive" -> d.sensitivity.fold(Json.Null)(s => Json.str(s.keyword)),
    "schema"    -> d.schema.fold(Json.Null)(s => Json.str(s.path + s.name.fold("")("#" + _))),
    "from"      -> Json.arr(d.from.map(f => Json.str(f.value)))
  )

  private def edgeFields(e: Edge): List[(String, Json)] =
    List("planned" -> Json.Bool(e.planned), "via" -> e.via.fold(Json.Null)(Json.str), "data" -> Json.arr(e.data.map(d => Json.str(d.value))))

  private def point(p: Point): String = s"${Json.number(p.x)},${Json.number(p.y)}"

  private def path(route: Route): String = {
    val parts = route.path.zipWithIndex.map { (s, i) =>
      val move = if (i == 0) s"M${point(s.start)} " else ""
      s match {
        case Segment.Line(_, to)          => s"${move}L${point(to)}"
        case Segment.Curve(_, c1, c2, to) => s"${move}C${point(c1)} ${point(c2)} ${point(to)}"
      }
    }
    parts.mkString(" ")
  }

  private def head(route: Route): String = route.head.map(point).mkString("M", " L", " Z")

  private def resource(name: String): Array[Byte] =
    Option(getClass.getResourceAsStream(s"/wiremap/viewer/$name"))
      .map(in => Using.resource(in)(_.readAllBytes()))
      .getOrElse(throw new IllegalStateException(s"the viewer's resource $name is missing from the build"))

  // Read once; a native image built with --initialize-at-build-time keeps them in its heap.
  private val template: String = new String(resource("page.html"), UTF_8)

  // The Latin subsets of Geist and Geist Mono, under the SIL Open Font License (OFL.txt next to them).
  private val fonts: String = List("Geist" -> "geist-latin.woff2", "Geist Mono" -> "geist-mono-latin.woff2")
    .map { (family, file) =>
      val data = Base64.getEncoder.encodeToString(resource(file))
      s"""@font-face { font-family: "$family"; src: url(data:font/woff2;base64,$data) format("woff2"); font-weight: 100 900; font-display: block; }"""
    }
    .mkString("\n")

  // The viewer the docs site hosts, which reads its data from a link's fragment: the template with its fonts and data format, before its
  // data.
  private[viewer] val hosted: String = template.replace("/*__FONTS__*/", fonts).replace("/*__FORMAT__*/0", Format.toString)
}
