package dev.medra.app.settings

/**
 * One shape of a bubble, in the reference page's 100-unit box. [stroke] is the shape's own stroke, drawn in the bubble's
 * colour; a shape with none is cut out of the head with the gap's stroke instead. [fill] is false for an open line.
 */
sealed interface FigureShape {
  val stroke: Float?
  val fill: Boolean

  data class Circle(val cx: Float, val cy: Float, val r: Float, override val stroke: Float? = null) : FigureShape {
    override val fill get() = true
  }

  /** An ellipse turned by [rotate] degrees round its centre. */
  data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val rotate: Float = 0f, override val stroke: Float? = null) : FigureShape {
    override val fill get() = true
  }

  data class Rect(val x: Float, val y: Float, val width: Float, val height: Float, val radius: Float = 0f, override val stroke: Float? = null) : FigureShape {
    override val fill get() = true
  }

  /** SVG path data, as on the page. */
  data class Path(val d: String, override val stroke: Float? = null, override val fill: Boolean = true) : FigureShape
}

/**
 * An agent's look: where its [eyes] sit, its [bubble], the [holes] cut through the bubble, whether the bubble is worn
 * [onFace] (it lies on the head with no gap, as glasses do) and whether it is [clipped] to the head (a band across it).
 * The head is always the circle at [HEAD_X], [HEAD_Y] with radius [HEAD_R].
 */
data class AvatarFigure(
  val eyes: List<Pair<Float, Float>>,
  val bubble: List<FigureShape>,
  val holes: List<FigureShape> = emptyList(),
  val onFace: Boolean = false,
  val clipped: Boolean = false,
)

const val HEAD_X = 48f
const val HEAD_Y = 56f
const val HEAD_R = 33f

/** The family of `assets/identity/agents-logo.html`, shape for shape. */
object AvatarFigures {
  val defaults: Map<AvatarDetail, AvatarFigure> = mapOf(
    // Medra: the logo's own small bubble at the lower right.
    AvatarDetail.General to AvatarFigure(
      eyes = listOf(37f to 50f, 53f to 50f),
      bubble = listOf(FigureShape.Ellipse(73f, 76f, 17f, 15.5f, rotate = -18f)),
    ),
    // Planner: a headset, the band over the head, an ear cup and a microphone.
    AvatarDetail.Headset to AvatarFigure(
      eyes = listOf(38f to 60f, 54f to 60f),
      bubble = listOf(
        FigureShape.Path("M17 50 A31 31 0 0 1 79 50", stroke = 5f, fill = false),
        FigureShape.Rect(73f, 44f, 12f, 18f, radius = 5f),
        FigureShape.Path("M79 62 q0 12 -14 14", stroke = 4f, fill = false),
        FigureShape.Circle(63f, 76f, 4f),
      ),
    ),
    // Study: a mortarboard and its tassel.
    AvatarDetail.Mortarboard to AvatarFigure(
      eyes = listOf(39f to 62f, 55f to 62f),
      bubble = listOf(FigureShape.Path("M48 6 L84 19 L48 32 L12 19 Z", stroke = 7f), FigureShape.Circle(80f, 37f, 5f)),
    ),
    // Fitness: a headband across the head.
    AvatarDetail.Headband to AvatarFigure(
      eyes = listOf(39f to 62f, 55f to 62f),
      bubble = listOf(FigureShape.Path("M6 47 Q48 25 90 47 L90 55 Q48 33 6 55 Z", stroke = 3f)),
      clipped = true,
    ),
    // Money: a monocle and its string, on the face.
    AvatarDetail.Monocle to AvatarFigure(
      eyes = listOf(38f to 58f, 56f to 58f),
      bubble = listOf(FigureShape.Circle(56f, 58f, 11.5f), FigureShape.Path("M65 66 q8 10 4 22", stroke = 3.5f, fill = false)),
      holes = listOf(FigureShape.Circle(56f, 58f, 7.5f)),
      onFace = true,
    ),
    // Cooking: a chef's hat.
    AvatarDetail.ChefHat to AvatarFigure(
      eyes = listOf(39f to 64f, 55f to 64f),
      bubble = listOf(
        FigureShape.Circle(34f, 20f, 11f),
        FigureShape.Circle(48f, 15f, 13f),
        FigureShape.Circle(62f, 20f, 11f),
        FigureShape.Rect(28f, 20f, 40f, 14f, radius = 5f),
      ),
    ),
    // Travel: wearing something would not read at once, so a map pin beside the head.
    AvatarDetail.Pin to AvatarFigure(
      eyes = listOf(36f to 60f, 52f to 60f),
      bubble = listOf(FigureShape.Path("M76 8 a13 13 0 0 1 13 13 c0 10 -13 22 -13 22 s-13 -12 -13 -22 a13 13 0 0 1 13 -13z")),
      holes = listOf(FigureShape.Circle(76f, 21f, 5f)),
    ),
    // Reading: a beret.
    AvatarDetail.Beret to AvatarFigure(
      eyes = listOf(38f to 62f, 54f to 62f),
      bubble = listOf(FigureShape.Ellipse(44f, 28f, 30f, 12f, rotate = -12f), FigureShape.Rect(40f, 11f, 6f, 7f, radius = 3f)),
    ),
  )
}
