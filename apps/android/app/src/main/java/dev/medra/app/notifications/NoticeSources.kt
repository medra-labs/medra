package dev.medra.app.notifications

import android.content.Context
import dev.medra.app.data.NoticeSource
import dev.medra.app.data.NotificationsClient
import dev.medra.app.data.Reminder
import dev.medra.app.data.SourceAnswer
import dev.medra.app.data.SourceOwner
import dev.medra.app.reminders.KeptReminder
import dev.medra.app.reminders.Reminders
import java.util.Locale

/** The kind of a source kept only on this phone: an app's reminder for an app the server no longer has. */
const val PHONE_KIND = "phone"

/** Every kind of source the phone knows. A new one has to be added here, and the table test walks all of them. */
val SOURCE_KINDS = listOf("morning", "app", "routine", "agent", PHONE_KIND)

/** What the phone itself does once a source was switched: schedule an app's reminder as the server now has it, cancel one, or nothing. */
sealed interface LocalStep {
  data class Follow(val app: String, val reminder: Reminder?) : LocalStep
  data class Cancel(val app: String) : LocalStep
  data object Nothing : LocalStep
}

/** The kind of a source id (`app:agua`, `routine:planner:ab12`, `agent:planner`, `phone:agua`). */
fun kindOf(id: String): String = id.substringBefore(':')

/** The first key after the kind: the app's id for an app or a phone source, the agent's for the others. */
fun keyOf(id: String): String = id.substringAfter(':', "").substringBefore(':')

/**
 * The one rule for what the phone does after any source was switched, over every kind. An app's reminder is scheduled
 * here, so the phone follows the server's answer (on schedules, off cancels); a reminder for an app the server no longer
 * has is cancelled, since nothing else would; routines and agents are held on the server and need nothing here.
 */
fun localStep(id: String, answer: SourceAnswer): LocalStep =
  when (kindOf(id)) {
    "app" -> when (answer) {
      is SourceAnswer.Done -> LocalStep.Follow(keyOf(id), answer.source.appReminder())
      SourceAnswer.Gone -> LocalStep.Cancel(keyOf(id))
      SourceAnswer.Failed -> LocalStep.Nothing
    }
    PHONE_KIND -> LocalStep.Cancel(keyOf(id))
    else -> LocalStep.Nothing
  }

/**
 * Reminders this phone keeps for apps the server does not list: an app deleted while the phone was away keeps ringing until
 * someone cancels it here. Each is a source of its own kind, so the person can find it and turn it off.
 */
fun orphans(kept: List<KeptReminder>, sources: List<NoticeSource>): List<NoticeSource> {
  val known = sources.filter { it.kind == "app" }.map { it.owner.id }.toSet()
  return kept.filter { it.app !in known }.sortedBy { it.app }.map {
    NoticeSource(
      id = "$PHONE_KIND:${it.app}",
      kind = PHONE_KIND,
      name = it.title.ifBlank { it.app },
      owner = SourceOwner(kind = "app", id = it.app, name = it.app),
      whenWords = it.times.joinToString(" · "),
      on = true,
    )
  }
}

/** The language the server writes a source's words in: the phone's. */
fun sourceLanguage(): String = Locale.getDefault().toLanguageTag()

/** Switching a source on Android: the server's answer, then the phone's own step for it. The screen and a notification's action both come here. */
object NoticeSources {
  suspend fun switch(context: Context, id: String, on: Boolean, client: NotificationsClient = NotificationsClient()): SourceAnswer {
    val answer = if (kindOf(id) == PHONE_KIND) SourceAnswer.Gone else client.setSource(id, on, sourceLanguage())
    apply(context, localStep(id, answer))
    return answer
  }

  fun apply(context: Context, step: LocalStep) {
    when (step) {
      is LocalStep.Follow -> Reminders.sync(context, step.app, step.reminder)
      is LocalStep.Cancel -> Reminders.cancel(context, step.app)
      LocalStep.Nothing -> Unit
    }
  }

  /** The phone follows the listed app reminders, so one turned off anywhere (by an agent, on another phone) stops here too. */
  fun follow(context: Context, sources: List<NoticeSource>) {
    sources.filter { it.kind == "app" }.forEach { s -> runCatching { Reminders.sync(context, s.owner.id, s.appReminder()) } }
  }
}
