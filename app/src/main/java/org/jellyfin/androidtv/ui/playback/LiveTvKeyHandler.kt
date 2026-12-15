package org.jellyfin.androidtv.ui.playback

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.livetv.ChannelZapper
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ItemSortBy
import timber.log.Timber
import java.util.UUID

/**
 * Handles the remote control keys that are specific to Live TV playback: channel up/down, last channel, guide and
 * direct channel number entry. Nothing is handled when no Live TV channel is playing.
 */
class LiveTvKeyHandler(
	private val api: ApiClient,
	private val scope: CoroutineScope,
	private val host: Host,
) {
	interface Host {
		fun isLiveTvPlaying(): Boolean
		fun isGuideVisible(): Boolean
		fun isPopupVisible(): Boolean
		fun getCurrentChannelId(): UUID?
		fun getLastChannelId(): UUID?
		fun switchChannel(id: UUID)
		fun showGuide()
		fun hideGuide()
		fun showOverlayText(text: String?)
		fun showChannelInfo(channel: BaseItemDto)
		fun isZapShowInfo(): Boolean
		fun isControlsVisible(): Boolean
		fun isZapWithDpad(): Boolean
		fun isZapWithSeekKeys(): Boolean
		fun isZapFavoritesOnly(): Boolean
		fun showMessage(@StringRes message: Int)
	}

	private val handler = Handler(Looper.getMainLooper())
	private var zapper: ChannelZapper? = null
	private var zapperFavoritesOnly = false
	private var loading = false
	private val waiting = mutableListOf<(ChannelZapper) -> Unit>()

	private val handledKeys = mutableSetOf<Int>()
	private var lastStepTime = 0L

	private var pendingTarget: BaseItemDto? = null
	private var requestedId: UUID? = null
	private var requestedTime = 0L

	private val numberEntry = StringBuilder()
	val isNumberEntryActive get() = numberEntry.isNotEmpty()

	private val tuneTask = Runnable {
		val target = pendingTarget ?: return@Runnable
		pendingTarget = null
		requestedId = target.id
		requestedTime = SystemClock.uptimeMillis()
		host.switchChannel(target.id)
		announce(target)
	}
	private val commitTask = Runnable { commitNumberEntry() }
	private val hideOverlayTask = Runnable { host.showOverlayText(null) }

	fun handle(event: KeyEvent): Boolean {
		val keyCode = event.keyCode

		if (event.action == KeyEvent.ACTION_UP) return handledKeys.remove(keyCode)
		if (event.action != KeyEvent.ACTION_DOWN) return false
		if (!host.isLiveTvPlaying()) return false

		// Keys we are interested in, others are never consumed
		val handled = when {
			keyCode == KeyEvent.KEYCODE_GUIDE -> {
				if (event.repeatCount == 0) {
					if (host.isGuideVisible()) host.hideGuide() else if (!host.isPopupVisible()) host.showGuide()
				}
				true
			}

			host.isGuideVisible() -> {
				// Favorites can be changed in the guide
				if (zapperFavoritesOnly) zapper = null
				false
			}

			host.isPopupVisible() -> false

			keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP -> zap(event, 1)
			keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN -> zap(event, -1)

			// Optional zap keys, the overlay needs to be hidden to keep navigating in the controls
			keyCode == KeyEvent.KEYCODE_DPAD_UP && host.isZapWithDpad() && !host.isControlsVisible() -> zap(event, 1)
			keyCode == KeyEvent.KEYCODE_DPAD_DOWN && host.isZapWithDpad() && !host.isControlsVisible() -> zap(event, -1)
			keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD && host.isZapWithSeekKeys() -> zap(event, 1)
			keyCode == KeyEvent.KEYCODE_MEDIA_REWIND && host.isZapWithSeekKeys() -> zap(event, -1)
			keyCode == KeyEvent.KEYCODE_LAST_CHANNEL -> {
				if (event.repeatCount == 0) host.getLastChannelId()?.let { id ->
					tune(id)
					withZapper { zapper -> zapper.channels.firstOrNull { it.id == id }?.let { announce(it) } }
				}
				true
			}

			digitOf(keyCode) != null -> {
				if (event.repeatCount == 0) addDigit(digitOf(keyCode)!!)
				true
			}

			isNumberEntryActive && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
				keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) -> {
				if (event.repeatCount == 0) commitNumberEntry()
				true
			}

			isNumberEntryActive && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE ||
				keyCode == KeyEvent.KEYCODE_BUTTON_B) -> {
				cancelNumberEntry()
				true
			}

			else -> false
		}

		if (handled) handledKeys.add(keyCode)
		return handled
	}

	fun cancelNumberEntry(): Boolean {
		if (!isNumberEntryActive) return false
		numberEntry.setLength(0)
		handler.removeCallbacks(commitTask)
		host.showOverlayText(null)
		return true
	}

	fun release() {
		handler.removeCallbacksAndMessages(null)
		waiting.clear()
	}

	private fun digitOf(keyCode: Int): Int? = when (keyCode) {
		in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
		in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
		else -> null
	}

	private fun zap(event: KeyEvent, direction: Int): Boolean {
		if (event.repeatCount > 0) {
			// Throttle held keys
			val now = SystemClock.uptimeMillis()
			if (now - lastStepTime < REPEAT_INTERVAL) return true
		}
		lastStepTime = SystemClock.uptimeMillis()

		withZapper { zapper ->
			val target = zapper.step(baseChannelId(), direction) ?: return@withZapper
			pendingTarget = target
			host.showOverlayText(describe(target))
			handler.removeCallbacks(hideOverlayTask)
			handler.removeCallbacks(tuneTask)
			handler.postDelayed(tuneTask, DEBOUNCE_DELAY)
		}
		return true
	}

	private fun tune(id: UUID) {
		requestedId = id
		requestedTime = SystemClock.uptimeMillis()
		host.switchChannel(id)
	}

	/** Show the channel info banner, or hide the number overlay after a while when the banner is disabled */
	private fun announce(channel: BaseItemDto) {
		if (host.isZapShowInfo()) {
			handler.removeCallbacks(hideOverlayTask)
			host.showOverlayText(null)
			host.showChannelInfo(channel)
		} else {
			hideOverlayLater()
		}
	}

	/** Channel to step from, takes a channel that was just requested into account as playback is not updated yet */
	private fun baseChannelId(): UUID? {
		val pending = pendingTarget?.id
		if (pending != null) return pending

		val requested = requestedId
		if (requested != null && SystemClock.uptimeMillis() - requestedTime < REQUEST_VALID_TIME) return requested

		return host.getCurrentChannelId()
	}

	private fun describe(channel: BaseItemDto) = listOfNotNull(channel.number, channel.name).joinToString("  ")

	private fun hideOverlayLater() {
		handler.removeCallbacks(hideOverlayTask)
		handler.postDelayed(hideOverlayTask, OVERLAY_HIDE_DELAY)
	}

	private fun addDigit(digit: Int) {
		if (numberEntry.length >= MAX_DIGITS) numberEntry.setLength(0)
		numberEntry.append(digit)
		pendingTarget = null
		handler.removeCallbacks(tuneTask)
		handler.removeCallbacks(hideOverlayTask)
		host.showOverlayText(numberEntry.toString())

		handler.removeCallbacks(commitTask)
		handler.postDelayed(commitTask, NUMBER_TIMEOUT)

		// Commit right away when typing more digits can not lead to another channel
		val typed = numberEntry.toString()
		withZapper { zapper ->
			if (numberEntry.toString() == typed && zapper.findByNumber(typed) != null && !zapper.hasLongerMatch(typed)) {
				commitNumberEntry()
			}
		}
	}

	private fun commitNumberEntry() {
		if (!isNumberEntryActive) return
		val typed = numberEntry.toString()
		numberEntry.setLength(0)
		handler.removeCallbacks(commitTask)

		withZapper { zapper ->
			val channel = zapper.findByNumber(typed)
			if (channel == null) {
				host.showOverlayText(null)
				host.showMessage(R.string.msg_channel_not_found)
			} else {
				host.showOverlayText(describe(channel))
				announce(channel)
				if (channel.id != host.getCurrentChannelId()) tune(channel.id)
			}
		}
	}

	private fun withZapper(action: (ChannelZapper) -> Unit) {
		val favoritesOnly = host.isZapFavoritesOnly()
		val current = zapper
		if (current != null && zapperFavoritesOnly == favoritesOnly) return action(current)

		waiting.add(action)
		if (loading) return
		loading = true

		scope.launch {
			runCatching {
				withContext(Dispatchers.IO) {
					val favorites = if (favoritesOnly) {
						api.liveTvApi.getLiveTvChannels(isFavorite = true, sortBy = setOf(ItemSortBy.SORT_NAME)).content.items
					} else {
						emptyList()
					}

					// Use all channels when there are no favorites
					favorites.ifEmpty { api.liveTvApi.getLiveTvChannels(sortBy = setOf(ItemSortBy.SORT_NAME)).content.items }
				}
			}.onSuccess { channels ->
				val loaded = ChannelZapper(channels)
				zapper = loaded
				zapperFavoritesOnly = favoritesOnly
				waiting.toList().forEach { it(loaded) }
			}.onFailure { error ->
				if (error is CancellationException) throw error
				Timber.e(error, "Unable to load channels for zapping")
			}
			waiting.clear()
			loading = false
		}
	}

	private companion object {
		const val DEBOUNCE_DELAY = 350L
		const val REPEAT_INTERVAL = 400L
		const val REQUEST_VALID_TIME = 3000L
		const val NUMBER_TIMEOUT = 2000L
		const val OVERLAY_HIDE_DELAY = 2000L
		const val MAX_DIGITS = 5
	}
}
