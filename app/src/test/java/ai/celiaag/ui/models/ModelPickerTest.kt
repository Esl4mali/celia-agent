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

    @Test fun modelCardDescriptionKeepsVendorDescriptionVerbatimAndFallsBackToSpecs() {
        val providerDesc = AiModel(
            id = "claude-opus-4-6",
            displayName = "Opus 4.6",
            baseName = "Opus 4.6",
            description = "Opus 4.6 · Most capable for complex work"
        )
        assertEquals("Most capable for complex work", modelCardDescription(providerDesc))

        val longCodex = AiModel(
            id = "gpt-5-codex",
            displayName = "GPT-5 Codex",
            baseName = "GPT-5 Codex",
            description = "Latest frontier agentic coding model with strong multi-step reasoning and repository tool use."
        )
        assertEquals(longCodex.description, modelCardDescription(longCodex))

        val metadataDesc = AiModel(
            id = "gpt-5.4-codex",
            displayName = "GPT-5.4 Codex",
            baseName = "OpenAI",
            description = "OpenAI · 200k context"
        )
        assertEquals("200k context", modelCardDescription(metadataDesc))

        val genericGemini = AiModel(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            baseName = "Gemini 2.5 Flash",
            contextLimit = 1_000_000,
            supportsThinking = true,
            description = "Google Gemini via Antigravity"
        )
        assertEquals(modelSpecsLine(genericGemini), modelCardDescription(genericGemini))
        assertFalse(modelCardDescription(genericGemini).contains("workhorse", ignoreCase = true))

        val blankModel = AiModel(
            id = "custom-model-v1",
            displayName = "Custom V1",
            baseName = "Custom V1",
            description = ""
        )
        assertEquals(modelSpecsLine(blankModel), modelCardDescription(blankModel))

        assertEquals("5h 85%", formatCardQuotaBadge(QuotaWindowUi("5h", 0.854f, oneDecimal = true)))
        assertEquals("7d 100%", formatCardQuotaBadge(QuotaWindowUi("7d", 1f)))
    }

    @Test fun shortTierLabelsAndSiblingDescriptionFallback() {
        assertEquals("Min", shortTierLabel("Minimal"))
        assertEquals("X-Low", shortTierLabel("Extra Low"))
        assertEquals("Low", shortTierLabel("Low"))
        assertEquals("Med", shortTierLabel("Medium"))
        assertEquals("Med", shortTierLabel("Med"))
        assertEquals("High", shortTierLabel("High"))
        assertEquals("X-High", shortTierLabel("Extra High"))
        assertEquals("X-High", shortTierLabel("xhigh"))
        assertEquals("Max", shortTierLabel("Max"))
        assertEquals("Turbo", shortTierLabel("Turbo"))

        val active = model("high").copy(description = "Google Gemini via Antigravity")
        val sibling = model("low").copy(description = "Fast reasoning model")
        val variants = listOf(ModelVariant(sibling, "Low"), ModelVariant(active, "High"))
        assertEquals("Fast reasoning model", modelCardDescription(active, variants))

        val blankActive = model("medium").copy(description = "")
        val variants2 = listOf(ModelVariant(blankActive, "Medium"), ModelVariant(sibling, "Low"))
        assertEquals("Fast reasoning model", modelCardDescription(blankActive, variants2))
    }
}
