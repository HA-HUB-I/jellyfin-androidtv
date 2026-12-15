package org.jellyfin.androidtv.ui.livetv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

class ChannelZapperTests : FunSpec({
	fun channel(number: String?, name: String = "c$number") = BaseItemDto(
		id = UUID.randomUUID(),
		type = BaseItemKind.TV_CHANNEL,
		number = number,
		name = name,
	)

	val ch10 = channel("10")
	val ch2 = channel("2")
	val ch21 = channel("2.1")
	val ch1 = channel("1")
	val none = channel(null, "zzz")
	val zapper = ChannelZapper(listOf(ch10, none, ch21, ch2, ch1))

	test("channels are sorted naturally by number with channels without number last") {
		zapper.channels shouldBe listOf(ch1, ch2, ch21, ch10, none)
	}

	test("step wraps around in both directions") {
		zapper.step(ch1.id, 1) shouldBe ch2
		zapper.step(none.id, 1) shouldBe ch1
		zapper.step(ch1.id, -1) shouldBe none
	}

	test("step starts at the ends for an unknown channel and ignores empty lists") {
		zapper.step(UUID.randomUUID(), 1) shouldBe ch1
		zapper.step(null, -1) shouldBe none
		ChannelZapper(emptyList()).step(ch1.id, 1) shouldBe null
	}

	test("find by number matches numerically") {
		zapper.findByNumber("2") shouldBe ch2
		zapper.findByNumber("02") shouldBe ch2
		zapper.findByNumber("2.1") shouldBe ch21
		zapper.findByNumber("99") shouldBe null
	}

	test("longer matches are detected") {
		zapper.hasLongerMatch("1") shouldBe true
		zapper.hasLongerMatch("10") shouldBe false
	}
})
