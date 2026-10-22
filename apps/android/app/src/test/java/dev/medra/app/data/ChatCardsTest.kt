package dev.medra.app.data

import dev.medra.app.ui.chat.ChatLog
import dev.medra.app.ui.chat.ChatTurn
import dev.medra.app.ui.chat.after
import dev.medra.app.ui.chat.daysText
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The cards a turn shows for what an agent did, read from the server's events as services/src/medra/harness/cards.py
 * writes them: every kind it sends, and what the phone leaves out.
 */
class ChatCardsTest {
  private val agua = """{"id": "agua", "kind": "app", "name": "Agua", "icon": "glass-water", "template": "hydration", "template_name": "Hidratación", "state": "active"}"""

  private fun event(card: String): AssistantEvent? =
    AssistantClient.event("data: " + buildJsonObject { put("type", "card"); put("text", card) }.toString())

  /** Each kind the server sends, and the card it is. */
  private val table = listOf(
    """{"type": "card", "kind": "note", "name": "Compra", "line": "Leche", "made": true}""" to ChatCard.Note("Compra", "Leche", made = true),
    """{"type": "card", "kind": "note", "name": "study", "line": "Study", "made": false, "added": "Exam on 12 January", "at": 4}""" to
      ChatCard.Note("study", "Study", made = false, added = "Exam on 12 January", at = 4),
    """{"type": "card", "kind": "reminder", "app": $agua, "on": true, "times": ["09:00", "11:00"], "days": [1, 3], "reminder": {}}""" to
      ChatCard.ReminderSet(StoredApp("agua", "Agua", "glass-water", "Hidratación"), on = true, times = listOf("09:00", "11:00"), days = listOf(1, 3)),
    """{"type": "card", "kind": "search", "query": "tiempo en Vigo", "sources": [{"title": "Vigo", "url": "https://example.org/vigo"}]}""" to
      ChatCard.Search("tiempo en Vigo", listOf(Source("Vigo", "https://example.org/vigo"))),
    """{"type": "card", "kind": "change", "change_kind": "new_agent", "id": "ch1", "subject": "entrevistas", "name": "Entrevistas", "why": "Me lo pediste.", "diff": {"removed": [], "added": ["Ayudas."], "more": 2}, "state": "proposed"}""" to
      ChatCard.Change("ch1", "new_agent", "Entrevistas", "Me lo pediste.", ChangeDiff(added = listOf("Ayudas."), more = 2), "proposed"),
  )

  @Test
  fun everyKindTheServerSendsIsReadAsItsCard() {
    for ((json, card) in table) assertEquals(json, AssistantEvent.Card(card), event(json))
  }

  @Test
  fun aCardThePhoneCannotShowIsLeftOut() {
    assertNull(event("""{"type": "card", "kind": "hologram"}"""))
    assertNull(event("""{"type": "card", "kind": "change", "id": "ch1"}"""))
    assertNull(event("""{"type": "card", "kind": "note", "name": ""}"""))
    // A search whose pages are not web links shows no card at all.
    assertNull(event("""{"type": "card", "kind": "search", "query": "x", "sources": [{"title": "x", "url": "javascript:alert(1)"}]}"""))
    assertNull(event("""{"type": "card", "kind": "reminder", "app": {"name": "Agua"}}"""))
  }

  @Test
  fun anEntryLoggedInAnAppIsTheAppsCardSayingSo() {
    val line = "data: " + buildJsonObject { put("type", "app"); put("text", Json.parseToJsonElement(agua).let { buildJsonObject { (it as kotlinx.serialization.json.JsonObject).forEach { (k, v) -> put(k, v) }; put("action", JsonPrimitive("logged")) } }.toString()) }.toString()
    val app = AssistantClient.event(line) as AssistantEvent.App
    assertEquals(true, app.logged)
    assertEquals(true, app.changed)
  }

  @Test
  fun aCardBelongsToItsTurnAndIsKeptWithIt() {
    val card = table.first().second
    val log = ChatLog().after(1, AssistantEvent.Message("apunta leche")).after(2, AssistantEvent.Card(card)).after(3, AssistantEvent.Done("Apuntado."))
    assertEquals(listOf(card), log.turns.single().cards)
    // Read again from an earlier point, the card is not doubled.
    assertEquals(listOf(card), log.after(2, AssistantEvent.Card(card)).turns.single().cards)
    // Kept on the phone and read back, every kind of card is the same card.
    val store = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val turn = StoredTurn("hola", "x", cards = table.map { it.second })
    assertEquals(turn, store.decodeFromString(StoredTurn.serializer(), store.encodeToString(StoredTurn.serializer(), turn)))
    assertEquals(emptyList<ChatCard>(), ChatTurn("x").cards)
  }

  @Test
  fun theDaysOfAReminderAreNamedOnlyWhenItIsNotEveryDay() {
    assertNull(daysText((1..7).toList(), Locale("es", "ES")))
    assertNull(daysText(emptyList(), Locale.ENGLISH))
    assertEquals("Mon, Wed", daysText(listOf(3, 1), Locale.ENGLISH))
    assertEquals("lun, mié", daysText(listOf(1, 3), Locale("es", "ES")))
  }

  @Test
  fun aSourceIsNamedByItsSite() {
    assertEquals("example.org", Source("x", "https://www.example.org/a?b").site)
  }
}
