package dev.medra.app.ui.fields

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.speech.RecognizerIntent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class MicShownTest {
  private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

  /** The microphone is drawn only when voice is on and the phone has an app that answers the speech dialog. */
  @Test
  fun the_microphone_shows_only_when_voice_is_on_and_the_phone_can_dictate() {
    for (voice in listOf(true, false)) assertEquals("no recognizer, voice=$voice", false, micShown(voice, context))

    val recognizer = ComponentName("com.example.speech", "com.example.speech.Listen")
    shadowOf(context.packageManager).apply {
      addActivityIfNotPresent(recognizer)
      addIntentFilterForActivity(recognizer, IntentFilter(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }
    assertEquals(true, micShown(true, context))
    assertEquals(false, micShown(false, context))
  }
}
