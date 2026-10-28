package dev.medra.app.ui.render

import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * The one way Medra puts a view it made itself into Compose (a part's WebView, a system widget's host view): the view
 * shown is always [view]. `AndroidView` calls its factory once per place, so a view made again for the same place (a
 * part whose HTML changed, a widget given another id) was never shown: the old one stayed, and a WebView stayed after it
 * was destroyed, blank. On Jose's phone Tu día drew its last kept screen first and then the server's newer one, and its
 * card stayed empty. Keyed by the view, a new one replaces the old in its place. A view still inside an old parent is
 * taken out of it first.
 */
@Composable
fun <T : View> HostedView(view: T, modifier: Modifier = Modifier, update: (T) -> Unit = {}) {
  key(view) {
    AndroidView(factory = { (view.parent as? ViewGroup)?.removeView(view); view }, modifier = modifier, update = update)
  }
}
