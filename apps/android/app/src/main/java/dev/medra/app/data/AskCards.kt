package dev.medra.app.data

import dev.medra.app.phone.PhoneAction
import dev.medra.app.phone.PhoneResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** One option of a question card: what the person taps, one line on what it means, and whether the agent recommends it. */
data class CardOption(val label: String, val description: String = "", val recommended: Boolean = false, val preview: String? = null)

/** One question of a card (Claude Code's AskUserQuestion): a short header, the question, its options, and whether several fit. */
data class CardQuestion(val header: String, val question: String, val options: List<CardOption>, val multiSelect: Boolean = false)

/**
 * A question that has answers of its own, asked by a tool while it runs (services/src/medra/harness/asking.py): the
 * `ask` event's `kind` says which. A permission question has none of this and stays an [AssistantEvent.Ask] alone.
 */
sealed interface AskCard {
  /** 1 to 4 questions at once. [mark] is what follows the recommended label, in the person's language. */
  data class Questions(val questions: List<CardQuestion>, val mark: String = "", val previews: Boolean = false) : AskCard

  /** The plan a planner wrote: the app's name, the plan's lines, and the big choices it made on its own. */
  data class Plan(val name: String, val plan: String, val assumed: List<String> = emptyList()) : AskCard

  /**
   * Something an agent asks the phone to do through an intent (phone/PhoneActions.kt): not a question for the person, who
   * already allowed it, but a card the phone answers itself with what really showed.
   */
  data class Phone(val action: PhoneAction) : AskCard
}

/** What the person answered to one question: the labels they chose and, if they wrote one, their own words. */
data class QuestionAnswer(val header: String, val chosen: List<String> = emptyList(), val other: String = "")

/** The three answers to a plan. */
enum class PlanChoice(val wire: String) { Build("build"), BuildSteps("build_steps"), Replan("replan") }

/** What the person answered to a card. */
sealed interface CardAnswer {
  /** [yourWay]: "make it your way", which leaves every question not answered to the agent. */
  data class Questions(val answers: List<QuestionAnswer>, val yourWay: Boolean = false) : CardAnswer

  /** [plan] is the plan as the person left it (they may edit it); [note] is what to change when they keep planning. */
  data class Plan(val choice: PlanChoice, val plan: String, val note: String = "") : CardAnswer

  /** What the phone did with a [AskCard.Phone]. */
  data class Phone(val result: PhoneResult) : CardAnswer
}

/** Reading and writing the cards and their answers as the server's log has them. */
object AskCards {
  private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

  /** The card an `ask` event carries, or null for a permission question. */
  fun card(o: JsonObject): AskCard? = when (o.text("kind")) {
    "questions" -> {
      val questions = (o["questions"] as? JsonArray).orEmpty().mapNotNull { q ->
        val qo = q as? JsonObject ?: return@mapNotNull null
        val options = (qo["options"] as? JsonArray).orEmpty().mapNotNull { op ->
          val oo = op as? JsonObject ?: return@mapNotNull null
          CardOption(oo.text("label"), oo.text("description"), (oo["recommended"] as? JsonPrimitive)?.booleanOrNull == true, oo.text("preview").ifBlank { null })
        }.filter { it.label.isNotBlank() }
        CardQuestion(qo.text("header"), qo.text("question"), options, (qo["multiSelect"] as? JsonPrimitive)?.booleanOrNull == true).takeIf { options.isNotEmpty() }
      }
      if (questions.isEmpty()) null else AskCard.Questions(questions, o.text("recommended"), (o["previews"] as? JsonPrimitive)?.booleanOrNull == true)
    }
    "phone" -> PhoneAction.of(o)?.let { AskCard.Phone(it) }
    "plan" -> AskCard.Plan(o.text("name").ifBlank { o.text("title") }, o.text("plan"), (o["assumed"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
    else -> null
  }

  /** The answer an `answered` event carries for [card], or null when none came (the wait ran out). */
  fun answer(card: AskCard, o: JsonObject?): CardAnswer? {
    if (o == null) return null
    return when (card) {
      is AskCard.Questions -> CardAnswer.Questions(
        (o["answers"] as? JsonArray).orEmpty().mapNotNull { a ->
          val ao = a as? JsonObject ?: return@mapNotNull null
          QuestionAnswer(ao.text("header"), (ao["chosen"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, ao.text("other"))
        },
        (o["your_way"] as? JsonPrimitive)?.booleanOrNull == true,
      )
      is AskCard.Plan -> CardAnswer.Plan(PlanChoice.entries.firstOrNull { it.wire == o.text("choice") } ?: PlanChoice.Build, o.text("plan").ifBlank { card.plan }, o.text("note"))
      is AskCard.Phone -> CardAnswer.Phone(
        PhoneResult(
          (o["done"] as? JsonPrimitive)?.booleanOrNull == true,
          o.text("why").ifBlank { null },
          o.text("app").ifBlank { null },
          o.text("name").ifBlank { null },
          (o["candidates"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
          o.text("error").ifBlank { null },
          o["result"] as? JsonObject,
          o["screen"] as? JsonObject,
          o.text("shot").ifBlank { null },
        ),
      )
    }
  }

  /** An answer as the server takes it (POST /approve's `answer`). */
  fun json(answer: CardAnswer): JsonObject = when (answer) {
    is CardAnswer.Questions -> JsonObject(
      mapOf(
        "answers" to JsonArray(
          answer.answers.map { a ->
            JsonObject(mapOf("header" to JsonPrimitive(a.header), "chosen" to JsonArray(a.chosen.map { JsonPrimitive(it) }), "other" to JsonPrimitive(a.other)))
          },
        ),
        "your_way" to JsonPrimitive(answer.yourWay),
      ),
    )
    is CardAnswer.Plan -> JsonObject(mapOf("choice" to JsonPrimitive(answer.choice.wire), "plan" to JsonPrimitive(answer.plan), "note" to JsonPrimitive(answer.note)))
    is CardAnswer.Phone -> JsonObject(
      buildMap {
        val r = answer.result
        put("done", JsonPrimitive(r.done))
        r.why?.let { put("why", JsonPrimitive(it)) }
        r.app?.let { put("app", JsonPrimitive(it)) }
        r.name?.let { put("name", JsonPrimitive(it)) }
        if (r.candidates.isNotEmpty()) put("candidates", JsonArray(r.candidates.map { JsonPrimitive(it) }))
        r.error?.let { put("error", JsonPrimitive(it)) }
        // What a capability gave back (the text read from a photo), as services/src/medra/tools/phone.py reads it.
        r.result?.let { put("result", it) }
        // What a screen action saw after it (phone/screen/): the screen's elements, and a small picture when asked for.
        r.screen?.let { put("screen", it) }
        r.shot?.let { put("shot", JsonPrimitive(it)) }
      },
    )
  }
}
