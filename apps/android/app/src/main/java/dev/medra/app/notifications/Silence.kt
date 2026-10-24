package dev.medra.app.notifications

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.medra.app.R
import dev.medra.app.data.SourceAnswer
import dev.medra.app.settings.NoticeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** What the confirmation says once "Silenciar esto" was tapped: silenced, with the name the server gave it, or not. */
sealed interface Silenced {
  data class Done(val name: String) : Silenced
  data object Failed : Silenced
}

/** The answer to a switch read as the confirmation. A source the server no longer has is silenced by the phone's own step. */
fun silencedOf(answer: SourceAnswer, fallbackName: String): Silenced =
  when (answer) {
    is SourceAnswer.Done -> if (!answer.source.on) Silenced.Done(answer.source.name) else Silenced.Failed
    SourceAnswer.Gone -> Silenced.Done(fallbackName)
    SourceAnswer.Failed -> Silenced.Failed
  }

/**
 * "Silenciar esto" on every notification Medra posts: it turns off the notification's own source through the same switch
 * as the Notifications screen (NoticeSources.switch), then replaces the notification with what happened.
 */
object Silence {
  private const val EXTRA_SOURCE = "source"
  private const val EXTRA_TAG = "tag"
  private const val EXTRA_CODE = "code"
  private const val EXTRA_CHANNEL = "channel"
  private const val EXTRA_NAME = "name"
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** The action for a notification posted with [tag] and [code] on [channel] that came from [source]. */
  fun action(context: Context, source: String, tag: String?, code: Int, channel: String, name: String, notice: String? = null): NotificationCompat.Action {
    val intent = Intent(context, SilenceReceiver::class.java)
      .setAction("dev.medra.app.SILENCE.$source")
      .putExtra(EXTRA_SOURCE, source)
      .putExtra(EXTRA_TAG, tag)
      .putExtra(EXTRA_CODE, code)
      .putExtra(EXTRA_CHANNEL, channel)
      .putExtra(EXTRA_NAME, name)
      .putExtra(NoticeOutcomes.EXTRA_ID, notice)
    val pending = PendingIntent.getBroadcast(context, (source + code).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    return NotificationCompat.Action.Builder(0, context.getString(R.string.silence_this), pending).build()
  }

  fun handle(context: Context, intent: Intent, done: () -> Unit, settings: NoticeSettings = NoticeSettings()) {
    val source = intent.getStringExtra(EXTRA_SOURCE)
    if (source.isNullOrBlank()) return done()
    val app = context.applicationContext
    // The person muted this notification's source from it: the server's gate hears it (NoticeOutcomes).
    NoticeOutcomes.record(app, intent.getStringExtra(NoticeOutcomes.EXTRA_ID), NoticeOutcome.Muted)
    scope.launch {
      try {
        val answer = runCatching { NoticeSources.switch(app, source, on = false) }.getOrDefault(SourceAnswer.Failed)
        confirm(app, silencedOf(answer, intent.getStringExtra(EXTRA_NAME).orEmpty()), intent.getStringExtra(EXTRA_TAG), intent.getIntExtra(EXTRA_CODE, 0), intent.getStringExtra(EXTRA_CHANNEL) ?: AgentNotices.CHANNEL_QUIET, settings)
      } finally {
        done()
      }
    }
  }

  /** The notification, replaced in place by what happened: a quiet line that goes after a few seconds, or why it did not. */
  private fun confirm(context: Context, silenced: Silenced, tag: String?, code: Int, channel: String, settings: NoticeSettings) {
    val builder = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_stat_medra).setSilent(true).setAutoCancel(true).setOnlyAlertOnce(true)
    when (silenced) {
      is Silenced.Done -> builder
        .setContentTitle(context.getString(R.string.silenced_title, silenced.name))
        .setContentText(context.getString(R.string.silenced_text))
        .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.silenced_text)))
        .setTimeoutAfter(settings.silencedSeconds * 1000L)
      Silenced.Failed -> builder
        .setContentTitle(context.getString(R.string.silence_failed_title))
        .setContentText(context.getString(R.string.silence_failed_text))
        .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.silence_failed_text)))
    }
    runCatching { NotificationManagerCompat.from(context).notify(tag, code, builder.build()) }
  }
}

/** "Silenciar esto" was tapped: only Medra's own notification reaches it. */
class SilenceReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val pending = goAsync()
    Silence.handle(context, intent, done = { pending.finish() })
  }
}
