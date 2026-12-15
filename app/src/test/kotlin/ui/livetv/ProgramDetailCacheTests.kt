package org.jellyfin.androidtv.ui.livetv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

class ProgramDetailCacheTests : FunSpec({
	fun program() = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.PROGRAM)

	test("returns stored items and null for unknown ids") {
		val cache = ProgramDetailCache(2)
		val item = program()
		cache[item.id] = item
		cache[item.id] shouldBe item
		cache[UUID.randomUUID()] shouldBe null
	}

	test("evicts the least recently used item when full") {
		val cache = ProgramDetailCache(2)
		val a = program()
		val b = program()
		val c = program()
		cache[a.id] = a
		cache[b.id] = b
		cache[a.id] // a is now more recent than b
		cache[c.id] = c
		cache[a.id] shouldBe a
		cache[b.id] shouldBe null
		cache[c.id] shouldBe c
	}

	test("clear removes everything") {
		val cache = ProgramDetailCache()
		val a = program()
		cache[a.id] = a
		cache.clear()
		cache[a.id] shouldBe null
	}
})
