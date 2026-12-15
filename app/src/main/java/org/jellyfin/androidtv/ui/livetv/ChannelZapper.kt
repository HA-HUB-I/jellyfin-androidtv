package org.jellyfin.androidtv.ui.livetv

import org.jellyfin.sdk.model.api.BaseItemDto
import java.util.UUID

/**
 * Ordered list of channels used to switch to the next or previous channel. The list is sorted by channel number
 * (natural numeric order, channels without a number last) and does not depend on the guide sort preferences, so
 * it is stable when channels are played.
 */
class ChannelZapper(channels: Collection<BaseItemDto>) {
	val channels: List<BaseItemDto> = channels.sortedWith(channelComparator)

	/**
	 * Returns the channel [direction] steps (positive is next, negative is previous) away from [currentId]
	 * and wraps around at the ends. Starts at the first channel when the current channel is not in the list.
	 */
	fun step(currentId: UUID?, direction: Int): BaseItemDto? {
		if (channels.isEmpty() || direction == 0) return null

		val index = channels.indexOfFirst { it.id == currentId }
		if (index == -1) return if (direction > 0) channels.first() else channels.last()

		return channels[Math.floorMod(index + direction, channels.size)]
	}

	/** Find the channel with exactly the number that was typed, "7" matches "07" and "7.1" matches "7-1". */
	fun findByNumber(typed: String): BaseItemDto? {
		val parts = numberParts(typed) ?: return null
		return channels.firstOrNull { numberParts(it.number) == parts }
	}

	/** Whether there is a channel with a number that starts with the typed digits but is longer. */
	fun hasLongerMatch(typed: String): Boolean = channels.any {
		val number = it.number?.trim().orEmpty()
		number.length > typed.length && number.startsWith(typed)
	}

	companion object {
		private val numberRegex = Regex("\\d+")

		fun numberParts(number: String?): List<Long>? {
			if (number == null) return null
			val parts = numberRegex.findAll(number).mapNotNull { it.value.toLongOrNull() }.toList()
			return parts.ifEmpty { null }
		}

		private fun compareParts(a: List<Long>, b: List<Long>): Int {
			for (i in 0 until minOf(a.size, b.size)) {
				val result = a[i].compareTo(b[i])
				if (result != 0) return result
			}
			return a.size.compareTo(b.size)
		}

		val channelComparator = Comparator<BaseItemDto> { a, b ->
			val partsA = numberParts(a.number)
			val partsB = numberParts(b.number)

			when {
				partsA != null && partsB != null -> compareParts(partsA, partsB)
				partsA != null -> -1
				partsB != null -> 1
				else -> 0
			}.takeIf { it != 0 } ?: compareValues(a.name?.lowercase(), b.name?.lowercase())
		}
	}
}
