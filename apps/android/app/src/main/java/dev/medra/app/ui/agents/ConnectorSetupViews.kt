package dev.medra.app.ui.agents

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.Connector
import dev.medra.app.data.SetupField
import dev.medra.app.data.SetupGuide
import dev.medra.app.ui.components.CopyButton
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.toneColor

/** How long a copied value shows its check. */
private const val COPIED_MILLIS = 2_000

/** What each kind of setup needs, in a line, for the catalog and a connector's card. One entry per kind the server knows. */
@StringRes
fun setupLine(kind: String): Int =
  when (kind) {
    "none" -> R.string.setup_none
    "sign_in" -> R.string.setup_sign_in
    "own_client" -> R.string.setup_own_client
    "token" -> R.string.setup_token
    "headers" -> R.string.setup_headers
    "env" -> R.string.setup_env
    else -> R.string.setup_unknown
  }

/** The name of a way to set it up, for picking between the ways an entry offers. */
@StringRes
fun setupWay(kind: String): Int =
  when (kind) {
    "sign_in" -> R.string.setup_way_sign_in
    "own_client" -> R.string.setup_way_own_client
    "token" -> R.string.setup_way_token
    "headers" -> R.string.setup_way_headers
    "env" -> R.string.setup_way_env
    else -> R.string.setup_way_none
  }

/**
 * Why a connector is where it is and what to do, from the server's reason. Null when the reason says nothing the state
 * does not already say, or when the server's own words are the best there is (an error).
 */
@StringRes
fun reasonLine(reason: String?): Int? =
  when (reason) {
    "missing" -> R.string.connector_reason_missing
    "refused" -> R.string.connector_reason_refused
    "unknown_client" -> R.string.connector_reason_unknown_client
    "no_key" -> R.string.connector_reason_no_key
    "no_public_url" -> R.string.connector_reason_no_public_url
    "unreachable" -> R.string.connector_reason_unreachable
    "timeout" -> R.string.connector_reason_timeout
    "not_found" -> R.string.connector_reason_not_found
    else -> null
  }

/**
 * A guide to set a connector up, inside the app: its words, then numbered steps. A step that opens a page has a link that
 * opens it over Medra; a step with one of the server's addresses to paste (the callback URL) shows it whole with a copy
 * button. [open] says whether the steps show at first; a line opens and folds them.
 */
@Composable
fun GuideView(guide: SetupGuide, language: String, open: Boolean, tag: String) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  var shown by remember(guide.id) { mutableStateOf(open) }
  Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { shown = !shown }.padding(horizontal = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      lucide("list-checks")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      Text(guide.titleIn(language), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      lucide(if (shown) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    }
    Disclosure(shown) {
      Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        guide.introIn(language)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
        guide.steps.forEachIndexed { index, step ->
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
              Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(step.textIn(language), style = MaterialTheme.typography.bodyMedium)
              if (step.copies != null) {
                val value = step.copy
                if (value != null) {
                  Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainer).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(value, Modifier.weight(1f).padding(vertical = 10.dp).testTag("$tag-copy-$index"), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    CopyButton(value, COPIED_MILLIS)
                  }
                } else {
                  Meta(stringResource(R.string.guide_no_public_url), color = toneColor(Tone.Warn))
                }
              }
              step.link?.let { link ->
                Row(
                  Modifier.clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { openSignIn(context, link) }.padding(horizontal = 4.dp, vertical = 6.dp).testTag("$tag-link-$index"),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(step.linkIn(language) ?: stringResource(R.string.guide_open), style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                  lucide("external-link")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
                }
              }
            }
          }
        }
        guide.docs?.let { docs ->
          Row(
            Modifier.clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { openSignIn(context, docs) }.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(stringResource(R.string.guide_docs), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            lucide("external-link")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
          }
        }
      }
    }
  }
}

/** The ways an entry or a connector can be set up, as choices in a row: chosen is the fill tone. */
@Composable
fun SetupWays(kind: String, alternatives: List<String>, tag: String, onPick: (String) -> Unit) {
  if (alternatives.isEmpty()) return
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(stringResource(R.string.setup_way))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      (listOf(kind) + alternatives).distinct().forEach { way -> WayChip(stringResource(setupWay(way)), way == kind, "$tag-$way") { onPick(way) } }
    }
  }
}

@Composable
private fun WayChip(label: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val fill by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, LocalMotion.current.open(), label = "way")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurfaceVariant, LocalMotion.current.open(), label = "wayInk")
  Box(Modifier.height(36.dp).clip(CircleShape).background(fill).selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp).testTag(tag), contentAlignment = Alignment.Center) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
  }
}

/**
 * The fields a setup asks for. A secret one is typed hidden, with an eye to show it, and once the server keeps one it says
 * so instead of showing it: the value never comes back. A field with choices is a row of choices. What is typed is only in
 * [values] until it is sent.
 */
@Composable
fun SetupFields(fields: List<SetupField>, values: Map<String, String>, language: String, tag: String, onChange: (String, String) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    fields.forEach { field ->
      val value = values[field.name] ?: ""
      if (field.choices.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Meta(field.labelIn(language))
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val current = value.ifEmpty { field.value ?: field.default.orEmpty() }
            field.choices.forEach { choice -> WayChip(choice, choice == current, "$tag-${field.name}-$choice") { onChange(field.name, choice) } }
          }
        }
      } else {
        SecretField(field, value, language, "$tag-${field.name}") { onChange(field.name, it) }
      }
      field.aboutIn(language)?.let { Meta(it, Modifier.padding(start = 4.dp)) }
    }
  }
}

@Composable
private fun SecretField(field: SetupField, value: String, language: String, tag: String, onChange: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  var visible by remember { mutableStateOf(false) }
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  val label = field.labelIn(language)
  val hint =
    when {
      field.inSettings -> stringResource(R.string.setup_in_settings)
      field.refused -> stringResource(R.string.setup_refused_hint)
      field.secret && field.set -> stringResource(R.string.setup_kept)
      else -> field.placeholder ?: field.default.orEmpty()
    }
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    // A refused value says so on its label, in the danger tone, while it is the one kept; typing a new one replaces it.
    val named = if (field.required) label else stringResource(R.string.setup_optional, label)
    if (field.refused && value.isEmpty()) Meta(stringResource(R.string.setup_field_refused, named), Modifier.testTag("$tag-refused"), color = toneColor(Tone.Danger))
    else Meta(named)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
        if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.outline)
        BasicTextField(
          value,
          { onChange(it.replace("\n", "")) },
          Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = label },
          textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = if (field.secret) FontFamily.Monospace else null),
          cursorBrush = SolidColor(colors.onSurface),
          singleLine = true,
          visualTransformation = if (field.secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
          keyboardOptions = KeyboardOptions(keyboardType = if (field.secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = false),
          interactionSource = source,
        )
      }
      if (field.secret) {
        val say = stringResource(if (visible) R.string.setup_hide else R.string.setup_show)
        Box(Modifier.size(44.dp).clip(CircleShape).pressTone(CircleShape) { visible = !visible }.semantics { contentDescription = say }, contentAlignment = Alignment.Center) {
          lucide(if (visible) "eye-off" else "eye")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
        }
      } else {
        Box(Modifier.width(14.dp))
      }
    }
  }
}

/** Whether what was typed is enough to send: every required field typed now or already kept, and something new typed. */
fun readyToSend(fields: List<SetupField>, values: Map<String, String>): Boolean =
  values.values.any { it.isNotBlank() } && fields.all { !it.required || it.set || it.default != null || !values[it.name].isNullOrBlank() || it.value != null }

/** The words for a connector's state when it needs setting up, and the outcome tone for each reason. */
@Composable
fun setupTone(connector: Connector) = if (connector.reason in setOf("refused", "unknown_client", "no_key")) toneColor(Tone.Danger) else toneColor(Tone.Warn)
