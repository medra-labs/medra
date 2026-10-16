package dev.medra.app.ui.home

import androidx.annotation.StringRes
import dev.medra.app.R

/** The greeting that opens the home screen, by the hour of the day. */
@StringRes
fun greetingFor(hour: Int): Int =
  when (hour) {
    in 5..11 -> R.string.good_morning
    in 12..19 -> R.string.good_afternoon
    else -> R.string.good_evening
  }
