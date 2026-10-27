package dev.medra.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.phone.screen.ScreenControl
import dev.medra.app.phone.screen.ShizukuAccess
import dev.medra.app.phone.screen.ShizukuFix
import dev.medra.app.phone.screen.ShizukuStatus
import dev.medra.app.settings.ScreenDriverSettings
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import dev.medra.app.ui.feedback.scrollIndicator

/** The label of the button that fixes [fix], or null when there is nothing to do. */
fun fixLabel(fix: ShizukuFix): Int? = when (fix) {
  ShizukuFix.Install -> R.string.shizuku_fix_install
  ShizukuFix.Start -> R.string.shizuku_fix_start
  ShizukuFix.Allow -> R.string.shizuku_fix_allow
  ShizukuFix.None -> null
}

/**
 * Usar apps, from Ajustes: the person's switch for letting agents use the phone's screen, and where Shizuku is, with the
 * step that fixes it and a button that takes it.
 */
@Composable
fun PhoneControlScreen(onBack: () -> Unit, modifier: Modifier = Modifier, settings: ScreenDriverSettings = ScreenDriverSettings()) {
  val context = LocalContext.current
  val on by ScreenControl.flow(context).collectAsStateWithLifecycle()
  var status by remember { mutableStateOf(ShizukuAccess.status(context, settings)) }
  // Shizuku is started and allowed outside Medra: read it again whenever the person comes back.
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { status = ShizukuAccess.status(context, settings) }
  PhoneControlContent(
    on = on == true,
    status = status,
    onSwitch = { ScreenControl.set(context, it) },
    onFix = {
      when (status.fix) {
        ShizukuFix.Install -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(settings.shizukuDownloadUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        ShizukuFix.Start -> context.packageManager.getLaunchIntentForPackage(settings.shizukuPackage)?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        ShizukuFix.Allow -> ShizukuAccess.request { status = ShizukuAccess.status(context, settings) }
        ShizukuFix.None -> Unit
      }
    },
    onBack = onBack,
    modifier = modifier,
  )
}

@Composable
fun PhoneControlContent(on: Boolean, status: ShizukuStatus, onSwitch: (Boolean) -> Unit, onFix: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp)) {
    TopBack(TopBackScreen.PhoneControl, onBack, Modifier.padding(top = 8.dp))
    Text(stringResource(R.string.phone_control_title), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineMedium)
    SettingsGroup(null) {
      SwitchSetting(stringResource(R.string.phone_control_switch), on, onSwitch, icon = "hand", switchTag = "phone-control:on")
    }
    SettingsGroup(stringResource(R.string.shizuku_heading)) {
      val label = fixLabel(status.fix)
      SettingRow(
        stringResource(status.title),
        Modifier.testTag("shizuku:${status.wire}"),
        icon = if (status == ShizukuStatus.Ready) "circle-check" else "circle-alert",
        value = stringResource(status.step),
        trailing = label?.let { { MedraButton(onFix, label = stringResource(it), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("shizuku:fix")) } },
      )
    }
  }
}
