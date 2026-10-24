package dev.medra.app.data

import android.content.Context

/**
 * The last screen of each live app, as `GET /apps/{id}` sent it, kept on the phone. Opening a live app whose screen is due
 * waits for the model, so the page shows this copy, dimmed, until the new one comes. A note app is never kept here.
 */
object LiveCache {
  private const val PREFS = "medra_live_apps"

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun get(context: Context, id: String): MedraAppDetail? =
    prefs(context).getString(id, null)?.let { runCatching { MedraAppsClient.detail(it) }.getOrNull() }?.takeIf { it.live != null }

  fun put(context: Context, id: String, raw: String, detail: MedraAppDetail) {
    if (detail.live == null) return
    prefs(context).edit().putString(id, raw).apply()
  }

  fun forget(context: Context, id: String) {
    prefs(context).edit().remove(id).apply()
  }

  /** Drops every kept screen (the server forgot everything, ServerEpoch). */
  fun forgetAll(context: Context) {
    prefs(context).edit().clear().apply()
  }
}
