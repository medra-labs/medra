package dev.medra.app

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import coil3.SingletonImageLoader
import dev.medra.app.data.Connection
import dev.medra.app.data.Updater
import dev.medra.app.theme.MedraTheme
import dev.medra.app.ui.render.LocalPictureFinder
import dev.medra.app.ui.render.pictureLoader
import dev.medra.app.ui.render.sessionPictureFinder
import dev.medra.app.ui.motion.ProvideMotion
import dev.medra.app.widgets.LaunchRequest
import dev.medra.app.widgets.MedraWidgetHost
import dev.medra.app.widgets.WidgetRefresh
import dev.medra.app.widgets.parseLaunch
import dev.medra.app.widgets.WidgetLaunch
import dev.medra.app.ui.apps.AppLaunch
import dev.medra.app.questions.QuestionWatch
import dev.medra.app.phone.PhoneQueue
import dev.medra.app.notifications.AgentNotices
import dev.medra.app.notifications.Push
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private var open by mutableStateOf<androidx.navigation3.runtime.NavKey?>(null)
  private var launch by mutableStateOf<LaunchRequest?>(null)
  /** When the system's home button was last pressed with Medra in front, which takes Medra back to its Today page. */
  private var homePressed by mutableStateOf<dev.medra.app.ui.home.HomePress?>(null)

  /** The conversation a question's notification opens, and when it was tapped, so a second tap opens it again. */
  private var question by mutableStateOf<Pair<String, Long>?>(null)

  private fun questionFrom(intent: Intent?): Pair<String, Long>? = QuestionWatch.conversationOf(intent)?.let { it to System.nanoTime() }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    // A notification's tap: the server hears it was opened (NoticeOutcomes).
    dev.medra.app.notifications.NoticeOutcomes.opened(this, intent)
    open = playerFrom(intent)
    launch = launchFrom(intent)
    questionFrom(intent)?.let {
      question = it
      // A notification about a phone action opens its conversation: what waits for the phone is done now (phone/PhoneQueue.kt).
      PhoneQueue.soon(this)
    }
    // As a launcher tells them apart: in front with the focus and not brought back from behind another app.
    if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
      val alreadyOnHome = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
      homePressed = dev.medra.app.ui.home.HomePress(System.nanoTime(), alreadyOnHome)
    }
  }

  /**
   * A link's tap: medra://chat, medra://today, one of Medra's places, or medra://app/<id>. An app never opens here: it is
   * handed to its own task (an older widget or notification may still point at this activity).
   */
  private fun launchFrom(intent: Intent?): LaunchRequest? {
    val launch = parseLaunch(intent?.dataString) ?: return null
    if (launch is WidgetLaunch.App) {
      AppLaunch.open(this, launch.id)
      return null
    }
    return LaunchRequest(launch, System.nanoTime())
  }

  override fun onStart() {
    super.onStart()
    // The widgets on Medra's own home are drawn while Medra is in front, and the background refresh follows how many widgets there are.
    MedraWidgetHost.start(this)
    WidgetRefresh.reconsider(applicationContext)
    // Coming to the front asks the server for a newer build once it is due, and probes the server again.
    Updater.shared()?.checkIfDue()
    Connection.shared().recheck()
    // Runs watched for questions are read again, in case the reads stopped while Medra was in the background.
    QuestionWatch.resume()
    // At start and on coming back to the front, what agents asked the phone to do while it could not is done now.
    PhoneQueue.soon(this)
    // What agents sent is fetched now and every minute while Medra is in front, and the push follows what the server says.
    AgentNotices.inFront(this, true)
    lifecycleScope.launch { Push.follow(this@MainActivity) }
  }

  override fun onResume() {
    super.onResume()
    // Back from the setting that lets Medra install apps: the update goes on if it was allowed.
    Updater.shared()?.permissionMaybeGiven()
  }

  override fun onStop() {
    super.onStop()
    AgentNotices.inFront(this, false)
    MedraWidgetHost.stop()
  }

  /** Another app's widget configuration screen answers here, since the host starts it for the activity. */
  @Deprecated("The widget host starts configuration screens with startActivityForResult")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    @Suppress("DEPRECATION")
    super.onActivityResult(requestCode, resultCode, data)
    if (requestCode == MedraWidgetHost.CONFIGURE_REQUEST) MedraWidgetHost.onConfigured?.invoke(resultCode == RESULT_OK)
  }

  private fun playerFrom(intent: Intent?): androidx.navigation3.runtime.NavKey? =
    intent?.getStringExtra("scenario")?.let { Player(it, intent.getIntExtra("step", -1)) } ?: intent?.getStringExtra("openui")?.let { Preview(it) }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    dev.medra.app.notifications.NoticeOutcomes.opened(this, intent)
    open = playerFrom(intent)
    launch = launchFrom(intent)
    question = questionFrom(intent)
    MedraWidgetHost.init(applicationContext)
    // Pictures from the web share one loader, with the disk cache the image settings ask for.
    SingletonImageLoader.setSafe { context -> pictureLoader(context) }

    // The keyboard is handled with insets (safeDrawingPadding in Navigation), so the window must not also move for it.
    // The manifest says the same, but a Galaxy S21 on Android 15 came up with adjust=pan anyway and shifted the whole
    // window up on top of the space the insets already made, so the bar sat far above the keyboard.
    window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
    enableEdgeToEdge()
    setContent {
      MedraTheme { CompositionLocalProvider(LocalPictureFinder provides sessionPictureFinder) { ProvideMotion { Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation(open, launch, homePressed, question) } } } }
    }
  }
}
