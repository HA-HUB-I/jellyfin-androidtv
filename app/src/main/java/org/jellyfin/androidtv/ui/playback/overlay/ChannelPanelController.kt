package org.jellyfin.androidtv.ui.playback.overlay

import android.view.KeyEvent
import android.view.View
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.data.repository.ItemMutationRepository
import org.jellyfin.androidtv.preference.LiveTvPreferences
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.preference.constant.LiveTvChannelOrder
import org.jellyfin.androidtv.ui.livetv.GuideTiming
import org.jellyfin.androidtv.ui.livetv.ChannelPanelContent
import org.jellyfin.androidtv.ui.livetv.buildPanelContent
import org.jellyfin.androidtv.ui.livetv.createChannelRow
import org.jellyfin.androidtv.ui.livetv.orderChannelsForPanel
import org.jellyfin.androidtv.util.ImageHelper
import coil3.ImageLoader
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID

/** Rows of every category whose logos are loaded in advance when the channels arrive */
private const val PREFETCH_ROWS_PER_TAB = 12

/**
 * Shows a list of channels with the programme that is on now at the side of the screen while watching Live TV.
 * It is opened with D-pad right or down when the playback controls are hidden (OK shows the standard playback
 * controls). The optional zap with up/down preference is handled before this class and takes precedence over
 * opening the list with down. The channels are loaded in a single
 * request when the list opens and kept for the rest of the playback session.
 */
class ChannelPanelController(
	private val view: ChannelPanelView,
	private val scope: CoroutineScope,
	private val host: Host,
) : KoinComponent {
	interface Host {
		fun isLiveTvPlaying(): Boolean

		/** Whether the playback controls, the guide or a popup are visible */
		fun isOverlayBusy(): Boolean
		fun getCurrentChannelId(): UUID?
		fun switchChannel(id: UUID)

		/** Make sure the playback controls stay hidden */
		fun hideControls()
	}

	private val api by inject<ApiClient>()
	private val userPreferences by inject<UserPreferences>()
	private val liveTvPreferences by inject<LiveTvPreferences>()
	private val itemMutationRepository by inject<ItemMutationRepository>()
	private val imageHelper by inject<ImageHelper>()
	private val imageLoader by inject<ImageLoader>()

	/** The channels in list order, the rows of every category are derived from it. */
	private var channels: List<BaseItemDto> = emptyList()

	private var loadJob: Job? = null
	private var previousFocus: View? = null

	val isVisible get() = view.state.value.visible

	init {
		view.onSelect = { channel ->
			val current = host.getCurrentChannelId()
			close()
			if (channel.id != current) host.switchChannel(channel.id)
		}
		view.onToggleFavorite = ::toggleFavorite
		view.onClose = { close() }
	}

	/** Opens the list for D-pad right and down key presses. Returns true when the key was handled. */
	fun handleKey(event: KeyEvent): Boolean {
		if (event.action != KeyEvent.ACTION_DOWN) return false
		if (!isOpenKey(event.keyCode)) return false
		if (!userPreferences[UserPreferences.liveTvChannelPanel]) return false
		if (!host.isLiveTvPlaying() || host.isOverlayBusy()) return false

		// Ignore key repeats, a long press should not open and then act in the list
		if (event.repeatCount == 0) open()
		return true
	}

	private fun isOpenKey(keyCode: Int) = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
		keyCode == KeyEvent.KEYCODE_DPAD_DOWN

	fun open() {
		if (isVisible) return
		GuideTiming.restart("channel panel opened")
		host.hideControls()
		previousFocus = view.rootView?.findFocus()

		view.state.value = view.state.value.copy(
			visible = true,
			currentChannelId = host.getCurrentChannelId(),
			openCount = view.state.value.openCount + 1,
		)
		view.visibility = View.VISIBLE
		refresh()
	}

	/** Closes the list, returns false when it was not open. */
	fun close(): Boolean {
		if (!isVisible) return false
		view.state.value = view.state.value.copy(visible = false)
		view.visibility = View.GONE
		previousFocus?.takeIf { it.isAttachedToWindow }?.requestFocus()
		previousFocus = null
		return true
	}

	fun release() {
		loadJob?.cancel()
		view.state.value = view.state.value.copy(visible = false)
	}

	private fun refresh() {
		if (loadJob?.isActive == true) return
		view.state.value = view.state.value.copy(loading = true)

		val requestStart = GuideTiming.now()
		loadJob = scope.launch {
			runCatching {
				val order = LiveTvChannelOrder.fromString(liveTvPreferences[LiveTvPreferences.channelOrder])
				val favoritesFirst = liveTvPreferences[LiveTvPreferences.favsAtTop]

				withContext(Dispatchers.IO) {
					val items = api.liveTvApi.getLiveTvChannels(addCurrentProgram = true).content.items
					orderChannelsForPanel(items, order, favoritesFirst)
				}
			}.onSuccess { ordered ->
				GuideTiming.log("channel panel channels loaded", requestStart, "count=${ordered.size}")
				channels = ordered
				publishContent()
			}.onFailure { error ->
				if (error is CancellationException) throw error
				Timber.w(error, "Unable to load channels for the channel list")
				view.state.value = view.state.value.copy(loading = false)
			}
		}
	}

	/**
	 * Prepare the rows of all categories off the main thread so switching the category is a lookup, then show them
	 * and start loading the logos that are visible first.
	 */
	private suspend fun publishContent() {
		val source = channels
		val content = withContext(Dispatchers.Default) {
			val start = GuideTiming.now()
			buildPanelContent(source) { channel ->
				createChannelRow(channel, imageHelper.getPrimaryImageUrl(channel, height = CHANNEL_LOGO_HEIGHT), ChannelTimeFormatter)
			}.also { GuideTiming.log("channel panel rows built", start, "tabs=${it.tabs.size}") }
		}
		view.state.value = view.state.value.copy(content = content, loading = false)
		prefetchLogos(content)
	}

	/** Fill the memory cache with the logos at the top of every category, the rest is loaded when scrolled to. */
	private fun prefetchLogos(content: ChannelPanelContent) {
		val urls = content.rows.values
			.flatMap { rows -> rows.take(PREFETCH_ROWS_PER_TAB) }
			.mapNotNull { it.logoUrl }
			.distinct()
		urls.forEach { imageLoader.enqueue(channelLogoRequest(view.context, it)) }
	}

	private fun toggleFavorite(channel: BaseItemDto) {
		scope.launch {
			runCatching {
				itemMutationRepository.setFavorite(channel.id, !(channel.userData?.isFavorite ?: false))
			}.onSuccess { userData ->
				// The order is kept until the list opens again so rows do not jump below the focus
				channels = channels.map { if (it.id == channel.id) it.copy(userData = userData) else it }
				publishContent()
			}.onFailure { error ->
				if (error is CancellationException) throw error
				Timber.w(error, "Unable to change favorite")
			}
		}
	}
}
