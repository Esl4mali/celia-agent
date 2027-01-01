package ai.celiaag.ui.components

import ai.celiaag.domain.model.RequestUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickControlsTest {
    @Test fun readsTheUsedShareFromTheContextLabel() {
        assertEquals(.38f, contextFraction("Context 38%"))
        assertEquals(.07f, contextFraction("السياق ≈7%"))
        assertEquals(1f, contextFraction("Context 140%"))
        assertNull(contextFraction("Context 12.4k used"))
    }

    @Test fun keepsContextThenPermissionsThenEffort() {
        assertEquals(listOf(ChipOrder.Context, ChipOrder.Mode, ChipOrder.Effort), QuickOrder)
    }

    @Test fun classifiesContextUsageLevels() {
        assertEquals(ContextLevel.Idle, contextLevel(null))
        assertEquals(ContextLevel.Idle, contextLevel(0f))
        assertEquals(ContextLevel.Low, contextLevel(.25f))
        assertEquals(ContextLevel.Low, contextLevel(.49f))
        assertEquals(ContextLevel.Medium, contextLevel(.50f))
        assertEquals(ContextLevel.Medium, contextLevel(.74f))
        assertEquals(ContextLevel.High, contextLevel(.75f))
        assertEquals(ContextLevel.High, contextLevel(.89f))
        assertEquals(ContextLevel.Critical, contextLevel(.90f))
        assertEquals(ContextLevel.Critical, contextLevel(1f))
        assertEquals(ContextLevel.Critical, contextLevel(1.2f))
    }

    @Test fun classifiesPromptCacheState() {
        val now = 10_000_000L
        assertEquals(CacheState.Inactive, cacheState(RequestUsage(), now))
        assertEquals(CacheState.Inactive, cacheState(RequestUsage(cacheRead = 100, atMs = now, ttlMs = 300_000L, compacted = true), now))
        assertEquals(CacheState.Active, cacheState(RequestUsage(cacheRead = 100, atMs = now - 60_000L, ttlMs = 300_000L), now))
        assertEquals(CacheState.Expiring, cacheState(RequestUsage(cacheRead = 100, atMs = now - 260_000L, ttlMs = 300_000L), now))
        assertEquals(CacheState.Expired, cacheState(RequestUsage(cacheRead = 100, atMs = now - 300_000L, ttlMs = 300_000L), now))
        assertEquals(CacheState.Active, cacheState(RequestUsage(cacheRead = 100), now))
        assertEquals(CacheState.Active, cacheState(RequestUsage(cacheWrite = 50), now))
    }
}
