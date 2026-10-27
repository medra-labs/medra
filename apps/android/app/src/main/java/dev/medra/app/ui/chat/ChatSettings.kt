package dev.medra.app.ui.chat

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What only the conversation lets the person change, each with its default. Nothing in the screens decides these.
 * The motion of the conversation has its own settings in [dev.medra.app.settings.MotionSettings].
 */
data class ChatSettings(
  /** The violet light behind the screen while an agent works. Off draws nothing. */
  val aurora: Boolean = true,
  /** How bright the aurora gets at its fullest, from 0 to 1. */
  val auroraIntensity: Float = 0.5f,
  /** The share of that brightness that is left once the agent is done. Zero lets it go out. */
  val auroraAtRest: Float = 0f,
  /** How long a lap of the aurora's lights takes while the agent is thinking. Writing the answer is slower. */
  val auroraDriftMillis: Int = 9000,
  /** How long the aurora takes to come and to go. */
  val auroraFadeMillis: Int = 1600,
  /** Whether the steps an answer took start out open. */
  val stepsOpen: Boolean = false,
  /** How long a copy button shows its check before it is a copy button again. */
  val copiedMillis: Int = 2000,
  /** The share of full strength a send button has when there is nothing to send. */
  val idleSend: Float = 0.4f,
  /** How many of the first message's words name a conversation until the server gives it a title, in its header and its list. */
  val titleWords: Int = 6,
  /** How long a question card shows the option just chosen before it moves on to the next question. */
  val askAdvanceMillis: Int = 320,
  /** While an app is being made, how many of the steps it just finished show above the one it is on. */
  val buildStepsShown: Int = 4,
  /** How many key points of a plan the plan card shows before "Show all". */
  val planPoints: Int = 5,
  /** Before the first words, how many of the calls the agent made show under the status line, the latest last. */
  val callsShown: Int = 3,
  /**
   * Status lines that only say the agent is between two steps: thinking, trying the model again, fixing a screen, taking
   * a message into account. While one runs it is the shimmering line; once over it is not a step, so a list of steps never
   * reads "Thinking, Reading a guide, Thinking". The server's own words for them (`prompts.thinking_status`,
   * `retry_status`, `repair_status`, `steer_status`, in English and Spanish), and one an older server used.
   */
  val passingLines: Set<String> = setOf(
    "Thinking", "Pensando",
    "The model did not answer, trying again", "El modelo no respondió, lo intento otra vez",
    "Touching up the screen", "Retocando la pantalla", "Corrigiendo la pantalla",
    "Taking your message into account", "Teniendo en cuenta tu mensaje",
  ),
  /** Whether a new, empty conversation opens with the cursor in the bar and the keyboard up, ready to write. */
  val keyboardOnNew: Boolean = true,
  /**
   * The strength of what an answer showed while it is being fixed or written again (data/Held.kt), from 0 to 1: it stays
   * on screen, quieter, until the new pieces take its place.
   */
  val fixingStrength: Float = 0.5f,
  /**
   * What the paperclip's picker offers, as media types: PDF, Word, Excel, PowerPoint and plain text (txt, md, csv). The
   * server decides what it reads, and says so when a file is not one of them.
   */
  val attachTypes: List<String> = listOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/msword",
    "application/vnd.ms-excel",
    "application/vnd.ms-powerpoint",
    "text/*",
  ),
  /** The icon a file's chip shows, by its kind; any other kind shows [fileIcon]. */
  val fileIcons: Map<String, String> = mapOf(
    "pdf" to "file-text",
    "docx" to "file-type",
    "xlsx" to "file-spreadsheet",
    "csv" to "file-spreadsheet",
    "pptx" to "presentation",
    "txt" to "file-text",
    "md" to "file-code",
  ),
  val fileIcon: String = "file",
)

/**
 * Whether the conversation opens with the keyboard up. Every way in goes through here (the home's Pregunta, New
 * conversation, the widget, Talk on an agent, a conversation from the list): only a new one that has nothing to send yet
 * starts writing; one that already has words, or a message to send, opens to read.
 */
fun opensWritingIn(conversationId: String?, opening: String?, settings: ChatSettings): Boolean =
  settings.keyboardOnNew && conversationId == null && opening.isNullOrBlank()

val LocalChatSettings = staticCompositionLocalOf { ChatSettings() }
