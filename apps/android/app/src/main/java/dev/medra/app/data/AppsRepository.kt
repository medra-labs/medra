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
      pm.queryIntentActivities(intent, 0)
        .filter { it.activityInfo.packageName != context.packageName }
        .map { AppEntry(label = it.loadLabel(pm).toString(), packageName = it.activityInfo.packageName) }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
    }
}
