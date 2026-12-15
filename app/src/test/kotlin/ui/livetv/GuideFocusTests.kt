package org.jellyfin.androidtv.ui.livetv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.LocalDateTime
import kotlin.random.Random

class GuideFocusTests : FunSpec({
	val base = LocalDateTime.of(2026, 1, 1, 20, 0)
	fun at(minutes: Long) = base.plusMinutes(minutes)

	fun naive(starts: List<LocalDateTime?>, ends: List<LocalDateTime?>) = IntArray(starts.size) { i ->
		val start = starts[i]
		if (start == null) -1 else ends.indexOfFirst { it != null && it.isAfter(start) }
	}

	test("maps each cell to the first cell of the other row that ends after its start") {
		val starts = listOf(at(0), at(30), at(60))
		val otherEnds = listOf(at(45), at(90))
		findOverlappingCells(starts, otherEnds).toList() shouldBe listOf(0, 0, 1)
	}

	test("a cell starting exactly at the end of another cell maps to the next one") {
		findOverlappingCells(listOf(at(30)), listOf(at(30), at(60))).toList() shouldBe listOf(1)
	}

	test("returns -1 when no cell qualifies or a row is empty") {
		findOverlappingCells(listOf(at(120)), listOf(at(30), at(60))).toList() shouldBe listOf(-1)
		findOverlappingCells(emptyList(), listOf(at(30))).toList() shouldBe emptyList()
		findOverlappingCells(listOf(at(0)), emptyList()).toList() shouldBe listOf(-1)
	}

	test("missing times are skipped") {
		findOverlappingCells(listOf(null, at(10)), listOf(null, at(30))).toList() shouldBe listOf(-1, 1)
	}

	test("unordered input gives the same result as a scan per cell") {
		val starts = listOf(at(60), at(0), at(30))
		val ends = listOf(at(90), at(45))
		findOverlappingCells(starts, ends).toList() shouldBe naive(starts, ends).toList()
	}

	test("random ordered rows match a scan per cell") {
		val random = Random(42)
		repeat(200) {
			var t = 0L
			val starts = List(random.nextInt(0, 12)) { t += random.nextLong(0, 40); at(t) }
			t = 0L
			val ends = List(random.nextInt(0, 12)) { t += random.nextLong(1, 40); at(t) }
			findOverlappingCells(starts, ends).toList() shouldBe naive(starts, ends).toList()
		}
	}
})
