package dev.medra.app.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.ChatFile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * On the emulator at density 480, four files filled the tray above the bar and the fifth one's refusal ("Esta
 * conversación ya tiene 4 archivos, el máximo.") sat under them, out of sight. The tray now follows its newest chip.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class WaitingFilesUiTest {
  @get:Rule val rule = createComposeRule()

  private val files = listOf("Gastos octubre.xlsx", "Escaneo recibo.pdf", "Informe agua octubre.pdf", "Plan de entrenos.docx")
    .mapIndexed { i, name -> ChatFile("f$i", name, name.substringAfterLast('.'), 4_000L + i, note = if (i == 1) "Parece un escaneo: no tiene texto que se pueda leer." else null) }

  @Test
  fun aRefusalOfTheNewestFileIsInSightUnderAFullTray() {
    var uploads by mutableStateOf(listOf(Upload(1, "Viaje Lisboa.pptx", "pptx", progress = 0f)))
    rule.setContent { MaterialTheme { WaitingFiles(files, uploads, onRemove = {}, onDismiss = {}) } }
    rule.onNodeWithText("Viaje Lisboa.pptx").assertIsDisplayed()
    uploads = listOf(uploads.single().copy(error = "Esta conversación ya tiene 4 archivos, el máximo."))
    rule.waitForIdle()
    rule.onNodeWithText("Esta conversación ya tiene 4 archivos, el máximo.").assertIsDisplayed()
  }
}
