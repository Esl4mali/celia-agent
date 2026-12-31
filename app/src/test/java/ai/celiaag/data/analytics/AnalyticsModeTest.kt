package ai.celiaag.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

class AnalyticsModeTest {
    private val released = "ccf2c681063ba941641519e4eac7f024e92880ccd06eed5070daa9717380f315"

    @Test fun onlyTheOfficialReleasePackageAndSignerCanReport() {
        fun release(signer: String?) = AnalyticsMode.resolve(false, false, "ai.celiaag") { signer }
        assertEquals(AnalyticsMode.LIVE, release(released))
        assertEquals(AnalyticsMode.HIDDEN, release("1".repeat(64)))
        assertEquals(AnalyticsMode.HIDDEN, release(null))
        assertEquals(AnalyticsMode.HIDDEN, AnalyticsMode.resolve(false, false, "ai.celiaag") { error("unavailable") })
        assertEquals(AnalyticsMode.HIDDEN, AnalyticsMode.resolve(false, false, "ai.forkapp") { released })
    }

    @Test fun alphaIsHiddenAndDebugNeverUsesTheReleaseClient() {
        assertEquals(AnalyticsMode.HIDDEN, AnalyticsMode.resolve(true, false, "ai.celiaag") { released })
        assertEquals(AnalyticsMode.HIDDEN, AnalyticsMode.resolve(true, true, "ai.celialp") { released })
        assertEquals(AnalyticsMode.PREVIEW, AnalyticsMode.resolve(false, true, "ai.celiadv") { null })
        assertEquals(AnalyticsMode.PREVIEW, AnalyticsMode.resolve(false, true, "ai.celiaag") { released })
    }
}
