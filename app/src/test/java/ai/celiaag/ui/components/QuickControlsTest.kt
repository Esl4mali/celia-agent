package ai.celiaag.ui.components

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
}
