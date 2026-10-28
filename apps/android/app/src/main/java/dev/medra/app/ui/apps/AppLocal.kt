package dev.medra.app.ui.apps

import android.content.Context
import dev.medra.app.R
import dev.medra.app.data.LiveCache
import dev.medra.app.data.MedraApp
import dev.medra.app.reminders.Reminders
import dev.medra.app.widgets.WidgetData

/**
 * Whether the phone keeps track of [app] by the server's list of apps (`GET /apps`): every app but a widget with no app of
 * its own, which that list leaves out (docs/DECISIONS.md, "A widget does not need an app"). Such a widget is followed by
 * `GET /widgets` instead, so a read of the list of apps never takes it for deleted.
 */
fun tracks(app: MedraApp): Boolean = !app.standalone

/**
 * The ids the phone keeps something for that the server no longer has as the same app: an id no longer listed, or listed
 * as another app (deleted and made again under the same id, which [MedraApp.incarnation] tells apart).
 */
fun outdated(known: Map<String, String>, listed: List<MedraApp>): Set<String> {
  val now = listed.associate { it.id to it.incarnation }
  return known.filter { (id, incarnation) -> now[id] != incarnation }.keys
}

/**
 * What the phone keeps of each app outside its page: the last live screen, the reminder's alarm, the widget's snapshot and
 * which widget shows it, its icon on Medra's home, pinned shortcuts and the app's own task in recents. When an app is
 * deleted, here or anywhere else (an agent, another phone), all of it goes, so nothing of a deleted app comes back under
 * an app made later with its id.
 */
object AppLocal {
  private const val PREFS = "medra_known_apps"

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  private fun known(context: Context): Map<String, String> = prefs(context).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

  /**
   * Drops what the phone kept of the app [id]. [keepTask] leaves that task open (the page that found out shows the news
   * itself). With [now], the app that has the id now, only what held the old app's data goes (its last screen, its
   * reminder, its widget's snapshot, its open task); the places that name the id (its icon on the home, the widget's
   * slot, pinned shortcuts) stay and open the app that has it now, as they would after a rename. Without it, the app is
   * gone and every trace of it goes.
   */
  fun forget(context: Context, id: String, keepTask: Int? = null, now: MedraApp? = null) {
    val app = context.applicationContext
    LiveCache.forget(app, id)
    Reminders.cancel(app, id)
    AppLaunch.closeTasks(app, id, except = keepTask)
    if (now != null) {
      WidgetData.forgetFace(app, id)
      AppChanges.tell(AppChange.changed(id))
      return
    }
    WidgetData.forgetApp(app, id)
    AppShortcuts.disable(app, id, app.getString(R.string.app_gone))
    prefs(app).edit().remove(id).apply()
    AppChanges.tell(AppChange.deleted(id))
  }

  /** The server has [app] under its id: a different app kept under the same id before is forgotten first. */
  fun seen(context: Context, app: MedraApp, keepTask: Int? = null) {
    if (!tracks(app)) {
      prefs(context).edit().remove(app.id).apply()
      return
    }
    val before = known(context)[app.id]
    if (before != null && before != app.incarnation) forget(context, app.id, keepTask, now = app)
    prefs(context).edit().putString(app.id, app.incarnation).apply()
  }

  /** The server's whole list was read: whatever the phone kept for an app that is not on it, as the same app, goes. */
  fun reconcile(context: Context, listed: List<MedraApp>) {
    val byId = listed.associateBy { it.id }
    outdated(known(context), listed).forEach { id -> forget(context, id, now = byId[id]) }
    prefs(context).edit().apply { listed.forEach { putString(it.id, it.incarnation) } }.apply()
  }
}
