package dev.medra.app

import android.content.Intent
import android.os.Bundle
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
import dev.medra.app.theme.MedraTheme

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

    enableEdgeToEdge()
    setContent {
      MedraTheme { Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation(open) } }
    }
  }
}
