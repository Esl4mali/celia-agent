package ai.celiaag.ui.models

import ai.celiaag.domain.model.AiModel
import ai.celiaag.domain.model.QuotaWindowUi
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPickerTest {
    private fun model(level: String, default: Boolean = false) = AiModel(
        id = "test-$level", displayName = "Neon ($level)", baseName = "Neon",
        tier = if (level == "xhigh") "Extra High" else level, levelKey = level, isDefault = default
    )

    @Test fun keepsCurrentModelAndCarriesCompatibleLevels() {
        val family = groupModelsByBaseName(listOf(model("high"), model("xhigh"), model("low", true))).single()
        assertEquals("test-high", family.pickVariant("test-high", "low").model.id)
        assertEquals("test-xhigh", family.pickVariant("other", "xhigh").model.id)
        assertEquals("test-xhigh", family.pickVariant("other", "Extra High").model.id)
        assertEquals("test-high", family.pickVariant("other", "High").model.id)
    }

    @Test fun fallsBackToServerDefaultThenMediumThenFirstLevel() {
        val models = listOf(model("high"), model("medium"), model("low"))
        fun fallback(rows: List<AiModel>) = groupModelsByBaseName(rows).single().pickVariant("other", "max").model.id
        assertEquals("test-high", fallback(listOf(model("high", true), model("medium"))))
        assertEquals("test-medium", fallback(models))
        assertEquals("test-low", fallback(listOf(model("high"), model("low"))))
    }

    @Test fun groupsOnceAndOrdersTheThinkingSelector() {
        val family = groupModelsByBaseName(listOf(model("high"), model("low"), model("xhigh"), model("low"))).single()
        assertEquals(listOf("low", "high", "xhigh"), family.variants.map { it.model.levelKey })
    }

    @Test fun searchIncludesVariantMetadataAndRetainsItsSiblings() {
        val family = groupModelsByBaseName(listOf(model("high"), model("low").copy(description = "Quick edits"))).single()
        assertTrue(family.matchesSearch("NEON"))
        assertTrue(family.matchesSearch("test-LOW"))
        assertTrue(family.matchesSearch("quick"))
        assertFalse(family.matchesSearch("missing"))
        assertEquals(2, family.variants.size)
    }

    @Test fun compactListsLeaveRoomForUsageAndSearch() {
        assertEquals(288.dp, modelPickerHeightCap(1))
        assertEquals(416.dp, modelPickerHeightCap(3))
        assertEquals(608.dp, modelPickerHeightCap(6))
        assertEquals(620.dp, modelPickerHeightCap(7))
        assertEquals(620.dp, modelPickerHeightCap(8))
        assertEquals(620.dp, modelPickerHeightCap(9))
        assertEquals(620.dp, modelPickerHeightCap(12))
        assertEquals(620.dp, modelPickerHeightCap(0))
    }

    @Test fun selectedRowIncludesGroupHeadingsAndLeadingTools() {
        val groups = listOf(listOf("A", "B"), listOf("C"))
        assertEquals(6, selectedModelRow(groups, offset = 2) { it == "C" })
        assertEquals(2, selectedModelRow(groups, headers = false) { it == "C" })
        assertEquals(-1, selectedModelRow(groups) { it == "hidden" })
    }

    @Test fun selectedGridRowMapsItemsIntoTwoColumnRows() {
        val groups = listOf(listOf("A", "B", "C"), listOf("D", "E"))
        assertEquals(1, selectedModelGridRow(groups) { it == "B" })
        assertEquals(2, selectedModelGridRow(groups) { it == "C" })
        assertEquals(4, selectedModelGridRow(groups) { it == "E" })
        assertEquals(6, selectedModelGridRow(groups, offset = 2) { it == "E" })
        assertEquals(2, selectedModelGridRow(groups, headers = false) { it == "D" })
        assertEquals(-1, selectedModelGridRow(groups) { it == "missing" })
    }

    @Test fun modelSpecsLineSummarizesContextThinkingVisionAndDescription() {
        assertEquals("", formatModelContext(0))
        assertEquals("256k", formatModelContext(256_000))
        assertEquals("1M", formatModelContext(1_000_000))
        assertEquals("1.5M", formatModelContext(1_500_000))

        val family = groupModelsByBaseName(listOf(
            model("low").copy(contextLimit = 256_000, supportsThinking = true, description = "Fast edits"),
            model("high").copy(contextLimit = 256_000, supportsThinking = true)
        )).single()
        val specs = modelSpecsLine(family.variants.first().model, family.variants)
        assertEquals("256k ctx · Thinking (2) · Fast edits", specs)

        val textOnly = AiModel(id = "m", displayName = "Local", supportsThinking = false, supportsImages = false, description = "Compact model")
        assertEquals("Text only · Compact model", modelSpecsLine(textOnly))

        val dedup = AiModel(id = "m2", displayName = "Pro", contextLimit = 200_000, supportsThinking = true, supportsImages = true, description = "200k reasoning vision model", isDefault = true)
        assertEquals("200k reasoning vision model · Default", modelSpecsLine(dedup))
    }

    @Test fun modelCardDescriptionPrefersProviderDescriptionAndInfersFallback() {
        val providerDesc = AiModel(
            id = "claude-opus-4-6",
            displayName = "Opus 4.6",
            baseName = "Opus 4.6",
            description = "Opus 4.6 · Most capable for complex work"
        )
        assertEquals("Most capable for complex work", modelCardDescription(providerDesc, arabic = false))

        val genericGemini = AiModel(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            baseName = "Gemini 2.5 Flash",
            description = "Google Gemini via Antigravity"
        )
        assertTrue(modelCardDescription(genericGemini, arabic = false).contains("Fast", ignoreCase = true))
        assertTrue(modelCardDescription(genericGemini, arabic = true).contains("سريع"))

        val longCodex = AiModel(
            id = "gpt-5-codex",
            displayName = "GPT-5 Codex",
            baseName = "GPT-5 Codex",
            description = "Latest frontier agentic coding model with strong multi-step reasoning and repository tool use."
        )
        assertTrue(modelCardDescription(longCodex, arabic = false).length <= 64)
        assertTrue(modelCardDescription(longCodex, arabic = false).startsWith("Latest frontier agentic coding"))

        val codexWithoutApiDesc = AiModel(
            id = "gpt-5.4-codex",
            displayName = "GPT-5.4 Codex",
            baseName = "OpenAI",
            description = "OpenAI · 200k context"
        )
        assertTrue(modelCardDescription(codexWithoutApiDesc, arabic = false).contains("OpenAI", ignoreCase = true))
        assertTrue(modelCardDescription(codexWithoutApiDesc, arabic = true).contains("OpenAI"))

        val futureOpus = AiModel(
            id = "claude-opus-5-0",
            displayName = "Claude Opus 5",
            baseName = "Claude Opus 5",
            description = "Anthropic Claude via Antigravity"
        )
        assertTrue(modelCardDescription(futureOpus, arabic = false).contains("complex reasoning", ignoreCase = true))
        assertTrue(modelCardDescription(futureOpus, arabic = true).contains("للتفكير المعقد"))

        val longUnknown = AiModel(
            id = "custom-model-v1",
            displayName = "Custom V1",
            baseName = "Custom V1",
            description = "Compact assistant for drafts. Extra details that would wrap past two lines in a card."
        )
        assertEquals("Compact assistant for drafts", modelCardDescription(longUnknown, arabic = false))

        assertEquals("5h 85%", formatCardQuotaBadge(QuotaWindowUi("5h", 0.854f, oneDecimal = true)))
        assertEquals("7d 100%", formatCardQuotaBadge(QuotaWindowUi("7d", 1f)))
    }
}
