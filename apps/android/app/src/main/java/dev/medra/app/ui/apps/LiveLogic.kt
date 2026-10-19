package dev.medra.app.ui.apps

import dev.medra.app.data.LiveInfo
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.settings.AppsSettings
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Where a live app's screen is. Fresh and stale show it as it is (stale only means the next read makes a new one), making
 * shows it dimmed while the next is made, and failed shows the last good one with when it is from.
 */
enum class LivePhase { Fresh, Stale, Making, Failed }

/** The phase of a live app, from its `live` block and whether a new screen is being made now. Null for a note app. */
fun livePhase(info: LiveInfo?, making: Boolean): LivePhase? = when {
  info == null -> null
  making -> LivePhase.Making
  info.failed -> LivePhase.Failed
  info.stale -> LivePhase.Stale
  else -> LivePhase.Fresh
}

/** The words a live line is made of, from the app's strings. [failedWith] has one `%s`, the updated text. */
data class LiveWords(val making: String, val failedWith: String, val failedAlone: String)

/**
 * The quiet line of a live app: when it was made ("Actualizado a las 09:00"), "Actualizando…" while the next is made, and
 * "No se pudo actualizar · Actualizado a las 09:00" when the last try failed. Null when there is nothing to say yet.
 */
fun liveLine(info: LiveInfo?, phase: LivePhase?, words: LiveWords): String? {
  if (info == null || phase == null) return null
  return when (phase) {
    LivePhase.Making -> words.making
    LivePhase.Failed -> info.updatedText?.let { words.failedWith.format(it) } ?: words.failedAlone
    LivePhase.Fresh, LivePhase.Stale -> info.updatedText
  }
}

private fun instant(text: String?): Instant? = text?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

/**
 * Whether reading the app now will make a new screen first, so the page shows the last one dimmed while it waits: it was
 * never made, the backend said it is stale, or its next time has passed since that copy was kept.
 */
fun isDue(info: LiveInfo?, now: Instant): Boolean {
  info ?: return false
  if (info.stale || info.updatedAt == null) return true
  val next = instant(info.nextAt) ?: return false
  return !now.isBefore(next)
}

/** The string literals a call of [name] starts with in an OpenUI program (`Stat("Entrenos", "3", ...)`), in order. */
fun callTexts(program: String, name: String): List<String>? {
  val at = Regex("\\b${Regex.escape(name)}\\(").find(program) ?: return null
  var i = at.range.last + 1
  val out = mutableListOf<String>()
  while (i < program.length) {
    while (i < program.length && program[i].isWhitespace()) i++
    if (i >= program.length || program[i] != '"') break
    val sb = StringBuilder()
    i++
    while (i < program.length && program[i] != '"') {
      if (program[i] == '\\' && i + 1 < program.length) {
        i++
        sb.append(when (program[i]) { 'n' -> '\n'; 't' -> '\t'; else -> program[i] })
      } else sb.append(program[i])
      i++
    }
    i++ // the closing quote
    out += sb.toString()
    while (i < program.length && program[i].isWhitespace()) i++
    if (i < program.length && program[i] == ',') i++ else break
  }
  return out
}

/** A live screen's figure for a list: its widget's first Stat (or the screen's) as "label · value", such as "Entrenos · 3". */
fun statLine(vararg programs: String?): String? =
  programs.firstNotNullOfOrNull { p ->
    p?.let { callTexts(it, "Stat") }?.map(String::trim)?.filter(String::isNotEmpty)?.takeIf { it.size >= 2 }?.let { "${it[0]} · ${it[1]}" }
  }

/** The figure of a live app in one line: what the template names in its summary (the weather), or its screen's first Stat. */
fun liveSummary(detail: MedraAppDetail, settings: AppsSettings = AppsSettings()): String? =
  summaryLine(detail.app.template, detail.summary, settings) ?: statLine(detail.widgetProgram, detail.program)

/** The row's line of any app: a note app's figures, or a live app's figure and when it is from. */
fun rowLine(detail: MedraAppDetail, words: LiveWords?, settings: AppsSettings = AppsSettings()): String? {
  val live = detail.live ?: return summaryLine(detail.app.template, detail.summary, settings)
  val updated = words?.let { liveLine(live, livePhase(live, making = false), it) } ?: live.updatedText
  return listOfNotNull(liveSummary(detail, settings), updated).joinToString(settings.summarySeparator).takeIf { it.isNotEmpty() }
}
