package dev.medra.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.BroadcastReceiver
import android.content.IntentFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext

/**
 * An app the person can open. The icon is loaded where it is drawn. A Medra app (one an agent made) has a [mini] face: it is
 * drawn with its template's icon and opens in place, and its [packageName] is its id on the home, not a package.
 */
/** An app the home can show. [removable] is false for an app the system will not uninstall (one that came with the phone and was never updated). */
data class AppEntry(val label: String, val packageName: String, val mini: MiniFace? = null, val removable: Boolean = true)

/** How a Medra app looks on the home: its id, its template's icon and whether it is paused. */
data class MiniFace(val app: String, val icon: String, val paused: Boolean = false, val hue: AppHue? = null)

interface AppsRepository {
  suspend fun launchable(): List<AppEntry>

  /** Emits when an app is installed, removed or updated, so the home can follow. Nothing by default. */
  fun changes(): Flow<Unit> = emptyFlow()
}

/** The apps installed on the phone that have a launcher entry, without Medra itself. */
class PackageManagerApps(private val context: Context) : AppsRepository {
  override fun changes(): Flow<Unit> = context.packageChanges()

  override suspend fun launchable(): List<AppEntry> =
    withContext(Dispatchers.IO) {
      val pm = context.packageManager
      val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      appEntries(pm.queryIntentActivities(intent, 0).filter { it.activityInfo.packageName != context.packageName }) {
        val flags = it.activityInfo.applicationInfo.flags
        val system = flags and ApplicationInfo.FLAG_SYSTEM != 0 && flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
        AppEntry(label = it.loadLabel(pm).toString(), packageName = it.activityInfo.packageName, removable = !system)
      }
    }
}

/** The system says when a package comes, goes or changes; this turns it into a flow. */
private fun Context.packageChanges(): Flow<Unit> =
  callbackFlow {
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
    }
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_PACKAGE_ADDED)
      addAction(Intent.ACTION_PACKAGE_REMOVED)
      addAction(Intent.ACTION_PACKAGE_CHANGED)
      addDataScheme("package")
    }
    registerReceiver(receiver, filter)
    awaitClose { unregisterReceiver(receiver) }
  }

/**
 * The entries for what the system listed, sorted by name. An app can be removed for the user while the list is being
 * read, and then loading its label throws: that one is left out instead of taking the whole home screen down.
 */
internal fun <T> appEntries(items: List<T>, entry: (T) -> AppEntry): List<AppEntry> =
  items.mapNotNull { runCatching { entry(it) }.getOrNull() }.distinctBy { it.packageName }.sortedWith(byLabel)

/**
 * The order of every list of apps: by name, as the phone's language sorts words, so an accent or a capital does not send a
 * name to the end ("Cámara" before "Contactos").
 */
val byLabel: Comparator<AppEntry> get() = labelOrder(java.util.Locale.getDefault())

/** Names in [locale]'s alphabetical order: letters first, then accents, then case. */
fun labelOrder(locale: java.util.Locale): Comparator<AppEntry> {
  val collator = java.text.Collator.getInstance(locale).apply { strength = java.text.Collator.TERTIARY }
  return Comparator { a, b -> collator.compare(a.label, b.label) }
}
