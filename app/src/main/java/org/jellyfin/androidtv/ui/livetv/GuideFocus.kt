package org.jellyfin.androidtv.ui.livetv

import java.time.LocalDateTime

/**
 * For every cell of a row (given by its start time) find the first cell of the neighbouring row whose end time is after
 * that start time, which is the cell that overlaps the left edge of the cell. Returns the index of that cell or -1 when
 * there is none or when a time is missing.
 *
 * Rows are ordered by time, so a single pass over both lists is enough. Input that is not ordered or that has missing
 * end times falls back to a scan per cell, which gives the same result.
 */
internal fun findOverlappingCells(starts: List<LocalDateTime?>, otherEnds: List<LocalDateTime?>): IntArray {
	val result = IntArray(starts.size) { -1 }
	if (starts.isEmpty() || otherEnds.isEmpty()) return result

	if (isOrdered(starts, otherEnds)) {
		var other = 0
		for (i in starts.indices) {
			val start = starts[i] ?: continue
			while (other < otherEnds.size && !otherEnds[other]!!.isAfter(start)) other++
			if (other == otherEnds.size) break
			result[i] = other
		}
	} else {
		for (i in starts.indices) {
			val start = starts[i] ?: continue
			result[i] = otherEnds.indexOfFirst { it != null && it.isAfter(start) }
		}
	}

	return result
}

private fun isOrdered(starts: List<LocalDateTime?>, otherEnds: List<LocalDateTime?>): Boolean {
	var previousStart: LocalDateTime? = null
	for (start in starts) {
		if (start == null) continue
		if (previousStart != null && start.isBefore(previousStart)) return false
		previousStart = start
	}

	var previousEnd: LocalDateTime? = null
	for (end in otherEnds) {
		if (end == null) return false
		if (previousEnd != null && end.isBefore(previousEnd)) return false
		previousEnd = end
	}

	return true
}
