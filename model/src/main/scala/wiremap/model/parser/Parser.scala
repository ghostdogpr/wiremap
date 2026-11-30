package wiremap.model
package parser

import fastparse.*
import fastparse.NoWhitespace.*

// The grammar of one line, after the lexer has removed its indentation and trailing spaces.
private[model] object Parser {

  type Line = Lexer.Line.Content

  // A top-level line: a finished element, or the block it opens.
  type Top[E] = Either[E, Lexer.Block[E]]

  type ModelElement    = Node | DataEntry | Group | Rule
  type EvidenceElement = NodeEvidence | GroupEvidence

  // A line of a node's evidence block.
  private type NodeAnchor = Anchor | TechAnchor | EdgeAnchor

  def modelTop(line: Line): Either[String, Top[ModelElement]]       = run(line, modelTopLine(line)(using _))
  def evidenceTop(line: Line): Either[String, Top[EvidenceElement]] = run(line, evidenceTopLine(line)(using _))

  private def edge(line: Line): Either[String, Edge]                                = run(line, edgeLine(line)(using _))
  private def groupItem(line: Line): Either[String, Either[Member, InnerGroup]]     = run(line, groupItemLine(line)(using _))
  private def nodeAnchor(line: Line): Either[String, NodeAnchor]                    = run(line, nodeAnchorLine(line)(using _))
  private def groupAnchor(line: Line): Either[String, Either[Anchor, MemberAnchor]] = run(line, groupAnchorLine(line)(using _))

  private def opening[I, E](opens: Option[?], item: Line => Either[String, I])(build: (List[I], List[String]) => E): Top[E] =
    if (opens.isDefined) Right(Lexer.block(item)(build)) else Left(build(Nil, Nil))

  private def run[T](line: Line, parser: P[?] => P[T]): Either[String, T] =
    parse(line.text, parser) match {
      case Parsed.Success(value, _) => Right(value)
      case failure: Parsed.Failure  =>
        val found    = if (failure.index >= line.text.length) "the end of the line" else s"`${line.text.drop(failure.index)}`"
        val expected = failure.trace().terminals.value.map(_()).distinct.sorted.mkString(" or ")
        Left(s"column ${failure.index + line.indent + 1}: expected $expected, found $found")
    }

  private def isTokenChar(c: Char): Boolean = c != ' ' && c != ',' && c != ':' && c != '{'

  private def sp[$: P]: P[Unit]    = P(CharsWhileIn(" ", 1)).opaque("a space")
  private def end[$: P]: P[Unit]   = P(End).opaque("the end of the line")
  private def comma[$: P]: P[Unit] = P(CharsWhileIn(" ", 0) ~ "," ~ CharsWhileIn(" ", 0))
  private def colon[$: P]: P[Unit] = P(CharsWhileIn(" ", 0) ~ ":" ~ CharsWhileIn(" ", 0))
  private def open[$: P]: P[Unit]  = P(CharsWhileIn(" ", 0) ~ "{").opaque("`{`")

  private def word[$: P](keyword: String): P[Unit] = P(keyword ~ !CharPred(isTokenChar)).opaque(s"`$keyword`")
  private def token[$: P]: P[String]               = P(CharsWhile(isTokenChar).!)

  private def hasIdShape(s: String): Boolean = {
    val points = s.codePoints().toArray
    points.headOption.exists(c => Character.isLetter(c) || Character.isDigit(c) || c == '_') &&
      points.forall(c => Character.isLetter(c) || Character.isDigit(c) || "._-/@+~%".indexOf(c) >= 0)
  }

  // A via id may be `any` or `group`, since no rule selector can stand in its place.
  private def isNodeId(s: String): Boolean = hasIdShape(s) && s != "any" && s != "group"

  private def isDataId(s: String): Boolean =
    s != "any" && s.split("-", -1).forall(w => w.nonEmpty && w.forall(c => (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')))

  private def nodeId[$: P]: P[NodeId]   = P(token.filter(isNodeId).map(NodeId(_))).opaque("a node id")
  private def groupId[$: P]: P[GroupId] = P(token.filter(isNodeId).map(GroupId(_))).opaque("a group id")
  private def viaId[$: P]: P[String]    = P(token.filter(hasIdShape)).opaque("a via id")
  private def dataId[$: P]: P[DataId]   = P(token.filter(isDataId).map(DataId(_))).opaque("a data id")

  // Any token: the validator checks a name's shape and spelling, and a tech's shape, which the parser can't explain.
  private def name[$: P]: P[String] = P(token).opaque("a name")
  private def tech[$: P]: P[String] = P(token).opaque("a tech")

  private def keywordOf[$: P, A](values: Array[A], keyword: A => String, label: String): P[A] =
    P(token.flatMapX { t =>
      values.find(v => keyword(v) == t) match {
        case Some(value) => Pass(value)
        case None        => Fail
      }
    }).opaque(label)

  private def nodeKind[$: P]: P[NodeKind]    = keywordOf(NodeKind.values, _.keyword, "a node kind")
  private def edgeKind[$: P]: P[EdgeKind]    = keywordOf(EdgeKind.values, _.keyword, "an edge kind")
  private def level[$: P]: P[Sensitivity]    = keywordOf(Sensitivity.values, _.keyword, "secret, payment or pii")
  private def dataIds[$: P]: P[List[DataId]] = P(dataId.rep(1, sep = comma)).map(_.toList)

  private def schemaRef[$: P]: P[Schema] =
    P(CharsWhile(c => c != ' ' && c != ',').!).flatMapX { ref =>
      ref.lastIndexOf('#') match {
        case -1                       => Pass(Schema(ref, None))
        case i if i == ref.length - 1 => Fail.opaque("a type name after `#`")
        case i                        => Pass(Schema(ref.take(i), Some(ref.drop(i + 1))))
      }
    }

  private def nodeHead[$: P](line: Line): P[Top[ModelElement]] =
    P(
      nodeKind ~/ sp ~ nodeId ~ (sp ~ word("as") ~/ sp ~ name).? ~ (sp ~ word("on") ~/ sp ~ tech).? ~
        (sp ~ (word("outside").map(_ => Presence.Outside) | word("planned").map(_ => Presence.Planned))).? ~ open.!.? ~ end
    ).map { (kind, id, name, tech, presence, opens) =>
      opening(opens, edge)(Node(kind, id, name, tech, presence.getOrElse(Presence.Built), _, line.comments, _, line.number))
    }

  private def groupHead[$: P](line: Line): P[Top[ModelElement]] =
    P(word("group") ~/ sp ~ groupId ~ open.!.? ~ end).map { (id, opens) =>
      opening(opens, groupItem) { (items, closing) =>
        val (members, inner) = items.partitionMap(identity)
        Group(id, members, inner, line.comments, closing, line.number)
      }
    }

  private def dataLine[$: P](line: Line): P[Top[ModelElement]] =
    P(
      word("data") ~/ sp ~ dataId ~ (sp ~ word("schema") ~/ sp ~ schemaRef).? ~ (sp ~ word("sensitive") ~/ sp ~ level).? ~
        (sp ~ word("from") ~/ sp ~ dataIds).? ~ end
    ).map((id, schema, level, from) => Left(DataEntry(id, schema, level, from.getOrElse(Nil), line.comments, line.number)))

  private def selector[$: P]: P[NodeSelector] =
    P(
      (word("any") ~/ sp ~ nodeKind ~ (sp ~ word("on") ~/ sp ~ tech).?).map(NodeSelector.OfKind(_, _)) |
        (word("group") ~/ sp ~ groupId).map(NodeSelector.InGroup(_)) |
        nodeId.map(NodeSelector.Id(_))
    )

  private def selectors[$: P]: P[::[NodeSelector]] =
    P(selector ~ (comma ~ selector).rep).map((first, rest) => ::(first, rest.toList))

  private def dataSelector[$: P]: P[DataSelector] =
    P((word("any") ~/ sp ~ level).map(DataSelector.OfLevel(_)) | dataId.map(DataSelector.Id(_)))

  private def dataSelectors[$: P]: P[::[DataSelector]] =
    P(dataSelector ~ (comma ~ dataSelector).rep).map((first, rest) => ::(first, rest.toList))

  private def kinds[$: P]: P[RuleKinds] =
    P(
      word("edge").map(_ => RuleKinds.AnyEdge) |
        (edgeKind ~ (comma ~ edgeKind).rep).map((first, rest) => RuleKinds.Only(::(first, rest.toList)))
    )

  private def exception[$: P]: P[RuleException] =
    P(
      (word("from") ~/ sp ~ selectors ~ (sp ~ word("to") ~/ sp ~ selectors).?).map((from, to) => RuleException.From(from, to)) |
        (word("to") ~/ sp ~ selectors).map(RuleException.To(_))
    )

  private def ruleLine[$: P](line: Line): P[Top[ModelElement]] =
    P(
      word("rule") ~/ sp ~ word("no") ~ sp ~ kinds ~ (sp ~ word("from") ~/ sp ~ selectors).? ~ (sp ~ word("to") ~/ sp ~ selectors).? ~
        (sp ~ word("carrying") ~/ sp ~ dataSelectors).? ~ (sp ~ word("except") ~/ sp ~ exception).rep ~ end
    ).map { (kinds, from, to, carrying, exceptions) =>
      Left(Rule(kinds, from, to, carrying, exceptions.toList, line.comments, line.number))
    }

  private def modelTopLine[$: P](line: Line): P[Top[ModelElement]] = P(nodeHead(line) | groupHead(line) | dataLine(line) | ruleLine(line))

  private def edgeLine[$: P](line: Line): P[Edge] =
    P(
      edgeKind ~/ sp ~ nodeId ~ (sp ~ word("planned")).!.? ~ (sp ~ word("via") ~/ sp ~ viaId).? ~ (colon ~/ dataIds).? ~ end
    ).map((kind, target, planned, via, data) => Edge(kind, target, planned.isDefined, via, data.getOrElse(Nil), line.comments, line.number))

  private def groupItemLine[$: P](line: Line): P[Either[Member, InnerGroup]] =
    P(
      ((word("member") ~/ sp ~ nodeId).map(node => Left(Member(node, line.comments, line.number))) |
        (word("group") ~/ sp ~ groupId).map(group => Right(InnerGroup(group, line.comments, line.number)))) ~ end
    )

  private def evidenceTopLine[$: P](line: Line): P[Top[EvidenceElement]] =
    P(
      ((nodeKind ~/ sp ~ nodeId).map { (kind, id) =>
        Lexer.block(nodeAnchor) { (items, closing) =>
          val own   = items.collect { case a: Anchor => a }
          val tech  = items.collect { case a: TechAnchor => a }
          val edges = items.collect { case a: EdgeAnchor => a }
          NodeEvidence(kind, id, own, tech, edges, line.comments, closing, line.number)
        }
      } | (word("group") ~/ sp ~ groupId).map { id =>
        Lexer.block(groupAnchor) { (items, closing) =>
          val (own, members) = items.partitionMap(identity)
          GroupEvidence(id, own, members, line.comments, closing, line.number)
        }
      }) ~ open ~ end
    ).map(Right(_))

  private def separator[$: P]: P[Unit] = P(CharsWhileIn(" ", 1) ~ "|" ~ CharsWhileIn(" ", 1)).opaque("` | `")

  private def proof[$: P]: P[Proof] =
    P(
      (word("at") ~/ sp ~ (!separator ~ AnyChar).rep(1).!.opaque("a path") ~ separator ~ AnyChar.rep(1).!.opaque("a snippet")).map(Proof.At(_, _)) |
        (word("known") ~/ sp ~ "|" ~ (sp ~ AnyChar.rep(1).!).opaque("a text")).map(Proof.Known(_))
    ) ~ end

  private def anchor[$: P](line: Line): P[Anchor] = proof.map(Anchor(_, line.comments, line.number))

  private def nodeAnchorLine[$: P](line: Line): P[NodeAnchor] =
    P(
      anchor(line) |
        (word("on") ~/ sp ~ tech ~ sp ~ anchor(line)).map(TechAnchor(_, _)) |
        (edgeKind ~/ sp ~ nodeId ~ sp ~ anchor(line)).map((kind, target, a) => EdgeAnchor(kind, target, a))
    )

  private def groupAnchorLine[$: P](line: Line): P[Either[Anchor, MemberAnchor]] =
    P(anchor(line).map(Left(_)) | (word("member") ~/ sp ~ nodeId ~ sp ~ anchor(line)).map((node, a) => Right(MemberAnchor(node, a))))
}
