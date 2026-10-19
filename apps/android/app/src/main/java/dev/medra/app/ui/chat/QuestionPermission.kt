package dev.medra.app.ui.chat

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import dev.medra.app.questions.QuestionWatch
import dev.medra.app.reminders.Reminders

/**
 * The first time an agent asks something in a conversation, the phone asks once for permission to post notifications, so
 * the next question can reach the person while they are elsewhere. It is asked with the system's dialog, at a moment
 * that explains it, and never again after that: a No is respected and the questions stay in the conversation.
 */
@Composable
internal fun QuestionPermission(asking: Boolean) {
  val context = LocalContext.current
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
  LaunchedEffect(asking) {
    if (!asking || !QuestionWatch.settings.askPermission || Build.VERSION.SDK_INT < 33 || Reminders.canNotify(context)) return@LaunchedEffect
    val prefs = context.getSharedPreferences("medra_questions_permission", Context.MODE_PRIVATE)
    if (prefs.getBoolean("asked", false)) return@LaunchedEffect
    prefs.edit().putBoolean("asked", true).apply()
    runCatching { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
  }
}
