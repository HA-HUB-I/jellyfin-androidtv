package org.jellyfin.androidtv.ui.playback

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.util.getTimeFormatter
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ItemSortBy
import timber.log.Timber
import java.time.LocalDateTime

/**
 * Banner shown at the bottom of the player for a few seconds after switching Live TV channels. It shows the
 * channel and, when the guide data can be loaded, the current programme with its progress and the next programme.
 */
class ChannelBannerView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {
	private val channelText: TextView
	private val nowRow: View
	private val nowTitle: TextView
	private val nowTime: TextView
	private val progress: ProgressBar
	private val nextRow: View
	private val nextTitle: TextView
	private val nextTime: TextView

	private var loadJob: Job? = null

	/** Id of the channel currently displayed, null when the banner is hidden */
	var channelId: java.util.UUID? = null
		private set
	private val hideTask = Runnable { hide() }

	init {
		orientation = VERTICAL
		setBackgroundResource(R.color.black_transparent)
		LayoutInflater.from(context).inflate(R.layout.view_channel_banner, this)

		channelText = findViewById(R.id.channel_banner_channel)
		nowRow = findViewById(R.id.channel_banner_now_row)
		nowTitle = findViewById(R.id.channel_banner_now_title)
		nowTime = findViewById(R.id.channel_banner_now_time)
		progress = findViewById(R.id.channel_banner_progress)
		nextRow = findViewById(R.id.channel_banner_next_row)
		nextTitle = findViewById(R.id.channel_banner_next_title)
		nextTime = findViewById(R.id.channel_banner_next_time)
		progress.max = ChannelBannerLogic.MAX_PROGRESS
		isVisible = false
	}

	/**
	 * Show the banner for [channel], replaces what was shown before. Loading is cancelled when called again
	 * so only the latest channel is ever displayed.
	 */
	fun show(api: ApiClient, scope: CoroutineScope, channel: BaseItemDto) {
		loadJob?.cancel()
		channelId = channel.id

		channelText.text = listOfNotNull(channel.number, channel.name).joinToString("  ")
		bind(NowNext(null, null))
		isVisible = true
		scheduleHide()

		loadJob = scope.launch {
			val nowNext = try {
				withContext(Dispatchers.IO) {
					val now = LocalDateTime.now()
					val programs = api.liveTvApi.getLiveTvPrograms(
						channelIds = listOf(channel.id),
						minEndDate = now,
						sortBy = setOf(ItemSortBy.START_DATE),
						limit = 2,
						enableImages = false,
						enableTotalRecordCount = false,
					).content.items
					ChannelBannerLogic.selectNowNext(programs, now)
				}
			} catch (error: CancellationException) {
				throw error
			} catch (error: Exception) {
				Timber.w(error, "Unable to load programmes for channel banner")
				return@launch
			}

			bind(nowNext)
		}
	}

	fun hide() {
		loadJob?.cancel()
		loadJob = null
		removeCallbacks(hideTask)
		channelId = null
		isVisible = false
	}

	private fun scheduleHide() {
		removeCallbacks(hideTask)
		postDelayed(hideTask, DISPLAY_TIME)
	}

	private fun bind(info: NowNext) {
		val formatter = context.getTimeFormatter()
		val now = info.now
		val next = info.next

		val nowStart = now?.startDate
		val nowEnd = now?.endDate
		nowRow.isVisible = now != null && nowStart != null && nowEnd != null
		progress.isVisible = nowRow.isVisible
		if (now != null && nowStart != null && nowEnd != null) {
			nowTitle.text = now.name
			nowTime.text = context.getString(
				R.string.lbl_channel_banner_time_range,
				formatter.format(nowStart),
				formatter.format(nowEnd),
			)
			progress.progress = ChannelBannerLogic.progress(nowStart, nowEnd, LocalDateTime.now())
		}

		val nextStart = next?.startDate
		nextRow.isVisible = next != null && nextStart != null
		if (next != null && nextStart != null) {
			nextTitle.text = next.name
			nextTime.text = formatter.format(nextStart)
		}
	}

	override fun onDetachedFromWindow() {
		hide()
		super.onDetachedFromWindow()
	}

	private companion object {
		const val DISPLAY_TIME = 4500L
	}
}
