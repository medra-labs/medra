package dev.medra.app.ui.connection

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.PairResult
import dev.medra.app.data.Pairing
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.basic.FormText
import kotlinx.coroutines.launch

/** What the screen says under the fields. */
private data class PairNote(@StringRes val text: Int, val working: Boolean = false, val error: Boolean = false)

/** Which note a pairing result gets. */
@StringRes
internal fun pairResultText(result: PairResult): Int =
  when (result) {
    is PairResult.Paired -> R.string.pair_done
    PairResult.BadAddress -> R.string.pair_bad_address
    PairResult.WrongCode -> R.string.pair_wrong_code
    PairResult.NoAnswer -> R.string.pair_no_answer
  }

/** The name the server lists this phone under: the one the person gave it, or its model. */
internal fun deviceName(context: Context): String =
  runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty().ifBlank { "Android" }

/**
 * Connect with your Medra: the person pairs the phone with their own server, by scanning the QR that
 * `python -m medra.pair` shows or by typing its address and code. It also shows which server the phone uses, and lets
 * the person disconnect from it.
 */
@Composable
fun PairScreen(onDone: () -> Unit, modifier: Modifier = Modifier, url: String? = null, code: String? = null) {
  val context = LocalContext.current
  val connection = remember { Connection.shared() }
  val scope = rememberCoroutineScope()
  val reach by connection.state.collectAsStateWithLifecycle()
  var address by rememberSaveable { mutableStateOf(url ?: connection.server()?.url.orEmpty()) }
  var typed by rememberSaveable { mutableStateOf(code.orEmpty()) }
  var note by remember { mutableStateOf<PairNote?>(null) }
  var paired by remember { mutableStateOf(connection.paired()) }
  // A change of [reach] after pairing or disconnecting redraws what the screen says about the server.
  val current = remember(reach, paired) { connection.server() }

  fun connect(withAddress: String, withCode: String) {
    if (note?.working == true) return
    note = PairNote(R.string.pair_connecting, working = true)
    scope.launch {
      val result = Pairing.pair(withAddress, withCode, deviceName(context), connection.settings.pairPath)
      note = PairNote(pairResultText(result), error = result !is PairResult.Paired)
      if (result is PairResult.Paired) {
        connection.pair(result.server)
        paired = true
        onDone()
      }
    }
  }

  fun scan() {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    runCatching {
      GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { barcode ->
          val invite = Pairing.invite(barcode.rawValue)
          if (invite == null) note = PairNote(R.string.pair_bad_address, error = true)
          else {
            address = invite.url
            typed = invite.code
            connect(invite.url, invite.code)
          }
        }
        .addOnFailureListener { note = PairNote(R.string.pair_scan_failed, error = true) }
    }.onFailure { note = PairNote(R.string.pair_scan_failed, error = true) }
  }

  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp))
    Text(stringResource(R.string.pair_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (current != null) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Meta(stringResource(if (paired) R.string.pair_connected_to else R.string.pair_dev_address, current.url), Modifier.weight(1f))
        if (paired) {
          MedraButton(
            onClick = {
              scope.launch {
                // The server forgets this phone's token first, when it can be reached; the phone forgets the server either way.
                connection.request("DELETE", "/devices/me")
                connection.unpair()
                paired = false
                note = null
              }
            },
            label = stringResource(R.string.pair_forget),
            variant = ButtonVariant.Ghost,
            size = ButtonSize.Sm,
          )
        }
      }
    }
    MedraButton(onClick = ::scan, label = stringResource(R.string.pair_scan), icon = "scan-qr-code", variant = ButtonVariant.Outline)
    FormText(stringResource(R.string.pair_address), address) { address = it }
    FormText(stringResource(R.string.pair_code), typed) { typed = it }
    MedraButton(onClick = { connect(address, typed) }, label = stringResource(R.string.pair_connect), enabled = address.isNotBlank() && typed.isNotBlank())
    val n = note
    AnimatedVisibility(n != null, enter = disclosureIn(), exit = disclosureOut()) {
      if (n != null) StatusText(stringResource(n.text), working = n.working, error = n.error, style = MaterialTheme.typography.labelMedium)
    }
  }
}
