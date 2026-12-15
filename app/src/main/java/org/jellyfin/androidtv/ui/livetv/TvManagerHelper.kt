package org.jellyfin.androidtv.ui.livetv

import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.preference.LiveTvPreferences
import org.jellyfin.androidtv.preference.constant.LiveTvChannelOrder
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.LocationType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import org.koin.android.ext.android.inject
import timber.log.Timber
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

fun BaseItemDto.copyWithLastPlayedDate(
	lastPlayedDate: LocalDateTime,
) = copy(
	userData = userData?.copy(
		lastPlayedDate = lastPlayedDate,
	)
)

private val channelNumberChunks = Regex("\\d+|\\D+")

/** Split a channel number into alternating digit and non-digit chunks, null when the channel has no number. */
internal fun splitChannelNumber(number: String?): List<String>? {
	val trimmed = number?.trim().orEmpty()
	if (trimmed.isEmpty()) return null
	return channelNumberChunks.findAll(trimmed).map { it.value }.toList()
}

private fun compareChannelNumberChunks(first: List<String>?, second: List<String>?): Int {
	if (first == null || second == null) return (first == null).compareTo(second == null)

	for (i in 0 until minOf(first.size, second.size)) {
		val x = first[i]
		val y = second[i]
		val result = if (x[0].isDigit() && y[0].isDigit()) {
			val xDigits = x.trimStart('0')
			val yDigits = y.trimStart('0')
			// Compare by length first so very long numbers do not overflow
			xDigits.length.compareTo(yDigits.length).takeIf { it != 0 } ?: xDigits.compareTo(yDigits)
		} else {
			x.compareTo(y, ignoreCase = true)
		}
		if (result != 0) return result
	}
	return first.size.compareTo(second.size)
}

/**
 * Compare channel numbers in natural order (e.g. "2" < "10", "1.2" < "1.10").
 * Channels without a number are sorted last.
 */
internal fun compareChannelNumbers(a: String?, b: String?): Int =
	compareChannelNumberChunks(splitChannelNumber(a), splitChannelNumber(b))

private class ChannelSortKey(val channel: BaseItemDto) {
	// Split once per channel instead of once per comparison
	val number = splitChannelNumber(channel.number)
	val name = channel.name.orEmpty()
	val favorite = channel.userData?.isFavorite == true
}

internal fun Collection<BaseItemDto>.sortedByChannelOrder(
	order: LiveTvChannelOrder,
	favsAtTop: Boolean,
): List<BaseItemDto> {
	val byName = compareBy<ChannelSortKey, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
	val comparator = when (order) {
		LiveTvChannelOrder.CHANNEL_NUMBER -> Comparator<ChannelSortKey> { a, b -> compareChannelNumberChunks(a.number, b.number) }
			.then(byName)
		else -> byName
	}

	val keys = map(::ChannelSortKey)
	val sorted = if (favsAtTop) keys.sortedWith(compareByDescending<ChannelSortKey> { it.favorite }.then(comparator))
	else keys.sortedWith(comparator)
	return sorted.map { it.channel }
}

fun loadLiveTvChannels(
	fragment: Fragment,
	addCurrentProgram: Boolean = true,
	callback: (channels: Collection<BaseItemDto>?) -> Unit,
) {
	val liveTvPreferences by fragment.inject<LiveTvPreferences>()
	val api by fragment.inject<ApiClient>()

	val launchedAt = GuideTiming.now()
	fragment.viewLifecycleOwner.lifecycleScope.launch {
		GuideTiming.log("channels coroutine started", launchedAt)
		val channelOrder = LiveTvChannelOrder.fromString(liveTvPreferences[LiveTvPreferences.channelOrder])
		val favsAtTop = liveTvPreferences[LiveTvPreferences.favsAtTop]
		val sortDatePlayed = channelOrder == LiveTvChannelOrder.LAST_PLAYED

		runCatching {
			withContext(Dispatchers.IO) {
				val requestStart = GuideTiming.now()
				val channels = api.liveTvApi.getLiveTvChannels(
					addCurrentProgram = addCurrentProgram,
					enableFavoriteSorting = favsAtTop,
					sortBy = if (sortDatePlayed) setOf(ItemSortBy.DATE_PLAYED) else setOf(ItemSortBy.SORT_NAME),
					sortOrder = if (sortDatePlayed) SortOrder.DESCENDING else SortOrder.ASCENDING,
				).content.items
				GuideTiming.log("channels request and parse", requestStart, "count=${channels.size} addCurrentProgram=$addCurrentProgram")

				// Number and name orders are applied here because the server sort name is only an approximation
				val sortStart = GuideTiming.now()
				val ordered = if (sortDatePlayed) channels else channels.sortedByChannelOrder(channelOrder, favsAtTop)
				GuideTiming.log("channels sorted", sortStart, "count=${ordered.size}")
				ordered
			}
		}.fold(
			onSuccess = { channels ->
				GuideTiming.log("channels back on main thread")
				callback(channels)
			},
			onFailure = { error ->
				if (error is CancellationException) throw error
				callback(null)
			},
		)
	}
}

private const val PROGRAMS_CHANNEL_CHUNK_SIZE = 50

fun getPrograms(
	fragment: Fragment,
	channelIds: Array<UUID>,
	startTime: LocalDateTime,
	endTime: LocalDateTime,
	callback: (programs: Collection<BaseItemDto>?) -> Unit,
) {
	val api by fragment.inject<ApiClient>()

	fragment.viewLifecycleOwner.lifecycleScope.launch {
		// Channel ids are sent as query parameters, so a single request for hundreds of channels
		// can exceed the maximum URL length accepted by the server or a reverse proxy.
		val results = withContext(Dispatchers.IO) {
			channelIds.toList().chunked(PROGRAMS_CHANNEL_CHUNK_SIZE).mapIndexed { index, chunk ->
				async {
					val chunkStart = GuideTiming.now()
					runCatching {
						api.liveTvApi.getLiveTvPrograms(
							channelIds = chunk,
							enableImages = false,
							sortBy = setOf(ItemSortBy.START_DATE),
							maxStartDate = endTime,
							minEndDate = startTime,
						).content.items
					}.also { result ->
						GuideTiming.log("programs chunk ${index + 1} loaded", chunkStart, "channels=${chunk.size} programs=${result.getOrNull()?.size ?: "failed"}")
					}
				}
			}.awaitAll()
		}

		results.forEach { result ->
			result.exceptionOrNull()?.let { error ->
				if (error is CancellationException) throw error
				Timber.w(error, "Failed to load guide programs")
			}
		}

		// Partial results are still useful, only report a failure when nothing could be loaded
		val loaded = results.mapNotNull { it.getOrNull() }
		if (loaded.isEmpty() && results.isNotEmpty()) callback(null)
		else callback(loaded.flatten())
	}
}

fun getScheduleRows(
	fragment: Fragment,
	seriesTimerId: String?,
	callback: (timers: Map<LocalDate, List<BaseItemDto>>?) -> Unit,
) {
	val api by fragment.inject<ApiClient>()

	fragment.lifecycleScope.launch {
		runCatching {
			withContext(Dispatchers.IO) {
				api.liveTvApi.getTimers(
					seriesTimerId = seriesTimerId,
				).content.items
			}
		}.fold(
			onSuccess = { timers ->
				val groupedTimers = timers
					.filterNot { it.startDate == null }
					.map { timer ->
						timer.programInfo ?: BaseItemDto(
							id = requireNotNull(timer.id?.toUUIDOrNull()),
							channelName = timer.channelName,
							name = timer.name.orEmpty(),
							type = BaseItemKind.PROGRAM,
							mediaType = MediaType.UNKNOWN,
							timerId = timer.id,
							seriesTimerId = timer.seriesTimerId,
							startDate = timer.startDate,
							endDate = timer.endDate,
						)
					}
					.map { it.copy(locationType = LocationType.VIRTUAL) }
					.groupBy { it.startDate!!.toLocalDate() }

				callback(groupedTimers)
			},
			onFailure = {
				callback(null)
			},
		)
	}
}
