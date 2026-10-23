package dev.medra.app.ui.render

/**
 * The one way a data piece turns a value into how much of its bar, ring or lane it fills: [value] out of [of], from 0 to 1.
 * A piece that is still streaming in can have no top yet, a top of 0 or a figure that is not a number, and each of those
 * fills nothing instead of handing the animation a NaN or an infinity (which crashes it).
 */
fun share(value: Double?, of: Double?): Float {
  if (value == null || of == null || !value.isFinite() || !of.isFinite() || of <= 0.0) return 0f
  return (value / of).coerceIn(0.0, 1.0).toFloat()
}

/** A value that is already a fraction (a ring, a progress bar), kept between 0 and 1, and 0 when it is not a number. */
fun share(fraction: Double?): Float = share(fraction, 1.0)

/** Where [at] falls between [from] and [to], from 0 to 1; 0 when the span is empty or backwards. */
fun shareBetween(at: Double, from: Double, to: Double): Float = share(at - from, to - from)

/** The top a series is drawn against: its own [max] when that is a positive number, else its largest value, else null. */
fun seriesTop(values: List<Double>, max: Double?): Double? =
  max?.takeIf { it.isFinite() && it > 0.0 } ?: values.filter { it.isFinite() }.maxOrNull()?.takeIf { it > 0.0 }
