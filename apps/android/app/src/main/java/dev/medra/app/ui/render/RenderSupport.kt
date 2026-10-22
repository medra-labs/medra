package dev.medra.app.ui.render

import android.graphics.BitmapFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import dev.medra.app.contract.Tone
import dev.medra.app.theme.DataDark
import dev.medra.app.theme.DataLight
import dev.medra.app.theme.LocalTheme

/** What a tap on a piece does: jump to a step of the scenario. Pieces call it with the step number. */
val LocalGo = compositionLocalOf<(Int) -> Unit> { {} }

/** What a tap on a piece with an id does when the screen was written by a model: tell the session which statement was pressed. */
val LocalTap = compositionLocalOf<(String) -> Unit> { {} }

/**
 * What a tap does on a piece that names no action, on a screen a model wrote: it says the piece's own words as the
 * person's next message, as a button without an action does in OpenUI. Scenarios leave it unset and those pieces stay still.
 */
val LocalSay = compositionLocalOf<((String) -> Unit)?> { null }

@Composable
fun ProvideSay(say: (String) -> Unit, content: @Composable () -> Unit) = CompositionLocalProvider(LocalSay provides say, content = content)

@Composable
fun ProvideTap(tap: (String) -> Unit, content: @Composable () -> Unit) = CompositionLocalProvider(LocalTap provides tap, content = content)

@Composable
fun ProvideGo(go: (Int) -> Unit, content: @Composable () -> Unit) = CompositionLocalProvider(LocalGo provides go, content = content)

/** A photo or a map from the shared assets, named in the scenario. */
@Composable
fun rememberAsset(folder: String, name: String): ImageBitmap? {
  val context = LocalContext.current
  return remember(folder, name) {
    runCatching { context.assets.open("$folder/$name.jpg").use { BitmapFactory.decodeStream(it).asImageBitmap() } }.getOrNull()
  }
}

/** Icons a row or a card cannot lead with: the send arrow is Medra's mark for what asks the agent (packages/contract/src/icon.ts). */
private val notLeading = setOf("arrow-up")

/**
 * The icon a row or a carousel card leads with: the model's icon, or none when it is one a lead cannot take (an older screen
 * written before the rule; docs/DECISIONS.md, "Arrows on rows and the group after a choice"). Nothing is guessed in its place.
 */
fun leadIcon(name: String?): String? = name?.takeUnless { it in notLeading }

/** Icons the Lucide set renamed since the contract named them. */
private val renamed = mapOf("sliders" to "sliders-horizontal", "circle-help" to "circle-question-mark")

/** An icon of the contract, by name ("cloud-rain"), from the Lucide set shipped with the app. */
@Composable
fun lucide(name: String?): Painter? {
  if (name == null) return null
  val context = LocalContext.current
  val id = remember(name) { lucideRes(context, name) }
  return if (id != 0) painterResource(id) else null
}

/** The drawable of a Lucide icon by name, for what draws outside Compose (a shortcut's icon, the recents card). 0 when there is none. */
fun lucideRes(context: android.content.Context, name: String): Int =
  context.resources.getIdentifier("lucide_ic_" + (renamed[name] ?: name).replace('-', '_'), "drawable", context.packageName)

/** The one scale for better or worse: coral, soft orange, gold, sage-emerald. Compose's `lerp` mixes in Oklab, so no step turns neon or muddy. */
fun scaleColor(t: Double): Color {
  val stops = listOf(Color(0xFFD9605A), Color(0xFFE68A4B), Color(0xFFE3B342), Color(0xFF4EA67C))
  val x = t.coerceIn(0.0, 1.0) * 3
  val i = minOf(2, x.toInt())
  return lerp(stops[i], stops[i + 1], (x - i).toFloat())
}

/** The one data hue: an amount is this hue, stronger for more. */
@Composable
fun dataColor(): Color = if (LocalTheme.current.dark) DataDark else DataLight

/** Colour appears only where it means something: ok, warn, danger, local or remote. */
@Composable
fun toneColor(tone: Tone?): Color {
  val dark = LocalTheme.current.dark
  return when (tone) {
    Tone.Ok, Tone.Local -> Color(0xFF2F9E66)
    Tone.Warn -> if (dark) Color(0xFFE0A640) else Color(0xFFC98A1B)
    Tone.Danger -> Color(0xFFD6453D)
    Tone.Remote -> if (dark) Color(0xFF8AA6EA) else Color(0xFF6A8BD8)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }
}

/** The mark of an app the person already has, until the real marks are drawn: a Lucide icon in one tone. */
fun appIcon(app: String?): String? =
  when (app) {
    "whatsapp" -> "message-circle"
    "gmail" -> "mail"
    "calendar" -> "calendar"
    "maps" -> "map-pin"
    "moodle" -> "graduation-cap"
    "telegram" -> "send"
    else -> null
  }
