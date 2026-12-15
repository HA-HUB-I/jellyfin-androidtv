package org.jellyfin.androidtv.ui.livetv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.ui.GuideCellBadge
import org.jellyfin.androidtv.ui.selectGuideCellBadges

class GuideCellBadgesTests : FunSpec({
	fun select(
		isNew: Boolean = false,
		isPremiere: Boolean = false,
		isRepeat: Boolean = false,
		hasRating: Boolean = false,
		isHd: Boolean = false,
		showNew: Boolean = true,
		showPremiere: Boolean = true,
		showRepeat: Boolean = true,
		showHd: Boolean = true,
	) = selectGuideCellBadges(isNew, isPremiere, isRepeat, hasRating, isHd, showNew, showPremiere, showRepeat, showHd)

	test("nothing is shown for a plain programme") {
		select() shouldBe emptyList()
	}

	test("all labels keep their display order") {
		select(isNew = true, isRepeat = true, hasRating = true, isHd = true) shouldBe
			listOf(GuideCellBadge.NEW, GuideCellBadge.REPEAT, GuideCellBadge.RATING, GuideCellBadge.HD)
	}

	test("premiere replaces new when the premiere indicator is enabled") {
		select(isNew = true, isPremiere = true) shouldBe listOf(GuideCellBadge.PREMIERE)
	}

	test("new is shown for a premiere when the premiere indicator is disabled") {
		select(isNew = true, isPremiere = true, showPremiere = false) shouldBe listOf(GuideCellBadge.NEW)
	}

	test("disabled indicators are hidden but the rating is always shown") {
		select(isNew = true, isRepeat = true, isHd = true, hasRating = true, showNew = false, showRepeat = false, showHd = false) shouldBe
			listOf(GuideCellBadge.RATING)
	}
})
