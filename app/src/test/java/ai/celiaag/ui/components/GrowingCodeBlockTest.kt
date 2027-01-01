package ai.celiaag.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrowingCodeBlockTest {
    private val earlier = CachedCodeBlock(
        AnnotatedString.Builder("val a").apply { addStyle(SpanStyle(Color.Red), 0, 3) }.toAnnotatedString(),
        AnnotatedString("val a"), 1, false)

    @Test fun addedTextKeepsTheEarlierColours() {
        val block = CodeBlockCache.extend(earlier, "val a = 1\nval b")
        assertEquals("val a = 1\nval b", block.fullText.text)
        assertEquals(2, block.lineCount)
        assertEquals(listOf(0 to 3), block.fullText.spanStyles.map { it.start to it.end })
    }

    @Test fun differentTextDropsThem() {
        val block = CodeBlockCache.extend(earlier, "fun b()")
        assertEquals("fun b()", block.fullText.text)
        assertTrue(block.fullText.spanStyles.isEmpty())
    }
}
