package ai.celiaag.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingDirectionTest {
    @Test fun arabicReadsFromTheRightEvenWithEnglishTerms() {
        for (text in listOf(
            "النص العربي من اليمين",
            "Celia Agent هو برنامج للمحادثة",
            "شغّل Claude Code على الجوال",
            "استخدم `pnpm install --frozen-lockfile` أولًا",
            "افتح https://github.com/antigem/antigem_plugins من هنا"
        )) assertEquals(text, true, readsRightToLeft(text))
    }

    @Test fun englishReadsFromTheLeftEvenWhenItQuotesArabic() {
        for (text in listOf("Plain English text", "The word سلام means peace in Arabic"))
            assertEquals(text, false, readsRightToLeft(text))
    }

    @Test fun textWithoutWordsKeepsTheAppsSide() {
        for (text in listOf("", "123 - 45", "`code`")) assertNull(text, readsRightToLeft(text))
    }

    @Test fun controlColoursStayReadable() {
        for (surface in listOf(Color.White, Color(0xFF121212))) for (color in listOf(Color(0xFF00ACC1), Color(0xFF8B5CF6), Color(0xFFD97706))) {
            val a = readableTint(color, surface).luminance() + .05f
            val b = surface.luminance() + .05f
            assertTrue(maxOf(a, b) / minOf(a, b) >= 4.5f)
        }
    }
}
