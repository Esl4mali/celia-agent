package ai.celiaag.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerRowTest {
    // The row is 48 dp narrower than the screen.
    private fun row(screen: Int, stop: Boolean = false, regular: Dp = 40.dp) =
        composerRow((screen - 48).dp, 96.dp, regular, quick = true, stop = stop, call = !stop, dictate = true)

    @Test fun aSmallPhoneKeepsTheQuickControls() {
        for (stop in listOf(false, true)) {
            val row = row(360, stop)
            assertTrue(row.showQuick)
            assertFalse(row.narrow)
            assertEquals(36.dp, row.button)
        }
    }

    @Test fun aNormalPhoneKeepsTheUsualSizes() {
        val row = row(412)
        assertTrue(row.showQuick)
        assertEquals(40.dp, row.button)
        assertEquals(34.dp, row.quickSlot)
    }

    @Test fun aTinyWindowFallsBackToTheMenu() {
        val row = row(280)
        assertFalse(row.showQuick)
        assertTrue(row.dictate)
        assertEquals(40.dp, row.button)
    }

    @Test fun talkBackTargetsNeverShrink() {
        assertEquals(48.dp, row(360, regular = 48.dp).button)
    }
}
