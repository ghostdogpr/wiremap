package wiremap.model
package validator

import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.nio.file.{Files, LinkOption, Path}

import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Using

// Each file is read at most once, however many anchors point to it.
final private[model] class Repository(start: Path) {

  // Only the segments below the root must not be symbolic links, so the root's own are resolved.
  private val root = scala.util.Try(start.toRealPath()).getOrElse(start)

  private val listings = mutable.Map.empty[Path, Option[Set[String]]]
  private val contents = mutable.Map.empty[String, Either[String, String]]

  def contains(path: String, text: String): Either[String, Boolean] =
    content(path).map(_.contains(new String(text.getBytes(UTF_8), ISO_8859_1)))

  // One char per byte, so that a search for a snippet's UTF-8 bytes is a plain string search.
  private def content(path: String): Either[String, String] =
    contents.getOrElseUpdate(path, segments(path).flatMap(read(path, _)))

  private def segments(path: String): Either[String, List[String]] = {
    val segments = path.split("/", -1).toList
    if (path.startsWith("/")) Left(s"`$path` is not relative to the repository root")
    else if (path.contains('\\')) Left(s"`$path` must use / as its separator")
    else if (segments.exists(s => s.isEmpty || s == "." || s == "..")) Left(s"`$path` has an empty, . or .. segment")
    else if (segments.headOption.contains("wiremap")) Left(s"`$path` is inside wiremap/")
    else Right(segments)
  }

  private def read(path: String, segments: List[String]): Either[String, String] = {
    def walk(dir: Path, rest: List[String]): Either[String, Path] = rest match {
      case Nil          => Right(dir)
      case head :: tail =>
        if (!listing(dir).exists(_.contains(head))) Left(s"`$path` does not exist")
        else {
          val next = dir.resolve(head)
          if (Files.isSymbolicLink(next)) Left(s"`$path` goes through a symbolic link")
          else walk(next, tail)
        }
    }
    walk(root, segments).flatMap { file =>
      if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Left(s"`$path` is not a regular file")
      else scala.util.Try(Files.readAllBytes(file)).toEither.left.map(_ => s"`$path` can't be read").map(new String(_, ISO_8859_1))
    }
  }

  private def listing(dir: Path): Option[Set[String]] =
    listings.getOrElseUpdate(
      dir,
      if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) None
      else Using(Files.list(dir))(_.iterator().asScala.map(_.getFileName.toString).toSet).toOption
    )
}
