package wiremap.cli.viewer

import wiremap.model.NodeKind

/**
  * The layout of the page: wide for desktops, where the map flows left to right, or narrow for phones, where it flows top to bottom.
  */
enum Mode(val key: String) {
  case Wide   extends Mode("h")
  case Narrow extends Mode("v")
}

/**
  * How a node is drawn, relative to its centre: its glyph, the plates behind the labels drawn outside the glyph, where edges leave
  * and arrive, and the half width of a glyph that grows with its label.
  */
final case class Shape(glyph: Box, labels: List[Box], in: Point, out: Point, halfWidth: Double) {

  def box: Box = labels.foldLeft(glyph)(_.union(_)).union(Box.around(in)).union(Box.around(out))
}

/**
  * The node shapes of the page template, which must draw them with the same sizes.
  */
object Shapes {

  // The offset of a group name's baseline from the top of its box, and the box's height.
  val NameAscent: Double = 10
  val NameHeight: Double = 13

  def nameWidth(name: String): Double = Text.mono(name, 10, 0.04) + 2

  def of(kind: NodeKind, label: String, mode: Mode): Shape = mode match {
    case Mode.Wide   => wide(kind, label)
    case Mode.Narrow => narrow(kind, label)
  }

  // Wide: service and external labels sit inside the glyph, which grows to fit them; actor and channel labels sit below.
  private def wide(kind: NodeKind, label: String): Shape = kind match {
    case NodeKind.Service  =>
      val hw = 68.0.max(((31 + Text.sans(label, 12.5) + 12) / 2).ceil)
      Shape(Box(-hw, -19, hw, 19), Nil, Point(-hw, 0), Point(hw, 0), hw)
    case NodeKind.External =>
      val hw = 68.0.max(((31 + Text.sans(label, 12.5) + 16) / 2).ceil)
      Shape(Box(-hw, -19, hw, 19), Nil, Point(-hw, 0), Point(hw, 0), hw)
    case NodeKind.Store    =>
      val hw = 60.0.max((Text.sans(label, 12.5) / 2 + 16).ceil)
      Shape(Box(-hw, -22, hw, 22), Nil, Point(-hw, 0), Point(hw, 0), hw)
    case NodeKind.Actor    =>
      Shape(Box(-22, -22, 22, 22), List(plate(Text.sans(label, 12.5), 0, 40, 12.5)), Point(-22, 0), Point(22, 0), 22)
    case NodeKind.Channel  =>
      Shape(Box(-9, -9, 9, 9), List(plate(Text.mono(label, 12, 0), 0, 30, 12)), Point(-10.5, 0), Point(10.5, 0), 9)
  }

  // Narrow: labels sit below the glyph, except a channel's, which sits to the right of its hub. Edges leave below the label.
  private def narrow(kind: NodeKind, label: String): Shape = kind match {
    case NodeKind.Channel =>
      val width = Text.mono(label, 11, 0)
      // Far enough from the hub that two edges side by side at the hub stay clear of the label.
      val name  = plate(width, 16 + width / 2, 4, 11)
      Shape(Box(-7.5, -7.5, 7.5, 7.5), List(name), Point(0, -9), Point(0, 9), 7.5)
    case _                =>
      val glyph = kind match {
        case NodeKind.Store => Box(-17, -16, 17, 16)
        case _              => Box(-16, -16, 16, 16)
      }
      val name  = plate(Text.sans(label, 11), 0, 30, 11)
      Shape(glyph, List(name), Point(0, -16), Point(0, name.bottom + 2), glyph.right)
  }

  // The plate behind a text centred on `x` with its baseline at `y`, as the page sizes it from the text's bounding box.
  private def plate(width: Double, x: Double, y: Double, size: Double): Box =
    Box(x - width / 2 - 4, y - size * Text.Ascent - 1, x + width / 2 + 4, y + size * Text.Descent + 1)
}

/**
  * Text widths in the embedded Geist fonts, measured in Chromium, so that the layout can size labels without a browser.
  */
object Text {

  // The height of the text's bounding box above and below its baseline, in ems, with a little room.
  val Ascent: Double  = 1.05
  val Descent: Double = 0.37

  // The width of a label in Geist, weight 500, in pixels at this font size.
  def sans(text: String, size: Double): Double = measure(text, size, 0)(c => SansAdvance.lift(c - 32).getOrElse(fallback(c)))

  // The width of a label in Geist Mono, in pixels at this font size, with this letter spacing in ems.
  def mono(text: String, size: Double, spacing: Double): Double = measure(text, size, spacing)(c => if (wide(c)) 1.0 else 0.6)

  // Summing advances ignores kerning, which only narrows Latin text, so the sum errs on the wide side.
  private def measure(text: String, size: Double, spacing: Double)(advance: Int => Double): Double =
    text.codePoints().toArray.map(c => advance(c) + spacing).sum * size * 1.02 + 1

  private def fallback(c: Int): Double = if (wide(c)) 1.0 else 0.7

  // East Asian scripts and other characters that a fallback font draws about one em wide.
  private def wide(c: Int): Boolean = c >= 0x1100 && !(c >= 0x2000 && c < 0x2e80)

  // Advances of the printable ASCII characters, U+0020 to U+007E, in ems.
  private val SansAdvance: IndexedSeq[Double] = IndexedSeq(
    0.243, 0.228, 0.361, 0.515, 0.643, 0.810, 0.649, 0.186, 0.290, 0.290, 0.427, 0.562, 0.213, 0.418, 0.213, 0.494, 0.673, 0.406, 0.630, 0.625, 0.629,
    0.641, 0.604, 0.531, 0.624, 0.606, 0.302, 0.302, 0.546, 0.544, 0.546, 0.570, 0.925, 0.689, 0.688, 0.713, 0.701, 0.609, 0.595, 0.713, 0.716, 0.280,
    0.607, 0.656, 0.583, 0.890, 0.745, 0.751, 0.657, 0.745, 0.680, 0.654, 0.568, 0.694, 0.688, 0.968, 0.633, 0.594, 0.561, 0.361, 0.470, 0.361, 0.438,
    0.558, 0.258, 0.565, 0.608, 0.563, 0.608, 0.576, 0.412, 0.607, 0.591, 0.256, 0.284, 0.609, 0.282, 0.885, 0.591, 0.588, 0.608, 0.608, 0.394, 0.537,
    0.410, 0.586, 0.560, 0.829, 0.607, 0.553, 0.552, 0.395, 0.274, 0.395, 0.523
  )
}
