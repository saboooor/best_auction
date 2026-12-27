package com.hacklab.best_auction.utils

import org.bukkit.inventory.ItemStack
import org.mockito.Mockito.*
import kotlin.test.*

class ItemCacheTest {
    private fun template() = mock(ItemStack::class.java).also { item ->
        `when`(item.clone()).thenAnswer { mock(ItemStack::class.java) }
    }

    @Test
    fun repeatedListingsDecodeOnceAndNeverExposeTheTemplate() {
        var decoded = 0
        val original = template()
        val cache = ItemCache { decoded++; original }
        val first = assertNotNull(cache.restore("data"))
        assertNotSame(original, first)
        repeat(36) { assertNotSame(first, cache.restore("data")) }
        assertEquals(1, decoded)
        verify(original, times(37)).clone()
    }

    @Test
    fun evictsLeastRecentlyUsedEntriesByCountAndSize() {
        val decoded = mutableListOf<String>()
        val cache = ItemCache(2, 5) { decoded.add(it); template() }
        listOf("a", "b", "a", "c", "b").forEach { cache.restore(it) }
        assertEquals(listOf("a", "b", "c", "b"), decoded)
        cache.restore("12345")
        cache.restore("b")
        assertEquals(listOf("12345", "b"), decoded.takeLast(2))
    }

    @Test
    fun skipsFailedAndOversizedPayloads() {
        var decoded = 0
        val cache = ItemCache(2, 5) { decoded++; if (it == "bad") null else template() }
        repeat(2) {
            assertNull(cache.restore("bad"))
            assertNotNull(cache.restore("too large"))
        }
        assertEquals(4, decoded)
        assertNull(ItemUtils.deserializeItemStack("not base64"))
    }
}
