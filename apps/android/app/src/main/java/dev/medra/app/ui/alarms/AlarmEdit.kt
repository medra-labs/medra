package dev.medra.app.ui.alarms

import dev.medra.app.alarm.ActionChoice
import dev.medra.app.alarm.Alarm
import dev.medra.app.alarm.AlarmAction
import dev.medra.app.alarm.canRemove
import dev.medra.app.alarm.ruleOf

/*
 * The editor's changes to an alarm, with no Android in them (AlarmsTest): the parts are added and removed one by one,
 * the ring at the time always stays last, and what happens on dismissal has no offset.
 */

/** A new alarm as the editor starts it: a time, every working day, the phone's ring. */
fun newAlarm(name: String, time: String = "07:00"): Alarm =
  Alarm(name = name, time = time, days = listOf(1, 2, 3, 4, 5), mode = "active", actions = listOf(AlarmAction(kind = "ring", removable = false)))

/** The parts in the order they are shown: by offset, what happens on dismissal after them, the ring last. */
fun orderedActions(actions: List<AlarmAction>): List<AlarmAction> {
  val ring = actions.filter { it.kind == "ring" }
  val dismiss = actions.filter { it.kind != "ring" && ruleOf(it.kind).onDismiss }
  val timed = actions.filter { it.kind != "ring" && !ruleOf(it.kind).onDismiss }.sortedBy { it.offsetMinutes }
  return timed + dismiss + ring.ifEmpty { listOf(AlarmAction(kind = "ring", removable = false)) }.take(1)
}

/** [choice] added at [offset] minutes from the time (none for what happens on dismissal). */
fun addAction(alarm: Alarm, choice: ActionChoice, offset: Int): Alarm {
  val added = AlarmAction(kind = choice.kind, offsetMinutes = if (ruleOf(choice.kind).onDismiss) 0 else offset, args = choice.args, label = choice.label, detail = choice.detail, group = ruleOf(choice.kind).group)
  return alarm.copy(actions = orderedActions(alarm.actions + added))
}

/** The part at [index] taken away, unless it is one that always stays. */
fun removeAction(alarm: Alarm, index: Int): Alarm {
  val shown = orderedActions(alarm.actions)
  val target = shown.getOrNull(index) ?: return alarm
  if (!canRemove(target)) return alarm
  return alarm.copy(actions = shown.filterIndexed { i, _ -> i != index })
}

/** The part at [index] moved to [offset]; the ring and what happens on dismissal keep theirs. */
fun moveAction(alarm: Alarm, index: Int, offset: Int): Alarm {
  val shown = orderedActions(alarm.actions)
  val target = shown.getOrNull(index) ?: return alarm
  if (target.kind == "ring" || ruleOf(target.kind).onDismiss) return alarm
  return alarm.copy(actions = orderedActions(shown.mapIndexed { i, a -> if (i == index) a.copy(offsetMinutes = offset) else a }))
}

/** The part at [index] replaced, as the speech's own screen changes its norms and voice. */
fun replaceAction(alarm: Alarm, index: Int, action: AlarmAction): Alarm {
  val shown = orderedActions(alarm.actions)
  if (index !in shown.indices) return alarm
  return alarm.copy(actions = shown.mapIndexed { i, a -> if (i == index) action else a })
}

/** Whether a part can be chosen a "when": the ring is at the time and the speech when the ring is dismissed. */
fun hasOffset(action: AlarmAction): Boolean = action.kind != "ring" && !ruleOf(action.kind).onDismiss
