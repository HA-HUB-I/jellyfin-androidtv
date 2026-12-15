package org.jellyfin.androidtv.ui.playback

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.ui.livetv.ChannelZapper
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ItemSortBy
import timber.log.Timber
import java.util.UUID

/**
 * Handles the remote control keys that are specific to Live TV playback: channel up/down, last channel, guide and
 * Nothing is handled when no Live TV channel is playing.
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
	}

	private val handler = Handler(Looper.getMainLooper())
	private var zapper: ChannelZapper? = null
	private var loading = false
	private val waiting = mutableListOf<(ChannelZapper) -> Unit>()

	private val handledKeys = mutableSetOf<Int>()
	private var lastStepTime = 0L

	private var pendingTarget: BaseItemDto? = null
	private var requestedId: UUID? = null
	private var requestedTime = 0L

	private val tuneTask = Runnable {
		val target = pendingTarget ?: return@Runnable
		pendingTarget = null
		requestedId = target.id
		requestedTime = SystemClock.uptimeMillis()
		host.switchChannel(target.id)
		hideOverlayLater()
	}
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

			host.isGuideVisible() || host.isPopupVisible() -> false

			keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP -> zap(event, 1)
			keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN -> zap(event, -1)
			keyCode == KeyEvent.KEYCODE_LAST_CHANNEL -> {
				if (event.repeatCount == 0) host.getLastChannelId()?.let { tune(it) }
				true
			}

			else -> false
		}

		if (handled) handledKeys.add(keyCode)
		return handled
	}

	fun release() {
		handler.removeCallbacksAndMessages(null)
		waiting.clear()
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

	private fun withZapper(action: (ChannelZapper) -> Unit) {
		val current = zapper
		if (current != null) return action(current)

		waiting.add(action)
		if (loading) return
		loading = true

		scope.launch {
			runCatching {
				withContext(Dispatchers.IO) {
					api.liveTvApi.getLiveTvChannels(
						sortBy = setOf(ItemSortBy.SORT_NAME),
					).content.items
				}
			}.onSuccess { channels ->
				val loaded = ChannelZapper(channels)
				zapper = loaded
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
		const val OVERLAY_HIDE_DELAY = 2000L
	}
}
