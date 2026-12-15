package org.jellyfin.androidtv.ui.livetv

import android.view.View
import java.time.LocalDateTime
import java.util.UUID

interface LiveTvGuide {
	fun displayChannels(start: Int, max: Int)
	fun getCurrentLocalStartDate(): LocalDateTime
	fun showProgramOptions()
	fun setSelectedProgram(programView: View)
	fun refreshFavorite(channelId: UUID)
}
