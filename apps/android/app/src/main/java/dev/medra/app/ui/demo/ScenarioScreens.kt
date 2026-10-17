package dev.medra.app.ui.demo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Piece
import dev.medra.app.contract.Scenario
import dev.medra.app.data.ScenarioLibrary
import dev.medra.app.ui.motion.OpenInPlace
import dev.medra.app.ui.motion.OpenOrigins
import dev.medra.app.ui.motion.ProvideOrigins
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.PageView
import dev.medra.app.ui.render.ScrollingPage
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.LocalRichLook
import dev.medra.app.ui.render.rich.sheetStatusAlpha
import dev.medra.app.ui.motion.ShimmerText
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import dev.medra.app.R

/** Every scenario of the contract, to open one and walk through it on the phone. */
@Composable
fun ScenarioListScreen(onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val scenarios by produceState<List<Scenario>>(emptyList()) { value = ScenarioLibrary.all(context) }
  Column(modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Scenarios", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      items(scenarios, key = { it.id }) { s ->
        Row(Modifier.fillMaxWidth().clickable { onOpen(s.id) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
            lucide(s.icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
          Column(Modifier.weight(1f)) {
            Text(s.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Meta("${s.steps.size} steps")
          }
        }
      }
    }
  }
}

/** One scenario, a page at a time. A tap on a piece jumps to the step it names, the arrows follow the tour. */
@Composable
fun ScenarioPlayer(id: String, startStep: Int, chrome: Boolean, onExit: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val scenario by produceState<Scenario?>(null) { value = ScenarioLibrary.all(context).firstOrNull { it.id == id } }
  val s = scenario ?: return
  var step by remember { mutableIntStateOf(if (startStep in s.steps.indices) startStep else s.tour.first()) }
  var showWhy by remember { mutableStateOf(false) }
  val origins = remember { OpenOrigins() }
  val current = s.steps[step]
  val pos = s.tour.indexOf(step)
  BackHandler { onExit() }
  Column(modifier.fillMaxSize()) {
    Box(Modifier.weight(1f)) {
      ProvideOrigins(origins) {
        ScrollingPage(current.page.blocks, go = { step = it; showWhy = false }, modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(top = 16.dp), key = step)
        // A card that was tapped grows into its page and folds back into the card; a page reached any other way rises and sinks.
        OpenInPlace(current.sheet, origins, onDismiss = { current.sheet?.let { step = it.close } }) { sheet, reveal, leaving ->
          Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              // The control sits on glass, so a photo under it shows through.
              lucide("x")?.let { Icon(it, stringResource(R.string.close), Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface.copy(alpha = LocalRichLook.current.glassVeil)).pressTone(CircleShape) { step = sheet.close }.padding(8.dp)) }
              // The shape comes first and says the page is being made until its parts start to arrive.
              Box(Modifier.graphicsLayer { alpha = sheetStatusAlpha(reveal(), leaving()) }) { ShimmerText(stringResource(R.string.making_page)) }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
              PageView(sheet.blocks, go = { step = it }, reveal = reveal, leaving = leaving, keepFirst = sheet.blocks.firstOrNull() is Piece.Photo)
            }
          }
        }
      }
    }
    if (chrome) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(current.caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
      if (showWhy && (current.why != null || current.trace != null)) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          current.why?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
          current.trace?.forEach { Meta("· $it") }
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Step("chevron-left", enabled = pos > 0) { step = s.tour[pos - 1]; showWhy = false }
        Meta("${if (pos >= 0) pos + 1 else "·"} / ${s.tour.size}")
        Step("chevron-right", enabled = pos in 0 until s.tour.size - 1) { step = s.tour[pos + 1]; showWhy = false }
        if (current.why != null || current.trace != null) Text("Why", Modifier.clickable { showWhy = !showWhy }.padding(8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

@Composable
private fun Step(icon: String, enabled: Boolean, onClick: () -> Unit) {
  lucide(icon)?.let { Icon(it, null, Modifier.size(36.dp).clickable(enabled = enabled, onClick = onClick).padding(6.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.3f)) }
}
