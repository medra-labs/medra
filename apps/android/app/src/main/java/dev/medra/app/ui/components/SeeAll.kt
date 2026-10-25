package dev.medra.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.fields.SearchMorph
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/** What a capped list shows in place, and how many wait behind "Ver todo" (docs/DECISIONS.md, "Less text"). */
data class Capped<T>(val shown: List<T>, val more: Int)

/** The first [shown] of [items] and the count of the rest. */
fun <T> capped(items: List<T>, shown: Int): Capped<T> =
  if (items.size <= shown) Capped(items, 0) else Capped(items.take(shown.coerceAtLeast(0)), items.size - shown.coerceAtLeast(0))

/** The quiet row at the end of a capped list that opens all of it: "Ver todo (12)" and a chevron. */
@Composable
fun SeeAllRow(total: Int, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String = "see-all") {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick).padding(horizontal = 12.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(stringResource(R.string.see_all_count, total), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
  }
}

/**
 * The top of a whole list opened from "Ver todo": a back icon and its title, and a search when [searchable] (a list long
 * enough to need one, [dev.medra.app.settings.ListSettings.searchFrom]). The system's back also returns to the screen.
 */
@Composable
fun FullListHeader(title: String, query: String, onQuery: (String) -> Unit, searchable: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier) {
  BackHandler(onBack = onBack)
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      MedraButton(onBack, icon = "arrow-left", description = stringResource(R.string.back), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("full-list-back"))
      Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
    }
    if (searchable) SearchMorph(query, onQuery, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), label = stringResource(R.string.search))
  }
}
