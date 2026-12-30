package wiremap.model

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

import wiremap.model.differ.Differ
import wiremap.model.formatter.Formatter
import wiremap.model.parser.{Lexer, Parser}
import wiremap.model.reporter.Reporter
import wiremap.model.validator.{Repository, Rules, Validator}

/**
  * Parses, formats, validates and compares models, as `skills/wiremap/format.md` describes them.
  */
object Wiremap {

  val ModelFile: String = "wiremap/model.txt"

  val EvidenceFile: String = "wiremap/evidence.txt"

  def parseModel(text: String): Either[List[Problem], Model] =
    Lexer.parse(ModelFile, text, Parser.modelTop).map { (elements, trailing) =>
      val nodes  = List.newBuilder[Node]
      val groups = List.newBuilder[Group]
      val rules  = List.newBuilder[Rule]
      elements.foreach {
        case n: Node  => nodes += n
        case g: Group => groups += g
        case r: Rule  => rules += r
      }
      Model(nodes.result(), groups.result(), rules.result(), trailing)
    }

  def parseEvidence(text: String): Either[List[Problem], Evidence] =
    Lexer.parse(EvidenceFile, text, Parser.evidenceTop).map { (elements, trailing) =>
      val (nodes, groups) = elements.partitionMap {
        case n: NodeEvidence  => Left(n)
        case g: GroupEvidence => Right(g)
      }
      Evidence(nodes, groups, trailing)
    }

  def formatModel(model: Model): String = Formatter.model(model)

  def formatEvidence(evidence: Evidence): String = Formatter.evidence(evidence)

  def formatRule(rule: Rule): String = Formatter.rule(rule)

  def diff(base: Model, head: Model): ModelDiff = Differ(base, head)

  def report(base: Model, head: Model): String = Reporter(base, head)

  // The edges that break the model's rules, found from the model alone, as `validate` reports them, without the evidence or the repository.
  def violations(model: Model): List[Violation] = Rules(model).violations

  // Reads and parses both files of the repository at `root`, without validating them.
  def load(root: Path): Either[List[Problem], (Model, Evidence)] = {
    val model    = loadModel(root)
    val evidence = read(EvidenceFile, bytes(root, EvidenceFile)).flatMap(parseEvidence)
    model.flatMap(m => evidence.map((m, _))).left.map(_ => model.left.getOrElse(Nil) ++ evidence.left.getOrElse(Nil))
  }

  def loadModel(root: Path): Either[List[Problem], Model] = loadModel(bytes(root, ModelFile))

  // Parses the model file, without validating it, from its bytes, or gives the problem that it can't be read for this reason.
  def loadModel(content: Either[String, Array[Byte]]): Either[List[Problem], Model] = read(ModelFile, content).flatMap(parseModel)

  // When either file doesn't parse, only its syntax problems are listed, plus whether the other file is in canonical form.
  def validate(root: Path): List[Problem] = {
    val modelText    = read(ModelFile, bytes(root, ModelFile))
    val evidenceText = read(EvidenceFile, bytes(root, EvidenceFile))
    val model        = modelText.flatMap(parseModel)
    val evidence     = evidenceText.flatMap(parseEvidence)
    val syntax       = model.left.getOrElse(Nil) ++ evidence.left.getOrElse(Nil)
    val layout       = modelText.toOption.zip(model.toOption).toList.flatMap((t, m) => canonical(ModelFile, t, formatModel(m))) ++
      evidenceText.toOption.zip(evidence.toOption).toList.flatMap((t, e) => canonical(EvidenceFile, t, formatEvidence(e)))
    val semantics    = model.toOption.zip(evidence.toOption).toList.flatMap((m, e) => Validator(m, e, Repository(root)).problems)
    val found        = syntax ++ layout ++ semantics
    found.sortBy(p => (p.file != ModelFile, p.line.getOrElse(0)))
  }

  private def read(file: String, content: Either[String, Array[Byte]]): Either[List[Problem], String] =
    content.left.map(message => List(Problem(file, None, message))).flatMap { bytes =>
      val decoder = UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
      val in      = ByteBuffer.wrap(bytes)
      val out     = CharBuffer.allocate(bytes.length)
      if (decoder.decode(in, out, true).isError) {
        val line = bytes.take(in.position()).count(_ == '\n') + 1
        Left(List(Problem(file, Some(line), "the line is not valid UTF-8")))
      } else {
        decoder.flush(out): Unit
        Right(out.flip().toString)
      }
    }

  private def bytes(root: Path, file: String): Either[String, Array[Byte]] = {
    val path = root.resolve(file)
    if (Files.isSymbolicLink(path.getParent)) Left("`wiremap/` is a symbolic link")
    else if (Files.isSymbolicLink(path)) Left("the file is a symbolic link")
    else if (!Files.isRegularFile(path) || !exactCase(root, file)) Left("the file does not exist")
    else Try(Files.readAllBytes(path)).toEither.left.map(_ => "the file can't be read")
  }

  // A case-insensitive file system would let `Wiremap/` stand in for `wiremap/`. A directory that can't be listed is given the benefit of
  // the doubt, since the file was found in it.
  private def exactCase(root: Path, file: String): Boolean =
    file
      .split("/")
      .foldLeft(Option(root)) { (dir, name) =>
        dir.filter(d => Using(Files.list(d))(_.iterator().asScala.exists(_.getFileName.toString == name)).getOrElse(true)).map(_.resolve(name))
      }
      .isDefined

  private def canonical(file: String, text: String, formatted: String): List[Problem] =
    if (text == formatted) Nil
    else {
      val actual   = text.split("(?<=\n)", -1).toList
      val expected = formatted.split("(?<=\n)", -1).toList
      val index    = actual.zipAll(expected, "", "").indexWhere(_ != _)
      val message  = expected.lift(index).filter(_.nonEmpty) match {
        case None                                                                                                     => "expected the end of the file"
        case Some(line) if actual.lift(index).exists(_.stripSuffix("\n").stripSuffix("\r") == line.stripSuffix("\n")) =>
          "expected the line to end with LF"
        case Some(line)                                                                                               => s"expected `${line.stripSuffix("\n")}`"
      }
      List(Problem(file, Some(index + 1), s"not in canonical form (wiremap fmt fixes it): $message"))
    }
}

/**
  * A violation of the format, in a file relative to the repository root and on a line when there is one.
  */
final case class Problem(file: String, line: Option[Int], message: String) {

  def render: String = line match {
    case Some(n) => s"$file:$n: $message"
    case None    => s"$file: $message"
  }
}

/**
  * An edge that breaks a rule of its model.
  */
final case class Violation(rule: Rule, source: NodeId, edge: Edge)
