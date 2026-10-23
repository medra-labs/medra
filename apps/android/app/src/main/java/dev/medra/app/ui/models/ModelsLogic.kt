package dev.medra.app.ui.models

import dev.medra.app.data.ModelCost
import dev.medra.app.data.ModelRole
import dev.medra.app.data.ServerModel
import java.util.Locale

/** The groups the Models screen shows roles in, in this order: who you talk to, what works in the background, apps. */
enum class RoleGroup { Talk, Background, Apps }

/** The group of a role, by its kind. One table for every kind the server has; an unknown kind goes with the background. */
fun groupOf(role: ModelRole): RoleGroup =
  when (role.kind) {
    "agent" -> RoleGroup.Talk
    "app_planner", "app_builder", "app_live" -> RoleGroup.Apps
    else -> RoleGroup.Background
  }

fun grouped(roles: List<ModelRole>): List<Pair<RoleGroup, List<ModelRole>>> =
  RoleGroup.entries.map { g -> g to roles.filter { groupOf(it) == g } }.filter { it.second.isNotEmpty() }

/**
 * What a model is called on the screen: the label the server's settings give it, or else the model itself
 * ("deepseek-chat"). Never only the name it has in the settings ("default", "strong"), which says nothing about it.
 */
fun shownName(model: ServerModel): String = model.label.takeIf { it.isNotBlank() && it != model.name } ?: model.model.ifBlank { model.name }

/** How the model of the settings' name [name] is shown (shownName), or the name itself when the server has no such model. */
fun labelOf(name: String?, models: List<ServerModel>): String? = name?.let { n -> models.firstOrNull { it.name == n }?.let(::shownName) ?: n }

/** The settings' name of [model], to show under it only when it adds something to what it is called. */
fun aliasOf(model: ServerModel): String? = model.name.takeIf { it != shownName(model) && it != model.model }

/** The rough cost of a model, "0.28 / 0.42 USD" per million tokens read and written, with the decimals that matter. */
fun costText(cost: ModelCost, locale: Locale = Locale.getDefault()): String {
  fun n(v: Double) = if (v == Math.floor(v)) String.format(locale, "%.0f", v) else String.format(locale, "%.2f", v).trimEnd('0')
  return "${n(cost.input)} / ${n(cost.output)} ${cost.currency}"
}

