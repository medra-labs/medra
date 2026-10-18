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
import dev.medra.app.theme.MedraTheme
import dev.medra.app.ui.render.LocalPictureFinder
import dev.medra.app.ui.render.pictureLoader
import dev.medra.app.ui.render.sessionPictureFinder
import dev.medra.app.ui.motion.ProvideMotion

class MainActivity : ComponentActivity() {
  private var open by mutableStateOf<androidx.navigation3.runtime.NavKey?>(null)

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    open = playerFrom(intent)
  }

  private fun playerFrom(intent: Intent?): androidx.navigation3.runtime.NavKey? =
    intent?.getStringExtra("scenario")?.let { Player(it, intent.getIntExtra("step", -1)) } ?: intent?.getStringExtra("openui")?.let { Preview(it) }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    open = playerFrom(intent)
    // Pictures from the web share one loader, with the disk cache the image settings ask for.
    SingletonImageLoader.setSafe { context -> pictureLoader(context) }

    // The keyboard is handled with insets (safeDrawingPadding in Navigation), so the window must not also move for it.
    // The manifest says the same, but a Galaxy S21 on Android 15 came up with adjust=pan anyway and shifted the whole
    // window up on top of the space the insets already made, so the bar sat far above the keyboard.
    window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
    enableEdgeToEdge()
    setContent {
      MedraTheme { CompositionLocalProvider(LocalPictureFinder provides sessionPictureFinder) { ProvideMotion { Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation(open) } } } }
    }
  }
}
