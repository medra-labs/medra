package dev.medra.app.contract

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

// The catalogue of pieces, as in packages/contract/src/pieces.ts. A page is a tree of these.
// Parsing is strict on purpose: a field the contract adds and this file lacks must fail the contract test,
// not be dropped without a sound. Icons, apps and photos stay names here, and the client maps them to files.
// An `image` is an https link to a picture on the web. A `find` is a short text naming the thing to see, which the backend resolves to a picture. The order is image, find, photo: `photo` is what shows while the others load or if they fail.

@Serializable
enum class Tone {
  @SerialName("neutral") Neutral,
  @SerialName("ok") Ok,
  @SerialName("warn") Warn,
  @SerialName("danger") Danger,
  @SerialName("local") Local,
  @SerialName("remote") Remote,
}

@Serializable enum class ButtonKind { @SerialName("solid") Solid, @SerialName("soft") Soft }

@Serializable enum class Sender { @SerialName("you") You, @SerialName("other") Other }

@Serializable enum class Scene { @SerialName("rain") Rain, @SerialName("night") Night }

@Serializable enum class Layout { @SerialName("column") Column, @SerialName("row") Row }

@Serializable enum class Ratio { @SerialName("wide") Wide, @SerialName("square") Square, @SerialName("cover") Cover }

@Serializable enum class Status { @SerialName("working") Working, @SerialName("paused") Paused, @SerialName("idle") Idle }

@Serializable enum class CarouselVariant {
  @SerialName("poster") Poster,
  @SerialName("tiles") Tiles,
  @SerialName("list") List,
  @SerialName("versus") Versus,
  @SerialName("lead") Lead,
  @SerialName("steps") Steps,
}

/** How far a piece stands off the page: on it, on the surface tone, or in the fill tone (one per screen). elastic-ui's words. */
@Serializable enum class Emphasis { @SerialName("ghost") Ghost, @SerialName("soft") Soft, @SerialName("solid") Solid }

/** The contract's `size` axis. Named so it does not clash with Compose's geometry Size where pieces are drawn. */
@Serializable enum class PieceSize { @SerialName("sm") Sm, @SerialName("md") Md, @SerialName("lg") Lg }

/** What leads a row: its picture (falling back to its app and its icon), its icon, or its meta set large as a figure. */
@Serializable enum class RowLead { @SerialName("picture") Picture, @SerialName("icon") Icon, @SerialName("figure") Figure }

/** Where a callout's tone shows: on its title, only in its mark, or in its mark and a tinted ground. */
@Serializable enum class CalloutVariant { @SerialName("title") Title, @SerialName("quiet") Quiet, @SerialName("tinted") Tinted }

/** The looks a stat can take, richest first (STAT_VARIANTS in packages/contract/src/looks.ts). */
@Serializable enum class StatVariant { @SerialName("ring") Ring, @SerialName("bar") Bar, @SerialName("trend") Trend, @SerialName("plain") Plain }

@Serializable enum class MetricVariant { @SerialName("bars") Bars, @SerialName("line") Line }

@Serializable data class Message(val from: Sender, val name: String? = null, val text: String, val time: String? = null, val draft: Boolean? = null, val agent: Boolean? = null, val icon: String? = null)

@Serializable data class Lane(val label: String, val start: String, val end: String, val tone: Tone? = null)

@Serializable data class NoteLine(val text: String, val changed: Boolean? = null)

@Serializable data class TabOption(val label: String, val to: Int? = null, val selected: Boolean? = null)

@Serializable
data class CarouselItem(
  val title: String,
  val text: String? = null,
  val meta: String? = null,
  val icon: String? = null,
  val photo: String? = null,
  val image: String? = null,
  val find: String? = null,
  val selected: Boolean? = null,
  val to: Int? = null,
)

@Serializable data class CheckItem(val text: String, val done: Boolean? = null)

/** What a column of a table holds. The piece draws each kind in Medra's colours; the model never names a colour. */
@Serializable enum class ColumnKind {
  @SerialName("text") Text,
  @SerialName("number") Number,
  @SerialName("bar") Bar,
  @SerialName("more") More,
  @SerialName("less") Less,
}

/** Which way is better for a measure: more of it or less of it. */
@Serializable enum class Better { @SerialName("more") More, @SerialName("less") Less }

@Serializable data class CompareRow(val label: String, val values: List<String>, val best: Int? = null, val better: Better? = null)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface Field {
  @Serializable @SerialName("select") data class Select(val label: String, val value: String) : Field

  @Serializable @SerialName("text") data class Text(val label: String, val value: String) : Field

  @Serializable @SerialName("slider") data class Slider(val label: String, val value: Double, val min: Double, val max: Double, val unit: String? = null) : Field

  @Serializable @SerialName("switch") data class Switch(val label: String, val on: Boolean) : Field
}

@Serializable data class Fact(val icon: String, val text: String)

@Serializable data class Action(val icon: String, val label: String, val to: Int? = null, val primary: Boolean? = null)

@Serializable data class Hop(val label: String, val detail: String, val where: String)

@Serializable data class MeterItem(val name: String, val value: Double, val text: String, val score: Double? = null)

@Serializable data class MeterRow(val label: String, val max: Double, val items: List<MeterItem>)

@Serializable
data class Thread(val title: String, val text: String, val agent: String, val icon: String, val time: String, val unread: Int? = null, val working: Boolean? = null, val to: Int? = null)

@Serializable data class Day(val label: String, val day: String, val free: Int, val to: Int? = null)

@Serializable data class Slot(val label: String, val taken: Boolean? = null, val to: Int? = null)

@Serializable enum class SandboxLayout { @SerialName("box") Box, @SerialName("full") Full, @SerialName("background") Background }

@Serializable data class Pin(val x: Double, val y: Double, val label: String, val to: Int? = null)

@Serializable
sealed interface Piece {
  val id: String?

  @Serializable @SerialName("text") data class Text(override val id: String? = null, val text: String, val muted: Boolean? = null, val center: Boolean? = null) : Piece

  @Serializable @SerialName("heading") data class Heading(override val id: String? = null, val text: String, val level: Int? = null, val center: Boolean? = null) : Piece

  @Serializable
  @SerialName("stat")
  data class Stat(
    override val id: String? = null,
    val label: String,
    val value: String,
    val note: String? = null,
    val delta: String? = null,
    val vs: String? = null,
    val goal: Double? = null,
    val better: Better? = null,
    val values: List<Double>? = null,
    val variant: StatVariant? = null,
    val emphasis: Emphasis? = null,
    val size: PieceSize? = null,
  ) : Piece

  @Serializable @SerialName("badge") data class Badge(override val id: String? = null, val text: String, val tone: Tone? = null) : Piece

  @Serializable @SerialName("button") data class Button(override val id: String? = null, val label: String, val to: Int? = null, val kind: ButtonKind? = null) : Piece

  @Serializable @SerialName("progress") data class Progress(override val id: String? = null, val label: String, val value: Double) : Piece

  @Serializable
  @SerialName("row")
  data class Row(
    override val id: String? = null,
    val title: String,
    val text: String? = null,
    val meta: String? = null,
    val tone: Tone? = null,
    val to: Int? = null,
    val app: String? = null,
    val icon: String? = null,
    val photo: String? = null,
    val image: String? = null,
    val find: String? = null,
    val lead: RowLead? = null,
    val emphasis: Emphasis? = null,
    val size: PieceSize? = null,
  ) : Piece

  @Serializable
  @SerialName("callout")
  data class Callout(
    override val id: String? = null,
    val title: String,
    val text: String? = null,
    val tone: Tone? = null,
    val app: String? = null,
    val variant: CalloutVariant? = null,
    val emphasis: Emphasis? = null,
    val size: PieceSize? = null,
  ) : Piece

  @Serializable @SerialName("choice") data class Choice(override val id: String? = null, val label: String, val options: List<String>, val selected: Int) : Piece

  @Serializable @SerialName("chat") data class Chat(override val id: String? = null, val messages: List<Message>) : Piece

  @Serializable @SerialName("hero") data class Hero(override val id: String? = null, val icon: String, val title: String, val text: String? = null, val scene: Scene? = null) : Piece

  @Serializable @SerialName("timeline") data class Timeline(override val id: String? = null, val from: String, val to: String, val lanes: List<Lane>) : Piece

  @Serializable
  @SerialName("bars")
  data class Bars(
    override val id: String? = null,
    val label: String? = null,
    val values: List<Double>,
    val labels: List<String>? = null,
    val highlight: Int? = null,
    val goal: Double? = null,
    val max: Double? = null,
    val unit: String? = null,
    val scores: List<Double>? = null,
  ) : Piece

  @Serializable @SerialName("note") data class Note(override val id: String? = null, val title: String, val lines: List<NoteLine>) : Piece

  @Serializable @SerialName("table") data class Table(
    override val id: String? = null,
    val columns: List<String>,
    val rows: List<List<String>>,
    val caption: String? = null,
    val kinds: List<ColumnKind>? = null,
    val highlight: Int? = null,
    val cards: Boolean? = null,
    val fold: Int? = null,
  ) : Piece

  @Serializable @SerialName("line") data class Line(override val id: String? = null, val label: String? = null, val values: List<Double>, val labels: List<String>? = null, val unit: String? = null) : Piece

  @Serializable @SerialName("tabs") data class Tabs(override val id: String? = null, val options: List<TabOption>, val selected: Int? = null) : Piece

  @Serializable @SerialName("carousel") data class Carousel(override val id: String? = null, val variant: CarouselVariant? = null, val items: List<CarouselItem>, val selected: Int? = null, val size: PieceSize? = null) : Piece

  @Serializable @SerialName("checklist") data class Checklist(override val id: String? = null, val items: List<CheckItem>, val ticked: List<String>? = null) : Piece

  @Serializable @SerialName("compare") data class Compare(override val id: String? = null, val columns: List<String>, val rows: List<CompareRow>, val verdict: List<String>? = null, val fold: Int? = null) : Piece

  @Serializable @SerialName("form") data class Form(override val id: String? = null, val fields: List<Field>) : Piece

  @Serializable @SerialName("ask") data class Ask(override val id: String? = null, val text: String, val typing: Boolean? = null) : Piece

  @Serializable @SerialName("chips") data class Chips(override val id: String? = null, val options: List<TabOption>, val selected: Int? = null) : Piece

  @Serializable
  @SerialName("profile")
  data class Profile(
    override val id: String? = null,
    val name: String,
    val role: String,
    val icon: String? = null,
    val back: Int? = null,
    val voice: String? = null,
    val text: String? = null,
    val tags: List<String>? = null,
    val facts: List<Fact>? = null,
    val actions: List<Action>? = null,
    val status: Status? = null,
    val small: Boolean? = null,
  ) : Piece

  @Serializable @SerialName("route") data class Route(override val id: String? = null, val hops: List<Hop>) : Piece

  @Serializable
  @SerialName("photo")
  data class Photo(override val id: String? = null, val name: String? = null, val image: String? = null, val find: String? = null, val alt: String? = null, val ratio: Ratio? = null, val title: String? = null, val sub: String? = null) : Piece

  @Serializable @SerialName("meter") data class Meter(override val id: String? = null, val rows: List<MeterRow>) : Piece

  @Serializable
  @SerialName("metric")
  data class Metric(
    override val id: String? = null,
    val label: String,
    val value: String,
    val unit: String? = null,
    val note: String? = null,
    val score: Double? = null,
    val values: List<Double>,
    val labels: List<String>? = null,
    val scores: List<Double>? = null,
    val max: Double? = null,
    val goal: Double? = null,
    val highlight: Int? = null,
    val low: Int? = null,
    val variant: MetricVariant? = null,
    val emphasis: Emphasis? = null,
    val size: PieceSize? = null,
  ) : Piece

  @Serializable @SerialName("search") data class Search(override val id: String? = null, val text: String) : Piece

  @Serializable @SerialName("threads") data class Threads(override val id: String? = null, val items: List<Thread>) : Piece

  @Serializable @SerialName("ring") data class Ring(override val id: String? = null, val value: Double, val label: String, val sub: String? = null, val score: Double? = null) : Piece

  @Serializable @SerialName("scale") data class Scale(override val id: String? = null, val labels: List<String>) : Piece

  @Serializable @SerialName("days") data class Days(override val id: String? = null, val items: List<Day>, val selected: Int? = null, val max: Int? = null) : Piece

  @Serializable @SerialName("slots") data class Slots(override val id: String? = null, val items: List<Slot>, val selected: Int? = null) : Piece

  @Serializable
  @SerialName("map")
  data class Map(
    override val id: String? = null,
    val image: String,
    val pins: List<Pin>,
    val selected: Int? = null,
    val title: String? = null,
    val sub: String? = null,
  ) : Piece

  /** A month as a grid of days, each filled by its share and coloured by its score. */
  @Serializable
  @SerialName("calendar")
  data class Calendar(
    override val id: String? = null,
    val values: List<Double>,
    val first: Int,
    val label: String? = null,
    val weekdays: List<String>? = null,
    val today: Int? = null,
    val scores: List<Double>? = null,
    val off: List<Int>? = null,
  ) : Piece

  @Serializable @SerialName("tags") data class Tags(override val id: String? = null, val options: List<String>, val picked: List<String>? = null) : Piece

  /** One of the person's own Medra apps, by its id or its exact name: drawn as a card with its icon and name that opens it. */
  @Serializable @SerialName("shortcut") data class Shortcut(override val id: String? = null, val app: String, val text: String? = null) : Piece

  /** A free-form part: an HTML fragment that runs in a locked-down WebView with the bridge and Medra's tokens (docs/SANDBOX.md). */
  @Serializable
  @SerialName("sandbox")
  data class Sandbox(override val id: String? = null, val html: String, val title: String? = null, val height: Double? = null, val layout: SandboxLayout? = null, val tools: List<String>? = null) : Piece

  @Serializable @SerialName("card") data class Card(override val id: String? = null, val title: String? = null, val app: String? = null, val children: List<Piece>) : Piece

  @Serializable @SerialName("group") data class Group(override val id: String? = null, val layout: Layout? = null, val children: List<Piece>) : Piece

  /** Shows the child at [selected] and none while it is empty; a variable shared with a carousel, tabs or chips decides which. */
  @Serializable @SerialName("detail") data class Detail(override val id: String? = null, val children: List<Piece>, val selected: Int? = null) : Piece
}
