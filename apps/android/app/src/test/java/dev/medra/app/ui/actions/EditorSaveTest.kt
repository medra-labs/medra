package dev.medra.app.ui.actions

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Preference
import dev.medra.app.data.ServerSetting
import dev.medra.app.data.Skill
import dev.medra.app.ui.agents.RoutineDraft
import dev.medra.app.ui.agents.RoutineEditor
import dev.medra.app.ui.memory.LineEditor
import dev.medra.app.ui.profile.TextEditor
import dev.medra.app.ui.settings.FieldKind
import dev.medra.app.ui.settings.ValueEditor
import dev.medra.app.ui.skills.SkillPage
import dev.medra.app.ui.skills.SkillPageState
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Every editor in the app saves with the same check in its header (docs/DESIGN.md): dimmed and not tappable while
 * nothing changed, tappable once something did, and a tap saves. One table over every editor.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class EditorSaveTest {
  @get:Rule val rule = createComposeRule()

  /** An editor: its name, the field typed in, its save, and how it is drawn with what it calls when it saves. */
  private class Editor(val name: String, val field: String, val save: String, val draw: @Composable (onSaved: () -> Unit) -> Unit)

  private val editors = listOf(
    Editor("skill", "skill-description", "skill-save") { saved ->
      SkillPage(SkillPageState(skill = Skill("uno", "Hace algo.", body = "Pasos.")), isNew = false, onBack = {}, onSave = { _, _, _ -> saved(); true }, onDelete = { true })
    },
    Editor("note line", "line-field", "line-save") { saved -> LineEditor("Le gusta el té", onSave = { saved(); true }, onDelete = null, onClose = {}) },
    Editor("profile text", "field:about", "save:about") { saved -> TextEditor(Preference("about", value = "Hola"), onSave = { saved(); true }, onClose = {}) },
    Editor("setting", "field:limit", "save:limit") { saved ->
      ValueEditor(ServerSetting("limit", kind = "text", editable = true, value = JsonPrimitive("uno")), FieldKind.Text, onChange = { saved(); true }, onClose = {})
    },
    Editor("routine", "routine-name", "routine-save") { saved ->
      RoutineEditor(RoutineDraft(name = "Mañana", prompt = "Resume el día"), refused = null, onSave = { saved(); true }, onClose = {})
    },
  )

  @Test
  fun everyEditorSavesWithTheCheckInItsHeader() {
    var shown by mutableStateOf(0)
    var saves = 0
    rule.setContent { MaterialTheme { key(shown) { editors[shown].draw { saves++ } } } }
    editors.forEachIndexed { i, editor ->
      shown = i
      rule.waitForIdle()
      rule.onNodeWithTag(editor.save).assertIsNotEnabled()
      rule.onNodeWithTag(editor.field).performTextInput(" más")
      rule.waitForIdle()
      rule.onNodeWithTag(editor.save).assertIsEnabled().performClick()
      rule.waitForIdle()
      assertEquals(editor.name, i + 1, saves)
    }
  }
}
