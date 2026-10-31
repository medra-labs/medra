package dev.medra.app.data

import dev.medra.app.ui.home.HomeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a tap on a widget does, as the server decided it (services/src/medra/apps/widgets.py, `tap_of`). */
@Serializable
data class WidgetTap(val kind: String = "app", val said: String? = null)

/**
 * One of Medra's widgets as `GET /widgets` lists it: its [key] (`app/widget`), the app behind it ([standalone] when that app
 * has no screen of its own and is not in the list of apps), its [name], its filled [program], whether it was [written] for
 * its app (so the home draws it live), the size it goes on at, whether it has a [background] and what a [tap] does.
 */
@Serializable
data class MedraWidget(
  val id: String,
  val key: String,
  val app: String,
  @SerialName("app_name") val appName: String = "",
  val standalone: Boolean = false,
  val name: String = "",
  val program: String? = null,
  val written: Boolean = false,
  val columns: Int = 4,
  val rows: Int = 2,
  val background: Boolean = true,
  val tap: WidgetTap = WidgetTap(),
)

@Serializable
private data class HomeDefaultRow(val key: String, val widget: String = "", val app: String, val columns: Int = 4, val rows: Int = 1)

@Serializable
private data class WidgetsReply(
  val widgets: List<MedraWidget> = emptyList(),
  val home: List<HomeDefaultRow> = emptyList(),
  @SerialName("home_removed") val homeRemoved: List<String> = emptyList(),
)

/**
 * Every widget the home can place, the home's default widgets still there, in order ([HomeDefault]), and the keys of the
 * defaults the person took away ([removed]): a default in neither was not made yet.
 */
data class WidgetsList(val widgets: List<MedraWidget> = emptyList(), val home: List<HomeDefault> = emptyList(), val removed: Set<String> = emptySet()) {
  val keys: Set<String> get() = widgets.mapTo(HashSet()) { it.key }

  fun of(key: String): MedraWidget? = widgets.firstOrNull { it.key == key }
}

/** Where the home reads its widgets, so it can be tested without a server. */
fun interface WidgetsSource {
  /** The list as the server has it now (or as kept while it cannot be reached); null when there is none at all. */
  suspend fun list(): WidgetsList?

  /** Gives one of Medra's widgets a background or none, on the server; whether it took. */
  suspend fun setBackground(app: String, widget: String, on: Boolean): Boolean = false
}

/** Medra's widgets on the server (services/README.md, "Widgets"), through the one connection. */
class WidgetsClient(private val connection: Connection = Connection.shared()) : WidgetsSource {
  override suspend fun list(): WidgetsList? = connection.request("GET", "/widgets")?.takeIf { it.code == 200 }?.let { list(it.body) }

  /** Takes one widget away on the server; a standalone widget's `main` takes its app with it. */
  suspend fun remove(app: String, widget: String): Boolean = connection.request("DELETE", "/apps/$app/widgets/$widget")?.code in 200..299

  /** A background for one widget, or none (the weather draws its sky as its background), read back from the server. */
  override suspend fun setBackground(app: String, widget: String, on: Boolean): Boolean =
    connection.request("POST", "/apps/$app/widgets/$widget", "{\"background\":$on}")?.code in 200..299

  companion object {
    fun list(text: String): WidgetsList? = runCatching {
      val reply = RoutinesClient.json.decodeFromString<WidgetsReply>(text)
      WidgetsList(
        reply.widgets,
        reply.home.map { h ->
          val widget = h.widget.substringAfter('/', "main").ifBlank { "main" }
          HomeDefault(h.key, h.app, widget, h.columns, h.rows)
        },
        reply.homeRemoved.toSet(),
      )
    }.getOrNull()
  }
}
