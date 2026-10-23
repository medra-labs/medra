package dev.medra.app.data

/**
 * Every answer a permission question can get: a yes for this time ([Once]), a yes kept for what the call reaches
 * ([Always], "Siempre" or "Siempre en Agua"), a no kept ([Never], "Nunca") and a plain no ([No]).
 */
enum class AskReply(val allow: Boolean) {
  Once(true),
  Always(true),
  Never(false),
  No(false),
}

/**
 * The answers [ask] offers, in the order they show: the one rule for every kind of question (docs/DECISIONS.md, "The phone
 * side of the 2026-10-23 answers"). A question whose yes and no can both be kept (a phone action the first time it comes
 * up) offers "Siempre", "Solo esta vez" and "Nunca"; one whose yes can be kept, "Solo esta vez", "Siempre en Agua" and
 * "No"; one whose no alone can be kept, "Solo esta vez" and "Nunca"; any other, a yes and a no.
 */
fun askReplies(ask: AssistantEvent.Ask): List<AskReply> = when {
  ask.always != null && ask.never != null -> listOf(AskReply.Always, AskReply.Once, AskReply.Never)
  ask.always != null -> listOf(AskReply.Once, AskReply.Always, AskReply.No)
  ask.never != null -> listOf(AskReply.Once, AskReply.Never)
  else -> listOf(AskReply.Once, AskReply.No)
}

/** The words a kept answer leaves on the question's line once answered ("Siempre", "Nunca"), or null for one not kept. */
fun keptWords(ask: AssistantEvent.Ask, reply: AskReply): String? = when (reply) {
  AskReply.Always -> ask.always
  AskReply.Never -> ask.never
  else -> null
}
