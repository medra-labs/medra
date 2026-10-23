package dev.medra.app.ui.chat

import android.text.format.Formatter
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.ChatFile
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.toneColor

/** A file on its way to the server: how much of it went (null while that is not known), or the server's refusal. */
data class Upload(val key: Long, val name: String, val type: String, val progress: Float? = null, val error: String? = null)

/** A file's kind from its name, or its media type when the name has no extension: what its chip's icon follows. */
fun fileKind(name: String, mime: String?): String {
  val ext = name.substringAfterLast('.', "").lowercase()
  if (ext.isNotEmpty() && ext != name.lowercase()) return ext
  return when (mime) {
    "application/pdf" -> "pdf"
    "text/csv", "text/comma-separated-values" -> "csv"
    "text/markdown" -> "md"
    "text/plain" -> "txt"
    else -> mime?.substringAfterLast('.')?.substringAfterLast('/').orEmpty()
  }
}

/**
 * The files as they show while some wait for their Undo ([hidden]): one that waits to go with the next message leaves
 * the screen, and one sent with an earlier message stays where it is, struck through, as it will be once it is gone.
 */
fun filesShown(files: List<ChatFile>, hidden: Set<String>, turns: Int): List<ChatFile> =
  files.mapNotNull { file ->
    when {
      file.id !in hidden -> file
      file.at >= turns -> null
      else -> file.copy(removed = true)
    }
  }

/** The files a turn's message was sent with, or, for [at] past the last turn, those that wait for the next message. */
fun filesAt(files: List<ChatFile>, at: Int): List<ChatFile> = files.filter { if (at < 0) false else it.at == at }

/** The files that wait for the next message: sent to the server, not yet with a message. */
fun filesWaiting(files: List<ChatFile>, turns: Int): List<ChatFile> = files.filter { it.at >= turns && !it.removed }

/**
 * A file of the conversation: the icon of its kind, its name and size, and, when it could not be read whole, what the
 * server says about it (in the warning tone when the agent cannot read it at all). [onRemove] takes it out, with Undo;
 * one taken out is struck through and quiet.
 */
@Composable
fun FileChip(file: ChatFile, modifier: Modifier = Modifier, onRemove: (() -> Unit)? = null) {
  val context = LocalContext.current
  val size = Formatter.formatShortFileSize(context, file.size)
  val meta = if (file.removed) stringResource(R.string.attach_removed_meta, size) else size
  ChipFrame(file.type, file.name, modifier.alpha(if (file.removed) 0.55f else 1f), struck = file.removed, onRemove = onRemove?.takeUnless { file.removed }, removeLabel = stringResource(R.string.attach_remove, file.name)) {
    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    file.note?.takeUnless { file.removed }?.let { note ->
      Text(note, style = MaterialTheme.typography.labelSmall, color = if (file.readable) MaterialTheme.colorScheme.onSurfaceVariant else toneColor(Tone.Warn))
    }
  }
}

/** A file on its way: a line that fills as it goes, or, refused, the server's words in the danger tone and a way to close it. */
@Composable
fun UploadChip(upload: Upload, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val error = upload.error
  ChipFrame(upload.type, upload.name, modifier, struck = false, onRemove = if (error != null) onDismiss else null, removeLabel = stringResource(R.string.close)) {
    if (error != null) {
      Text(error, style = MaterialTheme.typography.labelSmall, color = toneColor(Tone.Danger))
    } else {
      val progress = upload.progress
      if (progress == null) {
        StatusText(stringResource(R.string.attach_sending), working = true, style = MaterialTheme.typography.labelSmall)
      } else {
        val motion = LocalMotion.current
        val shown by animateFloatAsState(progress, tween(if (motion.reduced) 0 else 200), label = "upload")
        Text(stringResource(R.string.attach_sending_share, (progress * 100).toInt()), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        // A tray with a fill: how much of the file went.
        val fill = colors.onSurface
        val tray = colors.surfaceContainerHighest
        Box(
          Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).drawBehind {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(tray, cornerRadius = r)
            drawRoundRect(fill, size = Size(size.width * shown, size.height), cornerRadius = r)
          },
        )
      }
    }
  }
}

@Composable
private fun ChipFrame(
  type: String,
  name: String,
  modifier: Modifier,
  struck: Boolean,
  onRemove: (() -> Unit)?,
  removeLabel: String,
  under: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val settings = LocalChatSettings.current
  Row(
    modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant).padding(start = 12.dp, end = if (onRemove != null) 2.dp else 14.dp, top = 8.dp, bottom = 8.dp).animateContentSize(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    lucide(settings.fileIcons[type] ?: settings.fileIcon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    Column(Modifier.weight(1f, fill = false)) {
      FadingText(name, style = MaterialTheme.typography.bodyMedium.copy(textDecoration = if (struck) TextDecoration.LineThrough else null))
      under()
    }
    if (onRemove != null) {
      Box(Modifier.size(40.dp).pressTone(CircleShape, onClick = onRemove).semantics { contentDescription = removeLabel; role = Role.Button }, contentAlignment = Alignment.Center) {
        lucide("x")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      }
    }
  }
}

/** The files that wait for the next message and those on their way, above the bar, newest last. */
@Composable
fun WaitingFiles(files: List<ChatFile>, uploads: List<Upload>, onRemove: (ChatFile) -> Unit, onDismiss: (Long) -> Unit, modifier: Modifier = Modifier) {
  if (files.isEmpty() && uploads.isEmpty()) return
  // Several files never push the bar down: past a third of the screen they scroll above it.
  val scroll = androidx.compose.foundation.rememberScrollState()
  val most = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp / 3
  // The newest chip is the one to see: a file on its way, or the server's refusal of it, never hidden under the others.
  val count = files.size + uploads.size
  val refused = uploads.count { it.error != null }
  androidx.compose.runtime.LaunchedEffect(count, refused) {
    // The end follows the newest chip while it grows into place (its words arrive with a change of size), until the
    // next file or refusal.
    androidx.compose.runtime.snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) }
  }
  Column(
    modifier.fillMaxWidth().heightIn(max = most).verticalScroll(scroll),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    horizontalAlignment = Alignment.End,
  ) {
    files.forEach { file -> FileChip(file, onRemove = { onRemove(file) }) }
    uploads.forEach { upload -> UploadChip(upload, onDismiss = { onDismiss(upload.key) }) }
  }
}

/** The files a message was sent with, on the person's side above their bubble. */
@Composable
fun SentFiles(files: List<ChatFile>, onRemove: ((ChatFile) -> Unit)?, modifier: Modifier = Modifier) {
  if (files.isEmpty()) return
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
    files.forEach { file -> FileChip(file, onRemove = onRemove?.let { remove -> { remove(file) } }) }
  }
}
