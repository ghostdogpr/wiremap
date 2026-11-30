package wiremap.model
package parser

import scala.collection.mutable.ListBuffer

private[model] object Lexer {

  enum Line {

    // A line that is neither blank, a comment nor a closing brace, without its indentation and trailing spaces.
    case Content(number: Int, indent: Int, text: String, comments: List[String])
    case Close(number: Int, comments: List[String])
  }

  final private case class Lexed(lines: List[Line], trailingComments: List[String], problems: List[Problem])

  // A block being read: `add` reads its next line and says why it is wrong, if it is; `close` builds it from the comments before its
  // closing brace.
  final case class Block[+E](add: Line.Content => Option[String], close: List[String] => E)

  def block[I, E](item: Line.Content => Either[String, I])(build: (List[I], List[String]) => E): Block[E] = {
    val items = ListBuffer.empty[I]
    Block(line => item(line).map(items += _).left.toOption, build(items.toList, _))
  }

  // `top` parses a top-level line into an element, or into the block it opens.
  def parse[E](
    file: String,
    text: String,
    top: Line.Content => Either[String, Either[E, Block[E]]]
  ): Either[List[Problem], (List[E], List[String])] = {
    val lexed              = lex(file, text)
    val (problems, blocks) = elements(file, lexed.lines, top)
    val all                = lexed.problems ++ problems
    if (all.nonEmpty) Left(all) else Right((blocks, lexed.trailingComments))
  }

  private def lex(file: String, text: String): Lexed = {
    val problems = ListBuffer.empty[Problem]
    val lines    = ListBuffer.empty[Line]
    var comments = List.empty[String] // newest first
    val body     =
      if (text.startsWith("\uFEFF")) {
        problems += Problem(file, Some(1), "the file starts with a byte order mark")
        text.drop(1)
      } else text
    val raw      = body.split("\n", -1).toList
    val complete = if (body.endsWith("\n")) raw.dropRight(1) else raw
    val ended    = raw.length - 1
    complete.zipWithIndex.foreach { (rawLine, index) =>
      val number = index + 1
      val line   = if (index < ended) rawLine.stripSuffix("\r") else rawLine
      if (line.contains('\r')) problems += Problem(file, Some(number), "a CR is not followed by LF")
      else if (line.contains('\t')) problems += Problem(file, Some(number), "the line contains a TAB")
      else {
        val trimmed = line.reverse.dropWhile(_ == ' ').reverse
        val text    = trimmed.dropWhile(_ == ' ')
        if (text.isEmpty) ()
        else if (text.startsWith("#")) comments = text.drop(1) :: comments
        else {
          lines += (if (text == "}") Line.Close(number, comments.reverse)
                    else Line.Content(number, trimmed.length - text.length, text, comments.reverse))
          comments = Nil
        }
      }
    }
    Lexed(lines.toList, comments.reverse, problems.toList)
  }

  private def elements[E](file: String, lines: List[Line], top: Line.Content => Either[String, Either[E, Block[E]]]): (List[Problem], List[E]) = {
    val problems                                                  = ListBuffer.empty[Problem]
    val out                                                       = ListBuffer.empty[E]
    var open: Option[(Block[E], Int)]                             = None
    var skipping                                                  = false
    def problem(line: Int, message: String): Unit                 = problems += Problem(file, Some(line), message)
    def closeOpen(closing: List[String], unclosed: Boolean): Unit = {
      open.foreach { (block, line) =>
        if (unclosed) problem(line, "the block opened on this line is not closed")
        out += block.close(closing)
      }
      open = None
    }

    lines.foreach {
      case Line.Close(number, comments)                            =>
        if (open.isDefined) closeOpen(comments, unclosed = false)
        else if (skipping) skipping = false
        else problem(number, "`}` closes no block")
      case line @ Line.Content(number, indent, _, _) if indent > 0 =>
        open match {
          case Some((block, _)) => block.add(line).foreach(problem(number, _))
          case None             => if (!skipping) problem(number, "an indented line outside a block")
        }
      case line @ Line.Content(number, _, text, _)                 =>
        closeOpen(Nil, unclosed = true)
        skipping = false
        top(line) match {
          case Left(message)        =>
            problem(number, message)
            skipping = text.endsWith("{")
          case Right(Left(element)) => out += element
          case Right(Right(block))  => open = Some((block, number))
        }
    }
    closeOpen(Nil, unclosed = true)
    (problems.toList, out.toList)
  }
}
