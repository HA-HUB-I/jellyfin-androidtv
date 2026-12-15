package org.jellyfin.androidtv.ui.playback

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalDateTime
import java.util.UUID

class ChannelBannerLogicTests : FunSpec({
	val base = LocalDateTime.of(2025, 1, 1, 20, 0)

	fun program(name: String, startMinute: Long, endMinute: Long) = BaseItemDto(
		id = UUID.randomUUID(),
		type = BaseItemKind.PROGRAM,
		name = name,
		startDate = base.plusMinutes(startMinute),
		endDate = base.plusMinutes(endMinute),
	)

	val past = program("past", -60, 0)
	val current = program("current", 0, 30)
	val following = program("following", 30, 60)

	test("selects the running programme and the one after it") {
		val result = ChannelBannerLogic.selectNowNext(listOf(following, past, current), base.plusMinutes(10))
		result.now shouldBe current
		result.next shouldBe following
	}

	test("a programme that ends exactly now is no longer running") {
		val result = ChannelBannerLogic.selectNowNext(listOf(current, following), base.plusMinutes(30))
		result.now shouldBe following
		result.next shouldBe null
	}

	test("handles a gap in the schedule and missing data") {
		val result = ChannelBannerLogic.selectNowNext(listOf(following), base.plusMinutes(10))
		result.now shouldBe null
		result.next shouldBe following

		ChannelBannerLogic.selectNowNext(emptyList(), base) shouldBe NowNext(null, null)
	}

	test("progress is clamped between 0 and the maximum") {
		ChannelBannerLogic.progress(base, base.plusMinutes(30), base.plusMinutes(15)) shouldBe 500
		ChannelBannerLogic.progress(base, base.plusMinutes(30), base.minusMinutes(5)) shouldBe 0
		ChannelBannerLogic.progress(base, base.plusMinutes(30), base.plusMinutes(45)) shouldBe ChannelBannerLogic.MAX_PROGRESS
		ChannelBannerLogic.progress(base, base, base) shouldBe 0
	}
})
