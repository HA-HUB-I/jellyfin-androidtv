package org.jellyfin.androidtv.ui.playback

import org.jellyfin.sdk.model.api.BaseItemDto
import java.time.Duration
import java.time.LocalDateTime

/**
 * The programmes shown in the channel banner: what is on at the moment and what follows it.
 */
data class NowNext(
	val now: BaseItemDto?,
	val next: BaseItemDto?,
)

object ChannelBannerLogic {
	const val MAX_PROGRESS = 1000

	/**
	 * Picks the programme that is on at [time] and the one that starts after it from [programs], in any order.
	 * Programmes without start or end date are ignored.
	 */
	fun selectNowNext(programs: Collection<BaseItemDto>, time: LocalDateTime): NowNext {
		val sorted = programs
			.filter { it.startDate != null && it.endDate != null }
			.sortedBy { it.startDate }

		val now = sorted.firstOrNull { it.startDate!! <= time && it.endDate!! > time }
		val next = sorted.firstOrNull { it.startDate!! > time && (now == null || it.startDate!! >= now.endDate!!) }

		return NowNext(now, next)
	}

	/** Progress of a programme at [time] from 0 to [MAX_PROGRESS]. */
	fun progress(start: LocalDateTime, end: LocalDateTime, time: LocalDateTime): Int {
		val total = Duration.between(start, end).toMillis()
		if (total <= 0) return 0

		val elapsed = Duration.between(start, time).toMillis().coerceIn(0, total)
		return (elapsed * MAX_PROGRESS / total).toInt()
	}
}
