package dev.medra.app.ui.apps

import android.content.Context
import dev.medra.app.data.AppPageSource
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.settings.AppsSettings
import dev.medra.app.ui.render.sandbox.grantsOf

/** What came of a command on an app: whether the server did it, and the app as it is now when it could be read. */
data class AppCommandOutcome(val ok: Boolean, val detail: MedraAppDetail? = null)

/**
 * What is done to one of the person's apps on the server, wherever it is asked: from its page, or from its icon's menu on
 * the home, the dock or the drawer, so both do the same. Each one tells [AppChanges], so the home, the drawer and the lists
 * follow, and keeps what the phone has of the app in line (its widget, its reminder, what is kept of it once it is gone).
 */
class AppCommands(private val source: AppPageSource, private val env: AppPageEnv) {
  /** Pauses the app (it keeps everything and takes no new entries) or resumes it. */
  suspend fun setPaused(id: String, paused: Boolean): AppCommandOutcome {
    if (!source.setPaused(id, paused)) return AppCommandOutcome(false)
    val detail = source.get(id)
    if (detail != null) {
      AppChanges.tell(AppChange.changed(id, detail))
      env.widget(detail)
      // A paused app's reminder does not ring; resumed, it is set again.
      env.reminder(id, detail.reminder.takeUnless { detail.app.paused })
    }
    return AppCommandOutcome(true, detail)
  }

  /**
   * Forgets every answer the person gave the app's parts, so each tool and host asks again. [known] is the app as the page
   * has it; from elsewhere it is read first.
   */
  suspend fun forgetAnswers(id: String, known: MedraAppDetail? = null): AppCommandOutcome {
    val detail = known ?: source.get(id) ?: return AppCommandOutcome(false)
    var last: MedraAppDetail? = null
    for (tool in grantsOf(detail.raw).keys) last = source.grant(id, tool, null) ?: return AppCommandOutcome(false, last)
    last?.let { AppChanges.tell(AppChange.changed(id, it)) }
    return AppCommandOutcome(true, last ?: detail)
  }

  /** Deletes the app for good: the note stays; everything the phone kept of it goes (its icon, widget, reminder, tasks). */
  suspend fun delete(id: String): Boolean {
    val ok = source.delete(id)
    if (ok) env.gone(id)
    return ok
  }

  companion object {
    /** The phone's, talking to the person's server. [task] is a page's own task, left open when its app is found gone. */
    fun of(context: Context, settings: AppsSettings = AppsSettings(), task: Int? = null): AppCommands =
      AppCommands(MedraAppsClient(options = settings), PhoneAppPageEnv(context.applicationContext, task))
  }
}
