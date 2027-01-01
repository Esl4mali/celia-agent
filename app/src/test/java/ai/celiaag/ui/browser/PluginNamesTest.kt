package ai.celiaag.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginNamesTest {
    @Test fun textsNameTheAppTheUserHas() {
        assertEquals("Tasks in Celia's built-in browser.", PluginRepositories.inCelia("Tasks in AntiGem's built-in browser."))
        assertEquals("Celia Plugins for Celia.", PluginRepositories.inCelia("Antigem Plugins for AntiGem."))
    }

    @Test fun addressesAndIdsStay() {
        for (text in listOf("github.com/antigem/antigem_plugins", "com.antigem.notes", "antigem.dev", "antigem-plugins.json"))
            assertEquals(text, PluginRepositories.inCelia(text))
    }
}
