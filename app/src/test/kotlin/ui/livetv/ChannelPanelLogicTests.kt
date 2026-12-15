package org.jellyfin.androidtv.ui.livetv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.preference.constant.LiveTvChannelOrder
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.LocalDateTime
import java.util.UUID

class ChannelPanelLogicTests : FunSpec({
	fun channel(number: String?, name: String, favorite: Boolean = false, played: LocalDateTime? = null) = BaseItemDto(
		id = UUID.randomUUID(),
		type = BaseItemKind.TV_CHANNEL,
		number = number,
		name = name,
		userData = UserItemDataDto(
			playbackPositionTicks = 0,
			playCount = 0,
			isFavorite = favorite,
			played = false,
			key = "",
			itemId = UUID.randomUUID(),
			lastPlayedDate = played,
		),
	)

	val one = channel("1", "Zeta")
	val two = channel("2", "Alpha", favorite = true, played = LocalDateTime.of(2026, 1, 1, 10, 0))
	val ten = channel("10", "Beta", played = LocalDateTime.of(2026, 1, 2, 10, 0))
	val none = channel(null, "Gamma", favorite = true)
	val all = listOf(ten, none, one, two)

	test("favorites come first, then channel numbers with unnumbered channels last") {
		orderChannelsForPanel(all, LiveTvChannelOrder.LAST_PLAYED, true) shouldBe listOf(two, none, one, ten)
		orderChannelsForPanel(all, LiveTvChannelOrder.CHANNEL_NUMBER, false) shouldBe listOf(one, two, ten, none)
	}

	test("name order is respected") {
		orderChannelsForPanel(all, LiveTvChannelOrder.NAME, false) shouldBe listOf(two, ten, none, one)
	}

	test("tabs select favorites and the most recently played channels") {
		val ordered = orderChannelsForPanel(all, LiveTvChannelOrder.CHANNEL_NUMBER, false)
		filterChannelsForTab(ordered, ChannelListTab.ALL) shouldBe ordered
		filterChannelsForTab(ordered, ChannelListTab.FAVORITES) shouldBe listOf(two, none)
		filterChannelsForTab(ordered, ChannelListTab.RECENT) shouldBe listOf(ten, two)
	}

	test("progress is clamped and unknown without times") {
		val start = LocalDateTime.of(2026, 1, 1, 20, 0)
		val end = LocalDateTime.of(2026, 1, 1, 21, 0)
		programProgress(start, end, start.plusMinutes(15)) shouldBe (0.25f plusOrMinus 0.001f)
		programProgress(start, end, start.minusMinutes(5)) shouldBe 0f
		programProgress(start, end, end.plusMinutes(5)) shouldBe 1f
		programProgress(null, end, start) shouldBe null
		programProgress(end, start, start) shouldBe null
	}

	test("initial index is the playing channel or the first item") {
		initialChannelIndex(all, one.id) shouldBe 2
		initialChannelIndex(all, UUID.randomUUID()) shouldBe 0
		initialChannelIndex(all, null) shouldBe 0
	}
})
