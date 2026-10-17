package dev.openui.lang

/**
 * The message protocol of prompt.md, section 7: a host stores a response with marker lines around it.
 * Only the content is read. The last `content` section wins, and text before the first marker is the content
 * when there is no `content` marker.
 */
object Messages {
  private const val MARK = "]]>openui:"

  private class Marker(val kind: String, val start: Int, val bodyStart: Int)

  /** The program or prose a stored message holds, without marker lines. */
  fun content(message: String): String {
    if (!message.contains(MARK)) return message
    val markers = findMarkers(message)
    if (markers.isEmpty()) return message
    val sections = markers.mapIndexed { i, m ->
      val bodyEnd = if (i + 1 < markers.size) markers[i + 1].start else message.length
      // The newline just before the next marker line is not part of the body.
      var end = bodyEnd
      if (i + 1 < markers.size && end > m.bodyStart && message[end - 1] == '\n') end--
      if (end > m.bodyStart && i + 1 < markers.size && message[end - 1] == '\r') end--
      m to message.substring(minOf(m.bodyStart, end), maxOf(minOf(m.bodyStart, end), end))
    }
    val contents = sections.filter { it.first.kind == "content" }
    return if (contents.isNotEmpty()) contents.last().second else message.substring(0, markers.first().start).trimEnd('\n', '\r')
  }

  private fun findMarkers(text: String): List<Marker> {
    val out = mutableListOf<Marker>()
    var i = 0
    while (i < text.length) {
      val lineStart = i
      val nl = text.indexOf('\n', i)
      val lineEnd = if (nl < 0) text.length else nl
      var markerAt = -1
      if (text.startsWith(MARK, lineStart)) markerAt = lineStart
      else {
        // A `content` marker in the middle of a line starts a new line there.
        val mid = text.indexOf(MARK + "content", lineStart + 1)
        if (mid in lineStart until lineEnd) {
          val after = mid + MARK.length + "content".length
          if (after >= text.length || text[after] == '?' || text[after] == '\n' || text[after] == '\r') markerAt = mid
        }
      }
      if (markerAt >= 0) {
        val kindStart = markerAt + MARK.length
        var k = kindStart
        while (k < lineEnd && text[k] in 'a'..'z') k++
        out += Marker(text.substring(kindStart, k), markerAt, if (nl < 0) text.length else nl + 1)
      }
      i = if (nl < 0) text.length else nl + 1
    }
    return out
  }
}
