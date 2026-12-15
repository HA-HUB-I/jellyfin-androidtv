package org.jellyfin.androidtv.ui.livetv

import org.jellyfin.androidtv.preference.constant.LiveTvChannelOrder
import org.jellyfin.sdk.model.api.BaseItemDto
import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID

/** Groups of channels that can be shown in the channel list over Live TV playback. */
enum class ChannelListTab { ALL, FAVORITES, RECENT }

private const val RECENT_CHANNEL_LIMIT = 20

/**
 * Order the channels for the channel list. Names are used when the user sorts guide channels by name, every other
 * preference (including last played, which would make the list jump around) uses the channel number.
 */
fun orderChannelsForPanel(
	channels: Collection<BaseItemDto>,
	order: LiveTvChannelOrder,
	favoritesFirst: Boolean,
): List<BaseItemDto> = channels.sortedByChannelOrder(
	order = if (order == LiveTvChannelOrder.NAME) LiveTvChannelOrder.NAME else LiveTvChannelOrder.CHANNEL_NUMBER,
	favsAtTop = favoritesFirst,
)

/** Select the channels of a tab from the [ordered] channels. */
fun filterChannelsForTab(ordered: List<BaseItemDto>, tab: ChannelListTab): List<BaseItemDto> = when (tab) {
	ChannelListTab.ALL -> ordered
	ChannelListTab.FAVORITES -> ordered.filter { it.userData?.isFavorite == true }
	ChannelListTab.RECENT -> ordered
		.filter { it.userData?.lastPlayedDate != null }
		.sortedByDescending { it.userData?.lastPlayedDate }
		.take(RECENT_CHANNEL_LIMIT)
}

/** Fraction (0..1) of the programme that has aired at [now], or null when the times are not known. */
fun programProgress(start: LocalDateTime?, end: LocalDateTime?, now: LocalDateTime): Float? {
	if (start == null || end == null) return null
	val total = Duration.between(start, end).toMillis()
	if (total <= 0) return null
	val elapsed = Duration.between(start, now).toMillis()
	return (elapsed.toFloat() / total).coerceIn(0f, 1f)
}

/** Index of the item to focus when the list opens, the playing channel or the first item. */
fun initialChannelIndex(channels: List<BaseItemDto>, currentId: UUID?): Int =
	channels.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
