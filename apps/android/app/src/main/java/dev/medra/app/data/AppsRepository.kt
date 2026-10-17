package dev.medra.app.data

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An app the person can open. The icon is loaded where it is drawn. */
data class AppEntry(val label: String, val packageName: String)

interface AppsRepository {
  suspend fun launchable(): List<AppEntry>
}

/** The apps installed on the phone that have a launcher entry, without Medra itself. */
class PackageManagerApps(private val context: Context) : AppsRepository {
  override suspend fun launchable(): List<AppEntry> =
    withContext(Dispatchers.IO) {
      val pm = context.packageManager
      val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      appEntries(pm.queryIntentActivities(intent, 0).filter { it.activityInfo.packageName != context.packageName }) {
        AppEntry(label = it.loadLabel(pm).toString(), packageName = it.activityInfo.packageName)
      }
    }
}

/**
 * The entries for what the system listed, sorted by name. An app can be removed for the user while the list is being
 * read, and then loading its label throws: that one is left out instead of taking the whole home screen down.
 */
internal fun <T> appEntries(items: List<T>, entry: (T) -> AppEntry): List<AppEntry> =
  items.mapNotNull { runCatching { entry(it) }.getOrNull() }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
