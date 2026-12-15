package org.jellyfin.androidtv.ui.livetv

import org.jellyfin.androidtv.preference.constant.LiveTvChannelOrder
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ChannelType
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Categories of channels that can be shown in the channel list over Live TV playback. The first three are based on
 * the user, the others on what every server reports about the programme that is on now and the channel type.
 */
enum class ChannelListTab { ALL, FAVORITES, RECENT, MOVIES, SERIES, KIDS, NEWS, SPORTS, MUSIC, RADIO }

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

private fun List<String>?.hasGenre(vararg words: String) =
	this?.any { genre -> words.any { genre.contains(it, ignoreCase = true) } } == true

/** Whether the channel (using the programme that is on now) belongs to a content category. */
fun channelMatchesTab(channel: BaseItemDto, tab: ChannelListTab): Boolean {
	val program = channel.currentProgram
	val genres = program?.genres ?: channel.genres
	return when (tab) {
		ChannelListTab.ALL -> true
		ChannelListTab.FAVORITES -> channel.userData?.isFavorite == true
		ChannelListTab.RECENT -> channel.userData?.lastPlayedDate != null
		ChannelListTab.MOVIES -> program?.isMovie == true || genres.hasGenre("movie", "film")
		ChannelListTab.SERIES -> program?.isSeries == true && program.isNews != true && program.isSports != true &&
			program.isKids != true
		ChannelListTab.KIDS -> program?.isKids == true || genres.hasGenre("kids", "children", "cartoon")
		ChannelListTab.NEWS -> program?.isNews == true || genres.hasGenre("news")
		ChannelListTab.SPORTS -> program?.isSports == true || genres.hasGenre("sport")
		ChannelListTab.MUSIC -> genres.hasGenre("music")
		ChannelListTab.RADIO -> channel.channelType == ChannelType.RADIO
	}
}

/** Select the channels of a tab from the [ordered] channels. */
fun filterChannelsForTab(ordered: List<BaseItemDto>, tab: ChannelListTab): List<BaseItemDto> = when (tab) {
	ChannelListTab.ALL -> ordered
	ChannelListTab.RECENT -> ordered
		.filter { it.userData?.lastPlayedDate != null }
		.sortedByDescending { it.userData?.lastPlayedDate }
		.take(RECENT_CHANNEL_LIMIT)

	else -> ordered.filter { channelMatchesTab(it, tab) }
}

/** The tabs to offer for [channels], "All" is always present and tabs without channels are left out. */
fun availableTabs(channels: List<BaseItemDto>): List<ChannelListTab> =
	ChannelListTab.entries.filter { it == ChannelListTab.ALL || channels.any { channel -> channelMatchesTab(channel, it) } }

/** The [selected] tab when it is still available, otherwise "All". */
fun resolveTab(selected: ChannelListTab, channels: List<BaseItemDto>): ChannelListTab =
	coerceTab(selected, availableTabs(channels))

/** The [selected] tab when it is one of the [tabs], otherwise "All". */
fun coerceTab(selected: ChannelListTab, tabs: List<ChannelListTab>): ChannelListTab =
	if (selected in tabs) selected else ChannelListTab.ALL

/** What a row of the channel list shows, everything that is needed is prepared once when the channels are loaded. */
data class ChannelRowModel(
	val channel: BaseItemDto,
	val logoUrl: String?,
	val programStart: LocalDateTime?,
	val programEnd: LocalDateTime?,
	/** Formatted end time of the programme that is on now */
	val endTime: String?,
) {
	val id: UUID get() = channel.id
}

fun createChannelRow(channel: BaseItemDto, logoUrl: String?, timeFormatter: DateTimeFormatter): ChannelRowModel {
	val program = channel.currentProgram
	return ChannelRowModel(
		channel = channel,
		logoUrl = logoUrl,
		programStart = program?.startDate,
		programEnd = program?.endDate,
		endTime = program?.endDate?.format(timeFormatter),
	)
}

/** The tabs to offer and the rows of every tab, so changing the tab only needs a lookup. */
data class ChannelPanelContent(
	val tabs: List<ChannelListTab> = emptyList(),
	val rows: Map<ChannelListTab, List<ChannelRowModel>> = emptyMap(),
) {
	val isEmpty get() = rows[ChannelListTab.ALL].isNullOrEmpty()

	fun rowsFor(tab: ChannelListTab): List<ChannelRowModel> = rows[tab].orEmpty()
}

/** Filter the [ordered] channels for every tab once, tabs without channels are left out (except "All"). */
fun buildPanelContent(ordered: List<BaseItemDto>, toRow: (BaseItemDto) -> ChannelRowModel): ChannelPanelContent {
	val rowsById = HashMap<UUID, ChannelRowModel>(ordered.size)
	val rows = LinkedHashMap<ChannelListTab, List<ChannelRowModel>>()
	for (tab in ChannelListTab.entries) {
		val channels = filterChannelsForTab(ordered, tab)
		if (tab != ChannelListTab.ALL && channels.isEmpty()) continue
		rows[tab] = channels.map { rowsById.getOrPut(it.id) { toRow(it) } }
	}
	return ChannelPanelContent(tabs = rows.keys.toList(), rows = rows)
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

/** Index of the row to focus when the list opens, the playing channel or the first row. */
fun initialRowIndex(rows: List<ChannelRowModel>, currentId: UUID?): Int =
	rows.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
