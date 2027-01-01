package ai.celiaag.ui.components

import ai.celiaag.domain.model.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyControlsTest {
    @Test fun reasoningIsAlreadyIncludedAndReportedTotalsWin() {
        val usage = TokenUsage(promptTokens = 50, outputTokens = 20, reasoningTokens = 12,
            cachedTokens = 150, cacheCreationTokens = 4)
        assertEquals(224L, usage.replyTotal)
        assertEquals(75, usage.cacheReadPercent)
        assertEquals(210L, usage.copy(totalTokens = 210).replyTotal)
    }

    @Test fun cachedOnlyAndLargeRepliesHaveValidCounts() {
        assertEquals(0, TokenUsage().cacheReadPercent)
        assertEquals(100, TokenUsage(cachedTokens = 70).cacheReadPercent)
        val large = TokenUsage(promptTokens = 1_500_000_000, cachedTokens = 1_500_000_000)
        assertEquals(50, large.cacheReadPercent)
        assertEquals(3_000_000_000L, large.replyTotal)
    }

    @Test fun progressUsesTheCurrentSentenceAndClampsSpeechEngineRanges() {
        assertEquals(0f, readingProgress(0, 0, 0, 0), 0f)
        assertEquals(.25f, readingProgress(1, 4, -1, 20), 0f)
        assertEquals(.375f, readingProgress(1, 4, 10, 20), 0f)
        assertEquals(.75f, readingProgress(3, 4, 14, 0), 0f)
        assertEquals(1f, readingProgress(3, 4, 40, 20), 0f)
    }

    @Test fun formatsShortModelNamesAndResolvesPrecedence() {
        assertEquals("model-id", shortModelName("example/model-id"))
        assertEquals("sonnet-4", shortModelName("anthropic/claude-sonnet-4"))
        assertEquals("Gemini 2.5 Pro", shortModelName("MODEL_GEMINI_2.5_PRO"))
        assertEquals("Gemini 3 Flash", shortModelName("Gemini 3 Flash"))
        assertEquals("usage-model", resolvedReplyModel(TokenUsage(model = "usage-model"), "display", "id"))
        assertEquals("display", resolvedReplyModel(TokenUsage(model = ""), "display", "id"))
        assertEquals("id", resolvedReplyModel(null, " ", "id"))
        assertEquals(null, resolvedReplyModel(null, "", null))
    }
}
