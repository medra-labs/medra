package dev.medra.app.settings

/**
 * The wallpapers Medra draws itself, offered in Customize as swatches between Plain and Photo. Each one is data: a named
 * preset with a [WallpaperKind] and four colours for the dark look and four for the light one, so a new wallpaper is a new
 * entry in [presets] and no code. They are drawn by one shader (`ui/home/WallpaperShader.kt`, from
 * assets/identity/wallpapers.html) on Android 13 and later, and as a still gradient of the same colours before that.
 * None is violet: in Medra violet means an agent is at work (DESIGN.md).
 */
data class WallpaperSettings(
  val presets: List<WallpaperPreset> = defaultWallpapers,
  /** How many times a second a moving wallpaper is drawn again, while the home is in front. Still, it is never redrawn. */
  val fps: Int = 20,
  /**
   * The share of the screen's pixels the shader is worked out at (0.25 to 1), stretched to the screen after. The wallpaper
   * is soft, so half looks the same and costs a quarter.
   */
  val resolution: Float = 0.5f,
  /** How fast the wallpaper's time runs, against the seconds of the clock (1 is as designed). */
  val speed: Float = 1f,
  /** How strong the film grain over it is (0 for none). */
  val grain: Float = 0.06f,
) {
  /** The preset called [id], or the first one when there is no such preset any more. */
  fun preset(id: String?): WallpaperPreset? = presets.firstOrNull { it.id == id } ?: presets.firstOrNull()
}

/**
 * How a shader wallpaper moves: curtains of light like an aurora, a mesh of coloured points that melt into each other, or
 * a slow silk of folded noise.
 */
enum class WallpaperKind(val code: Int) { Curtains(0), Mesh(1), Silk(2) }

/**
 * One wallpaper: its [id] (kept in the home's look), its name in each language ([names], by language code, with "en" as the
 * fallback), how it moves ([kind]) and its colours as ARGB, the ground first and then three lights, for [dark] and [light].
 * [seed] is where its time starts, so two wallpapers of one kind do not look alike when still. [glass] puts the home's
 * blocks, dots, dock and bar on glass, as over a photo, for a wallpaper bright enough to need it.
 */
data class WallpaperPreset(
  val id: String,
  val names: Map<String, String>,
  val kind: WallpaperKind,
  val dark: List<Long>,
  val light: List<Long>,
  val seed: Float = 0f,
  val glass: Boolean = false,
) {
  fun name(language: String): String = names[language] ?: names["en"] ?: id

  /** The four colours for the look: the ground, then three lights. A short list repeats its last colour. */
  fun colors(dark: Boolean): List<Long> {
    val c = if (dark) this.dark else light
    return List(4) { c.getOrElse(it) { c.lastOrNull() ?: 0xFF000000 } }
  }
}

/** The ones Jose chose from assets/identity/wallpapers.html's "Shaders" section (2026-10-19), in his order. Plain comes before them. */
val defaultWallpapers: List<WallpaperPreset> = listOf(
  WallpaperPreset(
    "boreal", mapOf("en" to "Northern lights", "es" to "Aurora boreal"), WallpaperKind.Curtains,
    dark = listOf(0xFF04080D, 0xFF19D3A2, 0xFF1F7AE0, 0xFF7BE0C3), light = listOf(0xFFEEF6F4, 0xFF5FD6B4, 0xFF7FB2EF, 0xFFB7ECDC), seed = 12f, glass = true,
  ),
  WallpaperPreset(
    "ocean", mapOf("en" to "Ocean aurora", "es" to "Aurora océano"), WallpaperKind.Curtains,
    dark = listOf(0xFF03070F, 0xFF2B8FD6, 0xFF1BB3B0, 0xFF7FC8F0), light = listOf(0xFFEEF4F9, 0xFF86C1EC, 0xFF7FD6D2, 0xFFB9DCF5), seed = 47f, glass = true,
  ),
  WallpaperPreset(
    "mesh", mapOf("en" to "Mesh", "es" to "Malla"), WallpaperKind.Mesh,
    dark = listOf(0xFF121018, 0xFFD9563B, 0xFFE09A2E, 0xFF3A66D6), light = listOf(0xFFFBF6F1, 0xFFF2A48F, 0xFFF5CF8C, 0xFF9FB6F2), seed = 30f, glass = true,
  ),
  WallpaperPreset(
    "silk", mapOf("en" to "Green silk", "es" to "Seda verde"), WallpaperKind.Silk,
    dark = listOf(0xFF03140A, 0xFF14FF28, 0xFF0042DB, 0xFF09E199), light = listOf(0xFFEEFAF2, 0xFF7DFC87, 0xFF7F9DF0, 0xFF7FF0CC), seed = 8f, glass = true,
  ),
  WallpaperPreset(
    "mist", mapOf("en" to "Living mist", "es" to "Niebla viva"), WallpaperKind.Silk,
    dark = listOf(0xFF0D0D12, 0xFF3C3C48, 0xFF25252F, 0xFF55555F), light = listOf(0xFFF1F1F5, 0xFFCFCFD8, 0xFFE2E2E8, 0xFFBDBDC8), seed = 21f,
  ),
)
