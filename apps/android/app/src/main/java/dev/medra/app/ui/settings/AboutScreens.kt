package dev.medra.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.LibraryGroup
import dev.medra.app.data.ModelsClient
import dev.medra.app.data.ModelsListing
import dev.medra.app.data.PhotoCredit
import dev.medra.app.data.groupedLibraries
import dev.medra.app.data.librariesOf
import dev.medra.app.data.photoCreditsOf
import dev.medra.app.learning.SignalKind
import dev.medra.app.settings.CreditsSettings
import dev.medra.app.settings.WelcomeSettings
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import dev.medra.app.ui.connection.ModelLine
import dev.medra.app.ui.connection.modelText
import dev.medra.app.ui.connection.rememberModelLine
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.learning.permissionName
import dev.medra.app.ui.learning.signalName
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The text of an asset, or null when the build did not put it there. */
internal fun readAsset(context: Context, path: String): String? =
  runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

/** A page of Acerca de: the back arrow when the rule gives it one, the title, a line under it, then [content]. */
@Composable
private fun AboutPage(screen: TopBackScreen, title: String, hint: String, onBack: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    TopBack(screen, onBack, Modifier.padding(top = 8.dp))
    Text(title, Modifier.padding(start = 8.dp, top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
    Text(hint, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    content()
    Box(Modifier.heightIn(min = 24.dp))
  }
}

@Composable
private fun SectionHeading(text: String) {
  Text(text, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 6.dp).semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp), content = content)
}

/** A plain line of a card: text to read, with room round it. */
@Composable
private fun CardLine(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
}

private fun openLink(context: Context, url: String) {
  runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * Créditos: the third-party libraries by group, as the Licensee plugin read them at build time, each group opening in place
 * to its libraries and licences; Lucide's licence; the fonts; and the photos and the map of the examples.
 */
@Composable
fun CreditsScreen(onBack: () -> Unit, modifier: Modifier = Modifier, settings: CreditsSettings = CreditsSettings()) {
  val context = LocalContext.current
  val groups by produceState<List<LibraryGroup>?>(null) {
    value = withContext(Dispatchers.IO) { groupedLibraries(librariesOf(readAsset(context, settings.librariesAsset))) }
  }
  val icons by produceState<String?>(null) { value = withContext(Dispatchers.IO) { readAsset(context, settings.iconsLicenceAsset) } }
  val photos by produceState<List<PhotoCredit>>(emptyList()) { value = withContext(Dispatchers.IO) { photoCreditsOf(readAsset(context, settings.photoCreditsAsset)) } }
  AboutPage(TopBackScreen.Credits, stringResource(R.string.credits_title), stringResource(R.string.credits_hint), onBack, modifier) {
    SectionHeading(stringResource(R.string.credits_libraries))
    val list = groups
    when {
      list == null -> Unit
      list.isEmpty() -> SectionCard { CardLine(stringResource(R.string.credits_libraries_none)) }
      else -> {
        Meta(stringResource(R.string.credits_libraries_count, list.sumOf { it.libraries.size }, list.size), Modifier.padding(start = 8.dp, bottom = 6.dp))
        SectionCard(Modifier.testTag("credits-libraries")) { list.forEach { LibraryGroupRow(it) } }
      }
    }

    SectionHeading(stringResource(R.string.credits_icons))
    SectionCard {
      var open by rememberSaveable { mutableStateOf(false) }
      CardLine(stringResource(R.string.credits_icons_line))
      if (icons != null) {
        MedraButton({ open = !open }, Modifier.padding(start = 6.dp, bottom = 4.dp).testTag("credits-icons-licence"), label = stringResource(if (open) R.string.credits_hide_licence else R.string.credits_show_licence), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
        Disclosure(open) {
          Text(icons.orEmpty().trim(), Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }

    SectionHeading(stringResource(R.string.credits_fonts))
    SectionCard { CardLine(stringResource(R.string.credits_fonts_line)) }

    SectionHeading(stringResource(R.string.credits_photos))
    SectionCard(Modifier.testTag("credits-photos")) {
      CardLine(stringResource(R.string.credits_photos_line))
      photos.forEach { p ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(stringResource(R.string.credits_photo, p.file, p.licence), style = MaterialTheme.typography.bodyMedium)
          Meta(p.author)
        }
      }
      CardLine(stringResource(R.string.credits_map))
    }
  }
}

/** One group of libraries: its name, how many and their licences; a tap opens it in place to each library and a link to each licence. */
@Composable
private fun LibraryGroupRow(group: LibraryGroup) {
  val context = LocalContext.current
  val colors = MaterialTheme.colorScheme
  var open by rememberSaveable(group.group) { mutableStateOf(false) }
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button) { open = !open }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("library:${group.group}"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(group.group, style = MaterialTheme.typography.bodyLarge)
        Meta(pluralStringResource(R.plurals.credits_group_count, group.libraries.size, group.libraries.size) + " · " + group.licences.joinToString(", ") { it.first })
      }
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    }
    Disclosure(open) {
      Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        group.libraries.forEach { lib -> Meta(listOfNotNull(lib.name?.takeIf { it.isNotBlank() } ?: lib.artifactId, lib.version.ifBlank { null }).joinToString(" · ")) }
        group.licences.filter { it.second.isNotBlank() }.forEach { (name, url) ->
          MedraButton({ openLink(context, url) }, label = stringResource(R.string.credits_open_licence) + ": " + name, icon = "external-link", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
        }
      }
    }
  }
}

/**
 * Privacidad: what stays on the phone, what goes to the person's own server and what goes to the model's provider, with
 * the server and the model it uses now; the signals, each off until allowed; and what leaves for anywhere else. Every
 * line is a string resource, written from what the code does (docs/DECISIONS.md, "Credits and privacy in Acerca de").
 */
@Composable
fun PrivacyScreen(
  onBack: () -> Unit,
  onLearning: () -> Unit,
  modifier: Modifier = Modifier,
  connection: Connection = remember { Connection.shared() },
  readModels: suspend () -> ModelsListing? = { ModelsClient(connection).list() },
  modelRole: String = WelcomeSettings().modelRole,
) {
  val reach by connection.state.collectAsStateWithLifecycle()
  val server = remember(reach) { connection.server() }
  val model = rememberModelLine(reach, modelRole, readModels)
  AboutPage(TopBackScreen.Privacy, stringResource(R.string.privacy_title), stringResource(R.string.privacy_hint), onBack, modifier) {
    SectionHeading(stringResource(R.string.privacy_phone))
    SectionCard { stringArrayResource(R.array.privacy_phone_items).forEach { CardLine(it) } }

    SectionHeading(stringResource(R.string.privacy_server))
    SectionCard(Modifier.testTag("privacy-server")) {
      server?.let { Meta(stringResource(R.string.privacy_server_now, it.url), Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
      stringArrayResource(R.array.privacy_server_items).forEach { CardLine(it) }
    }

    SectionHeading(stringResource(R.string.privacy_model))
    SectionCard(Modifier.testTag("privacy-model")) {
      when (model) {
        null -> Unit
        ModelLine.Reading -> StatusText(modelText(model), Modifier.padding(horizontal = 14.dp, vertical = 8.dp), working = true, style = MaterialTheme.typography.labelSmall)
        else -> Meta(modelText(model), Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
      }
      stringArrayResource(R.array.privacy_model_items).forEach { CardLine(it) }
    }

    SectionHeading(stringResource(R.string.privacy_signals))
    SectionCard(Modifier.testTag("privacy-signals")) {
      CardLine(stringResource(R.string.privacy_signals_line))
      SignalKind.entries.forEach { kind ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(stringResource(signalName(kind)), style = MaterialTheme.typography.bodyMedium)
          Meta(if (kind.permission == dev.medra.app.learning.PhonePermission.None) stringResource(R.string.privacy_signal_inside) else stringResource(R.string.privacy_signal_off, stringResource(permissionName(kind.permission.id))))
        }
      }
      MedraButton(onLearning, Modifier.padding(start = 6.dp, top = 4.dp, bottom = 4.dp), label = stringResource(R.string.privacy_open_learning), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
    }

    SectionHeading(stringResource(R.string.privacy_elsewhere))
    SectionCard {
      CardLine(stringResource(R.string.privacy_elsewhere_line))
      stringArrayResource(R.array.privacy_elsewhere_items).forEach { CardLine("· $it") }
    }
  }
}
