package org.jellyfin.androidtv.ui.livetv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.preference.constant.LiveTvChannelOrder
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ChannelType
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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

	fun withProgram(
		name: String,
		genres: List<String>? = null,
		channelType: ChannelType? = null,
		movie: Boolean? = null,
		kids: Boolean? = null,
		news: Boolean? = null,
		sports: Boolean? = null,
		series: Boolean? = null,
	) = channel(null, name).copy(
		channelType = channelType,
		currentProgram = BaseItemDto(
			id = UUID.randomUUID(),
			type = BaseItemKind.PROGRAM,
			genres = genres,
			isMovie = movie,
			isKids = kids,
			isNews = news,
			isSports = sports,
			isSeries = series,
		),
	)

	test("content categories use programme flags and genres") {
		val film = withProgram("Film", movie = true)
		val filmGenre = withProgram("Film2", genres = listOf("Action Movie"))
		val cartoons = withProgram("Cartoons", kids = true)
		val headlines = withProgram("Headlines", genres = listOf("News"))
		val football = withProgram("Football", sports = true, series = true)
		val show = withProgram("Show", series = true)
		val radio = withProgram("Radio", genres = listOf("Pop Music"), channelType = ChannelType.RADIO)
		val list = listOf(film, filmGenre, cartoons, headlines, football, show, radio)

		filterChannelsForTab(list, ChannelListTab.MOVIES) shouldBe listOf(film, filmGenre)
		filterChannelsForTab(list, ChannelListTab.KIDS) shouldBe listOf(cartoons)
		filterChannelsForTab(list, ChannelListTab.NEWS) shouldBe listOf(headlines)
		filterChannelsForTab(list, ChannelListTab.SPORTS) shouldBe listOf(football)
		filterChannelsForTab(list, ChannelListTab.SERIES) shouldBe listOf(show)
		filterChannelsForTab(list, ChannelListTab.MUSIC) shouldBe listOf(radio)
		filterChannelsForTab(list, ChannelListTab.RADIO) shouldBe listOf(radio)
	}

	test("empty categories are hidden and a missing selection falls back to all") {
		availableTabs(emptyList()) shouldBe listOf(ChannelListTab.ALL)

		val list = listOf(withProgram("News", news = true), two, ten)
		availableTabs(list) shouldBe listOf(
			ChannelListTab.ALL,
			ChannelListTab.FAVORITES,
			ChannelListTab.RECENT,
			ChannelListTab.NEWS,
		)
		resolveTab(ChannelListTab.NEWS, list) shouldBe ChannelListTab.NEWS
		resolveTab(ChannelListTab.SPORTS, list) shouldBe ChannelListTab.ALL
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

	test("panel content has the rows of every available tab") {
		val ordered = orderChannelsForPanel(all, LiveTvChannelOrder.CHANNEL_NUMBER, false)
		val formatter = DateTimeFormatter.ofPattern("HH:mm")
		val content = buildPanelContent(ordered) { createChannelRow(it, "logo/${it.name}", formatter) }

		content.tabs shouldBe listOf(ChannelListTab.ALL, ChannelListTab.FAVORITES, ChannelListTab.RECENT)
		content.rowsFor(ChannelListTab.ALL).map { it.channel } shouldBe ordered
		content.rowsFor(ChannelListTab.FAVORITES).map { it.channel } shouldBe listOf(two, none)
		content.rowsFor(ChannelListTab.RECENT).map { it.channel } shouldBe listOf(ten, two)
		content.rowsFor(ChannelListTab.NEWS) shouldBe emptyList()
		content.isEmpty shouldBe false
		ChannelPanelContent().isEmpty shouldBe true
	}

	test("a channel has the same row model in every tab") {
		val ordered = orderChannelsForPanel(all, LiveTvChannelOrder.CHANNEL_NUMBER, false)
		val content = buildPanelContent(ordered) { createChannelRow(it, null, DateTimeFormatter.ISO_LOCAL_TIME) }

		val inAll = content.rowsFor(ChannelListTab.ALL).first { it.channel == two }
		val inFavorites = content.rowsFor(ChannelListTab.FAVORITES).first { it.channel == two }
		(inAll === inFavorites) shouldBe true
	}

	test("row models format the end time of the current programme") {
		val end = LocalDateTime.of(2026, 1, 1, 21, 30)
		val withProgram = one.copy(currentProgram = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.PROGRAM, endDate = end))
		val row = createChannelRow(withProgram, "logo", DateTimeFormatter.ofPattern("HH:mm"))

		row.endTime shouldBe "21:30"
		row.programEnd shouldBe end
		createChannelRow(one, null, DateTimeFormatter.ofPattern("HH:mm")).endTime shouldBe null
	}

	test("a tab that is no longer offered falls back to all") {
		coerceTab(ChannelListTab.NEWS, listOf(ChannelListTab.ALL, ChannelListTab.KIDS)) shouldBe ChannelListTab.ALL
		coerceTab(ChannelListTab.KIDS, listOf(ChannelListTab.ALL, ChannelListTab.KIDS)) shouldBe ChannelListTab.KIDS
	}

	test("the playing channel row is focused first") {
		val rows = listOf(one, two, ten).map { createChannelRow(it, null, DateTimeFormatter.ISO_LOCAL_TIME) }
		initialRowIndex(rows, ten.id) shouldBe 2
		initialRowIndex(rows, UUID.randomUUID()) shouldBe 0
		initialRowIndex(rows, null) shouldBe 0
	}
})
