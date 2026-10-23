package dev.medra.app.theme

import androidx.compose.ui.graphics.Color

// The same tokens as the web demo (apps/web/src/styles.css): depth comes from tones, and violet is only
// where an agent is.
val GroundLight = Color(0xFFECEEF1)
val SurfaceLight = Color(0xFFF5F6F8)
val RaisedLight = Color(0xFFFFFFFF)
val InkLight = Color(0xFF101214)
val InkSecondaryLight = Color(0xFF4A5058)
val FillLight = Color(0xFF2E343C)

// A field that is focused, a pressed tray: a tone further from the raised one. Material's own defaults for these are lilac,
// so every surface and line token is set here (Theme.kt) and none is left to the library.
val RaisedHighLight = Color(0xFFE9EBEF)
val RaisedHighestLight = Color(0xFFE1E4E8)
val LineLight = Color(0xFF8A9099)
val LineSoftLight = Color(0xFFD5D8DD)

val GroundDark = Color(0xFF0B0C0E)
val SurfaceDark = Color(0xFF141619)
val RaisedDark = Color(0xFF1C1F23)
val InkDark = Color(0xFFF2F3F5)
val InkSecondaryDark = Color(0xFFA3A9B1)
val FillDark = Color(0xFFE3E6EA)
val RaisedHighDark = Color(0xFF24282D)
val RaisedHighestDark = Color(0xFF2C3036)
val LineDark = Color(0xFF6B7179)
val LineSoftDark = Color(0xFF2F3338)

// One data hue: an amount (water, minutes) is this hue in steps. The same as `--data` in packages/contract/sandbox/medra.css.
val DataLight = Color(0xFF4A9BD1)
val DataDark = Color(0xFF6DB3E3)

val Violet = Color(0xFF7C5CF0)
val VioletDark = Color(0xFF9D86F5)
