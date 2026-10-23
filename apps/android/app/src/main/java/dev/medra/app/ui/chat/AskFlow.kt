package dev.medra.app.ui.chat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.CardQuestion
import dev.medra.app.data.QuestionAnswer
import java.text.Normalizer

/**
 * Going through a question card one question at a time, as Claude Code's AskUserQuestion does: a step per question and,
 * when there is more than one, a last step that sums up the answers before they are sent. Picking an option of a question
 * that takes one answer moves on by itself ([pick] says when); Next moves on only from an answered question, so nothing is
 * ever skipped; Back and the steps on top go anywhere.
 */
@Stable
internal class QuestionFlow(val questions: List<CardQuestion>) {
  /** With more than one question the last step is the summary. */
  val hasSummary: Boolean = questions.size > 1
  val lastStep: Int = if (hasSummary) questions.size else questions.lastIndex

  var step by mutableIntStateOf(0)
    private set

  private var chosen by mutableStateOf(List(questions.size) { emptyList<String>() })
  private var others by mutableStateOf(List(questions.size) { false })
  private var words by mutableStateOf(List(questions.size) { "" })
  private var shown by mutableStateOf(List<String?>(questions.size) { null })

  val onSummary: Boolean get() = hasSummary && step == questions.size

  fun chosen(i: Int): List<String> = chosen[i]
  fun other(i: Int): Boolean = others[i]
  fun words(i: Int): String = words[i]

  /** The option whose line shows under the chips: the last one tapped, or null for the recommended one at rest. */
  fun shown(i: Int): String? = shown[i]

  fun answered(i: Int): Boolean = chosen[i].isNotEmpty() || (others[i] && words[i].isNotBlank())
  val allAnswered: Boolean get() = questions.indices.all { answered(it) }

  /**
   * Taps [label] in question [i]. True when the card should move on by itself: a question with one answer that was just
   * chosen, and a step after it to go to.
   */
  fun pick(i: Int, label: String): Boolean {
    val q = questions[i]
    shown = shown.with(i, label)
    if (q.multiSelect) {
      chosen = chosen.with(i, if (label in chosen[i]) chosen[i] - label else chosen[i] + label)
      return false
    }
    chosen = chosen.with(i, listOf(label))
    others = others.with(i, false)
    return i < lastStep
  }

  /** "Other": opens or closes the tray for the person's own words. With one answer it stands for the chips. */
  fun toggleOther(i: Int) {
    val on = !others[i]
    others = others.with(i, on)
    if (on && !questions[i].multiSelect) chosen = chosen.with(i, emptyList())
    shown = shown.with(i, null)
  }

  fun write(i: Int, text: String) {
    words = words.with(i, text)
  }

  /**
   * Moves on, once the question in view has an answer. A question that moved on by itself after a pick and then got a
   * Next meant for the one before was skipped, and the summary said it was missing without saying why.
   */
  fun next() {
    if (step < lastStep && (onSummary || answered(step))) step++
  }

  /** Whether Next can move on from the question in view. */
  val canGoOn: Boolean get() = step < lastStep && answered(step)

  /** The headers of the questions still without an answer, in order: what the summary asks for before it can be sent. */
  val missing: List<String> get() = questions.indices.filterNot { answered(it) }.map { questions[it].header }

  fun back() {
    if (step > 0) step--
  }

  fun goTo(target: Int) {
    step = target.coerceIn(0, lastStep)
  }

  /** What the picks make, question by question; [yourWay] leaves the rest to the agent. */
  fun answer(yourWay: Boolean): CardAnswer.Questions =
    CardAnswer.Questions(
      questions.indices.mapNotNull { i ->
        val labels = chosen[i]
        val own = if (others[i]) words[i].trim() else ""
        if (labels.isEmpty() && own.isEmpty()) null else QuestionAnswer(questions[i].header, labels, own)
      },
      yourWay,
    )

  private fun <T> List<T>.with(i: Int, value: T): List<T> = toMutableList().also { it[i] = value }
}

/** A question's answer as one line: the labels chosen and the person's own words. */
internal fun answerLine(answer: QuestionAnswer?): String = answer?.let { listOf(it.chosen.joinToString(", "), it.other).filter { s -> s.isNotBlank() }.joinToString(" · ") }.orEmpty()

/** A whole card's answers in one line: "Contenido: Seguir episodios · Alcance: Naruto y Shippuden". */
internal fun answersLine(answers: List<QuestionAnswer>): String =
  answers.mapNotNull { a -> answerLine(a).takeIf { it.isNotBlank() }?.let { "${a.header}: $it" } }.joinToString(" · ")

/** One part of a plan as the planner wrote it: a label ("Qué muestra"), its text on the same line, and its list. */
internal data class PlanSection(val label: String, val text: String, val items: List<String>, val kind: PlanPart)

/** What a part of a plan is about, from its label, so the card knows what to show first. */
internal enum class PlanPart { Purpose, Look, Shows, Keeps, Decisions, Other }

/**
 * A plan made short enough to scan: what the app is for in a sentence or two, its look, and up to a few key points.
 * [sections] is all of it, for "Show all"; [more] says whether that holds anything the short view leaves out.
 */
internal data class PlanDigest(val summary: String, val look: String, val points: List<String>, val sections: List<PlanSection>, val more: Boolean)

/**
 * The words a planner puts before a part of its plan, in the languages Medra speaks, compared without accents or case.
 * They only sort what the plan already says: a label not here is a key point.
 */
private val partWords: List<Pair<PlanPart, List<String>>> = listOf(
  PlanPart.Purpose to listOf("para que", "para que sirve", "que es", "objetivo", "what for", "what it is for", "purpose", "goal", "what it does"),
  PlanPart.Look to listOf("aspecto", "diseno", "estilo", "como se ve", "idea de diseno", "look", "design", "style", "how it looks", "the look"),
  PlanPart.Shows to listOf("que muestra", "muestra", "pantallas", "what it shows", "shows", "screens"),
  PlanPart.Keeps to listOf("que guarda", "guarda", "datos", "what it keeps", "keeps", "stores", "data"),
  PlanPart.Decisions to listOf("decisiones", "decisiones clave", "decisions", "key choices", "choices"),
)

private fun plain(text: String): String =
  Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim().trimStart('¿', '¡').trimEnd('?', '!', ':').trim()

private fun partOf(label: String): PlanPart {
  val key = plain(label)
  return partWords.firstOrNull { (_, words) -> key in words }?.first ?: PlanPart.Other
}

private val bullet = Regex("^\\s*(?:[-•*–·]|\\d+[.)])\\s+(.*)$")
private val labelled = Regex("^\\s*([^:]{1,40}):\\s*(.*)$")

/** The plan's text in parts: a line "Label: text" or "Label:" starts one, a list item ("- ...") belongs to the last. */
internal fun planSections(plan: String): List<PlanSection> {
  val out = ArrayList<PlanSection>()
  for (raw in plan.lines()) {
    val line = raw.trim()
    if (line.isEmpty()) continue
    val item = bullet.find(line)?.groupValues?.get(1)
    if (item != null) {
      val last = out.lastOrNull() ?: PlanSection("", "", emptyList(), PlanPart.Other).also { out += it }
      out[out.lastIndex] = last.copy(items = last.items + item.trim())
      continue
    }
    val head = labelled.find(line)
    val words = head?.groupValues?.get(1)?.trim()?.split(Regex("\\s+"))?.size ?: 0
    if (head != null && words in 1..5) {
      val label = head.groupValues[1].trim()
      out += PlanSection(label, head.groupValues[2].trim(), emptyList(), partOf(label))
    } else {
      out += PlanSection("", line, emptyList(), if (out.isEmpty()) PlanPart.Purpose else PlanPart.Other)
    }
  }
  return out
}

/** The first sentence of [text], or all of it when it has one. */
internal fun firstSentence(text: String): String {
  val end = Regex("[.!?](\\s|$)").find(text)?.range?.first ?: return text.trim()
  return text.substring(0, end + 1).trim()
}

/**
 * A point cut to its head, so a list of them can be scanned: what comes before its first colon or semicolon (a label the
 * planner put there, [minHead] / 2 characters at least), or else its first sentence whole. Never part of a sentence: cut at
 * a comma, "Al verla, pasa a vistas" read "Al verla". The rest waits under "Show all".
 */
internal fun pointHead(text: String, minHead: Int = 14): String {
  val t = firstSentence(text.trim())
  val strong = Regex("[:;]").find(t)?.range?.first
  if (strong != null && strong >= minHead / 2) return t.substring(0, strong).trim()
  return t.trimEnd('.').trim()
}

private fun capitalized(text: String): String = text.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

/**
 * The short view of [plan]: the purpose's first sentence, the look's, and up to [maxPoints] points from what the app shows
 * (or, when the plan is a list of "Screen: what it has" lines, those lines). What it keeps and the decisions wait under
 * "Show all", with whatever did not fit.
 */
internal fun planDigest(plan: String, maxPoints: Int): PlanDigest {
  val sections = planSections(plan)
  val purpose = sections.firstOrNull { it.kind == PlanPart.Purpose }
  val summary = purpose?.let { firstSentence(it.text.ifBlank { it.items.firstOrNull().orEmpty() }) }.orEmpty()
  val look = sections.firstOrNull { it.kind == PlanPart.Look }?.let { firstSentence(it.text.ifBlank { it.items.firstOrNull().orEmpty() }) }.orEmpty()
  val candidates = sections.filter { it !== purpose && (it.kind == PlanPart.Shows || it.kind == PlanPart.Other) }.flatMap { s ->
    // Under a label of its own ("Segunda pestaña, Por ver:"), the text after it is said in its first sentence, whole.
    val own = if (s.text.isNotBlank()) listOf(if (s.label.isNotBlank() && s.kind == PlanPart.Other) "${s.label}: ${firstSentence(s.text).trimEnd('.')}" else pointHead(s.text)) else emptyList()
    own + s.items.map { pointHead(it) }
  }.filter { it.isNotBlank() }
  val points = candidates.take(maxPoints.coerceAtLeast(0)).map(::capitalized)
  val shownAll = sections.all { s ->
    when (s.kind) {
      PlanPart.Keeps, PlanPart.Decisions -> false
      else -> true
    }
  } && candidates.size <= points.size && sections.none { s -> (s.text.isNotBlank() && firstSentence(s.text) != s.text) || s.items.any { pointHead(it) != it.trim().trimEnd('.') } }
  return PlanDigest(capitalized(summary), capitalized(look), points, sections, more = !shownAll)
}
