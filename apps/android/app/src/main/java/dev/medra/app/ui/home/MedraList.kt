package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import dev.medra.app.ui.render.rich.EmptyState

/**
 * Every item of [kind] that has no screen of its own, as "Ver más" of the Medra page opens it ([seeAllOf]): every routine
 * of every agent, under its agent's name when there are several. A row is drawn as the drawer's search draws it
 * ([PageRow]) and a tap goes where the page's own tap goes ([targetOf]): a routine opens among its agent's routines.
 */
@Composable
fun MedraListScreen(kind: PageKind, data: MedraPageData, onBack: () -> Unit, onOpen: (PageTarget) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val groups = medraListGroups(kind, data)
  LazyColumn(modifier.fillMaxSize().padding(horizontal = 12.dp).testTag("medra-list-${kind.key}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    item(key = "head", contentType = "head") {
      Column {
        TopBack(TopBackScreen.MedraList, onBack, Modifier.padding(top = 8.dp))
        Text(stringResource(kindName(kind)), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 12.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
      }
    }
    if (groups != null && groups.all { it.second.isEmpty() }) {
      item(key = "empty", contentType = "empty") { EmptyState(stringResource(R.string.medra_list_routines_empty), icon = "alarm-clock") }
    }
    groups.orEmpty().forEach { (group, items) ->
      if (group != null) item(key = "group-$group", contentType = "group") {
        Text(group, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      }
      items(items, key = { it.id }, contentType = { "row" }) { item -> PageRow(item) { onOpen(targetOf(item)) } }
    }
  }
}
