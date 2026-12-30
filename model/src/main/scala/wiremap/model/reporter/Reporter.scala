package wiremap.model
package reporter

import wiremap.model.formatter.Formatter

private[model] object Reporter {

  def apply(base: Model, head: Model): String = {
    val lines  = List(nodes, groups, rules).flatMap(entries => changes(entries(base), entries(head)))
    val change = if (lines.isEmpty) "No architecture change." else lines.mkString("```diff\n", "\n", "\n```")
    s"### Architecture change\n\n$change\n"
  }

  /**
    * A line for a node, edge, group, member or rule, under a key that a changed line keeps, with the entries that come after it.
    */
  final private case class Entry(key: String, line: String, items: List[Entry] = Nil)

  private def nodes(model: Model): List[Entry] = model.nodes.map { n =>
    Entry(n.id.value, Formatter.nodeLine(n), n.edges.map(e => Entry(Formatter.edge(n.id, e), s"${n.id.value} ${Formatter.edgeLine(e)}")))
  }

  private def groups(model: Model): List[Entry] = model.groups.map { g =>
    val line  = Formatter.groupLine(g.id)
    val items = g.members.map(m => Formatter.memberLine(m.node)) ++ g.groups.map(i => Formatter.groupLine(i.group))
    Entry(line, line, items.map(i => Entry(i, s"$line $i")))
  }

  private def rules(model: Model): List[Entry] = model.rules.map(Formatter.rule).map(r => Entry(r, r))

  // The lines of the entries that the head removes, then of the others in its order. As in the model diff, the first of several entries
  // with one key is the one compared.
  private def changes(base: List[Entry], head: List[Entry]): List[String] = {
    val before = base.reverse.map(e => e.key -> e).toMap
    val after  = head.reverse.map(e => e.key -> e).toMap
    (base.map(_.key).filterNot(after.contains) ++ head.map(_.key)).distinct.flatMap { key =>
      val (was, is) = (before.get(key), after.get(key))
      val lines     = if (was.map(_.line) == is.map(_.line)) Nil else was.map(e => s"- ${e.line}").toList ++ is.map(e => s"+ ${e.line}")
      lines ++ changes(was.fold(Nil)(_.items), is.fold(Nil)(_.items))
    }
  }
}
