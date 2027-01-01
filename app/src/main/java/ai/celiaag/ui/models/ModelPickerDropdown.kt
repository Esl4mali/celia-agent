// Model picker geometry and selection offset adapted from Mangi-11/Eta 0fbbd4b,
// AgentModelPicker.kt, 2026-12-16, GPL-3.0.
package ai.celiaag.ui.models

import ai.celiaag.domain.model.AgentKind
import ai.celiaag.domain.model.AiModel
import ai.celiaag.domain.model.ModelFamily
import ai.celiaag.domain.model.QuotaWindowUi
import ai.celiaag.domain.model.quotaPercentText
import ai.celiaag.i18n.L
import ai.celiaag.i18n.LanguageManager
import ai.celiaag.theme.ChatType
import ai.celiaag.ui.components.AgentLogo
import ai.celiaag.ui.components.ChatDropdownMenu
import ai.celiaag.ui.components.ChatMenuKind
import ai.celiaag.ui.components.LocalComposerChoices
import ai.celiaag.ui.components.LocalMenuEntry
import ai.celiaag.ui.components.LocalTalkBackOn
import ai.celiaag.ui.components.RefreshIconButton
import ai.celiaag.ui.components.accent
import ai.celiaag.ui.components.label
import ai.celiaag.ui.components.readableTint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Leave room for search, provider filters and usage even for a single model.
internal fun modelPickerHeightCap(count: Int) =
    if (count in 1..8) minOf(620.dp, 224.dp + 64.dp * count) else 620.dp

/** Stay registered through the reverse transform, including when opened via /model. */
@Composable
internal fun ModelPickerDropdown(
    expanded: Boolean,
    name: String,
    onDismiss: () -> Unit,
    modelCount: Int = 0,
    content: @Composable (dismiss: () -> Unit) -> Unit
) {
    val choices = LocalComposerChoices.current ?: return
    ChatDropdownMenu(
        anchor = choices.model,
        expanded = expanded,
        onDismissRequest = onDismiss,
        kind = ChatMenuKind.Models,
        maxHeight = modelPickerHeightCap(modelCount),
        horizontalAlignment = Alignment.CenterHorizontally,
        visual = {
            Text(name, style = ChatType.effort, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    ) {
        val entry = LocalMenuEntry.current
        content {
            if (entry == null || (entry.shown && !entry.accepted)) {
                entry?.accepted = true
                onDismiss()
            }
        }
    }
}

/** One pinned search field. When the IME leaves little space the toolbar shares
 * its row, without moving the field to a different composition or losing focus. */
@Composable
internal fun ModelPickerPanel(
    agent: AgentKind,
    search: TextFieldState,
    detail: String?,
    hint: String = L.models.modelSelectorBottom.search,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val title = "${agent.label()} · ${L.common.selectModel}"
    val tools: @Composable RowScope.() -> Unit = {
        if (onRefresh != null) {
            RefreshIconButton(
                refreshing = refreshing,
                modifier = Modifier.size(if (LocalTalkBackOn.current) 48.dp else 38.dp),
                iconSize = 19.dp,
                tint = colors.onSurfaceVariant,
                progressColor = agent.accent(),
                onClick = onRefresh
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().semantics { paneTitle = title }) {
        val roomy = maxHeight >= with(LocalDensity.current) { 320.sp.toDp() }
        val tiny = maxHeight < 156.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = if (tiny) 2.dp else 8.dp)) {
            if (roomy) {
                Row(Modifier.fillMaxWidth().padding(start = 5.dp).heightIn(min = 38.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AgentLogo(agent, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(agent.label(), style = ChatType.section, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        if (!detail.isNullOrBlank()) {
                            Text("  ·  $detail", style = ChatType.subtitle, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    tools()
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { ModelSearch(search, hint) }
                if (!roomy) tools()
            }
            if (!tiny) Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

/** Keep usage in sight even if the selected model is far down the list.
 * In landscape the summary can scroll away to make room for results. */
@Composable
internal fun ColumnScope.ModelResults(
    index: Int,
    query: String,
    provider: String,
    filters: (@Composable () -> Unit)?,
    usage: ModelUsage? = null,
    content: LazyListScope.() -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val density = LocalDensity.current
        val summary = usage?.takeIf { it.windows.isNotEmpty() }
        val filterHeight = if (filters == null) 0.dp else 46.dp
        val usageHeight = if (summary == null) 0.dp else with(density) {
            (38 + 23 * summary.windows.size).sp.toDp()
        }
        val inlineFilters = filters != null && maxHeight < with(density) { 136.sp.toDp() }
        val inlineUsage = summary != null && maxHeight - filterHeight - usageHeight < with(density) { 96.sp.toDp() }
        val resultsHeight = maxHeight - filterHeight - usageHeight
        val rowsBefore = with(density) {
            when {
                resultsHeight >= 200.sp.toDp() -> 2
                resultsHeight >= 140.sp.toDp() -> 1
                else -> 0
            }
        }
        val start = when {
            inlineUsage -> 0
            inlineFilters && index >= 0 -> index + 1
            else -> index
        }
        Column(Modifier.fillMaxSize()) {
            if (!inlineFilters) filters?.invoke()
            if (!inlineUsage && summary != null) ModelUsageSummary(summary)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                state = rememberModelListState(start, query, provider, rowsBefore),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                if (inlineFilters) item { filters?.invoke() }
                if (inlineUsage && summary != null) item { ModelUsageSummary(summary) }
                content()
            }
        }
    }
}

/** Group captions affect scrolling, never the number of choices for the popup. */
internal inline fun <T> selectedModelRow(
    groups: Collection<List<T>>,
    offset: Int = 0,
    headers: Boolean = true,
    selected: (T) -> Boolean
): Int {
    var index = offset
    for (group in groups) {
        if (headers) index++
        val row = group.indexOfFirst(selected)
        if (row >= 0) return index + row
        index += group.size
    }
    return -1
}

@Composable
private fun rememberModelListState(index: Int, query: String, provider: String, rowsBefore: Int): LazyListState {
    val start = (index - rowsBefore).coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    var filter by remember { mutableStateOf(query to provider) }
    var positioned by remember { mutableStateOf(index >= 0) }
    LaunchedEffect(index, query, provider) {
        if (filter != (query to provider)) {
            filter = query to provider
            positioned = true
            state.scrollToItem(0)
        } else if (!positioned && index >= 0) {
            positioned = true
            // A provider may finish loading after the menu opens.
            if (!state.canScrollBackward && !state.isScrollInProgress) state.scrollToItem(start)
        }
    }
    return state
}

internal inline fun <T> selectedModelGridRow(
    groups: Collection<List<T>>,
    columns: Int = 2,
    offset: Int = 0,
    headers: Boolean = true,
    selected: (T) -> Boolean
): Int {
    val cols = columns.coerceAtLeast(1)
    var index = offset
    for (group in groups) {
        if (headers) index++
        val itemIdx = group.indexOfFirst(selected)
        if (itemIdx >= 0) return index + (itemIdx / cols)
        index += (group.size + cols - 1) / cols
    }
    return -1
}

internal fun formatModelContext(tokens: Int): String = when {
    tokens <= 0 -> ""
    tokens >= 1_000_000 && tokens % 1_000_000 == 0 -> "${tokens / 1_000_000}M"
    tokens >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", tokens / 1_000_000.0)
    tokens >= 1_000 -> "${tokens / 1_000}k"
    else -> tokens.toString()
}

internal fun modelSpecsLine(
    model: AiModel,
    variants: List<ModelVariant> = emptyList(),
    extra: String? = null
): String {
    val desc = model.description.trim()
    val extraText = extra?.trim().orEmpty()
    val combined = "$desc $extraText"
    val parts = mutableListOf<String>()

    val ctx = model.contextLimit.takeIf { it > 0 } ?: variants.maxOfOrNull { it.model.contextLimit } ?: 0
    if (ctx > 0) {
        val ctxLabel = formatModelContext(ctx)
        if (ctxLabel.isNotBlank() && !combined.contains(ctxLabel, ignoreCase = true)) {
            parts += "$ctxLabel ctx"
        }
    }

    val hasThinking = model.supportsThinking || variants.any { it.model.supportsThinking }
    if (!desc.contains("think", ignoreCase = true) && !desc.contains("reason", ignoreCase = true)) {
        if (variants.size > 1) parts += "Thinking (${variants.size})"
        else if (hasThinking) parts += "Thinking"
    }

    if (!desc.contains("image", ignoreCase = true) &&
        !desc.contains("vision", ignoreCase = true) &&
        !desc.contains("text only", ignoreCase = true)
    ) {
        when (model.supportsImages) {
            false -> parts += "Text only"
            true -> parts += "Vision"
            null -> Unit
        }
    }

    if (extraText.isNotBlank() && !extraText.equals(desc, ignoreCase = true)) {
        parts += extraText
    }
    if (desc.isNotBlank()) {
        parts += desc
    }

    val joined = parts.joinToString(" · ")
    if ((model.isDefault || variants.any { it.model.isDefault }) && !joined.contains("default", ignoreCase = true)) {
        parts += "Default"
    }

    val result = parts.joinToString(" · ")
    return result.ifBlank {
        when (model.family) {
            ModelFamily.CLAUDE -> "Claude"
            ModelFamily.GEMINI -> "Gemini"
            ModelFamily.OTHER -> model.tier.orEmpty()
        }
    }
}

internal fun <T> LazyListScope.modelCardGridItems(
    models: List<T>,
    keyPrefix: String,
    itemKey: (T) -> String,
    columns: Int = 2,
    cardContent: @Composable RowScope.(T) -> Unit
) {
    val cols = columns.coerceAtLeast(1)
    val rows = models.chunked(cols)
    items(rows, key = { row -> "${keyPrefix}_${itemKey(row.first())}" }) { row ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(vertical = 3.dp)
                .animateItem(
                    fadeInSpec = tween(180),
                    placementSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                    fadeOutSpec = tween(140)
                ),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            row.forEach { entry -> cardContent(entry) }
            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

internal fun formatCardQuotaBadge(window: QuotaWindowUi): String {
    val pct = quotaPercentText(window.remaining, oneDecimal = false)
    val label = window.label.trim()
    return if (label.isNotEmpty()) "$label $pct" else pct
}

private fun isGenericModelDescription(desc: String): Boolean {
    if (desc.isBlank()) return true
    val lower = desc.lowercase(java.util.Locale.ROOT)
    return lower == "google gemini via antigravity" ||
        lower == "anthropic claude via antigravity" ||
        lower == "other model via antigravity" ||
        desc.equals(L.model.models.googleGeminiViaAntigravity, ignoreCase = true) ||
        desc.equals(L.model.models.anthropicClaudeViaAntigravity, ignoreCase = true) ||
        desc.equals(L.model.models.otherModelViaAntigravity, ignoreCase = true)
}

private fun stripLeadingTitlePrefix(desc: String, title: String): String {
    val trimmedTitle = title.trim()
    if (trimmedTitle.isEmpty()) return desc
    for (sep in listOf(" · ", " - ", " — ", ": ")) {
        val prefix = "$trimmedTitle$sep"
        if (desc.startsWith(prefix, ignoreCase = true)) {
            val rest = desc.substring(prefix.length).trim()
            if (rest.isNotEmpty()) return rest
        }
    }
    return desc
}

private const val CARD_DESC_MAX_CHARS = 64

private fun isMetadataOnlyDescription(desc: String, model: AiModel): Boolean {
    val clean = desc.trim()
    if (clean.isEmpty()) return true
    if (isGenericModelDescription(clean)) return true
    val parts = clean.split("·", "•", "|").map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return true
    val providerName = model.baseName.trim()
    val metaPattern = Regex(
        """^(\d+(?:\.\d+)?\s*[kKmM]?\s*(ctx|context|tokens?)?|free|مجاني|default|افتراضي|vision|text only|thinking(\s*\(\d+\))?)$""",
        RegexOption.IGNORE_CASE
    )
    return parts.all { part ->
        (providerName.isNotEmpty() && part.equals(providerName, ignoreCase = true)) ||
            metaPattern.matches(part)
    }
}

private fun compactCardDescription(text: String, maxChars: Int = CARD_DESC_MAX_CHARS): String {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    if (clean.length <= maxChars) return clean
    for (sep in listOf(". ", " — ", " - ", "; ", "، ", ", ", " · ")) {
        val clause = clean.substringBefore(sep).trim().trimEnd('.', ',', ';', ':', '-', '·', '—', '،')
        if (clause.length in 10..maxChars) return clause
    }
    val cut = clean.take(maxChars)
    val wordEnd = cut.lastIndexOf(' ')
    val shortened = if (wordEnd >= 12) cut.substring(0, wordEnd) else cut
    return shortened.trim().trimEnd('.', ',', ';', ':', '-', '·', '—', '،')
}

/**
 * Dynamic vendor-aligned model positioning matched by family & tier so future version
 * updates (e.g. Opus 4.7 -> 4.8, Gemini 3.1 -> 4.0, GPT-5.3 -> 6.0) inherit accurate
 * descriptions automatically when the provider API does not supply one.
 */
private fun inferModelRoleDescription(model: AiModel, arabic: Boolean): String {
    val haystack = "${model.baseName} ${model.displayName} ${model.id} ${model.key}".lowercase(java.util.Locale.ROOT)
    return when {
        // Anthropic Claude
        haystack.contains("opus") ->
            if (arabic) "الأكثر ذكاءً للتفكير المعقد والوكلاء" else "Most intelligent for complex reasoning & agents"
        haystack.contains("sonnet") ->
            if (arabic) "أفضل توازن بين الذكاء والبرمجة والسرعة" else "Best blend of intelligence, coding & speed"
        haystack.contains("haiku") ->
            if (arabic) "الأسرع باستجابة فورية للمهام الخفيفة" else "Fastest, near-instant for lightweight tasks"

        // Google Gemini & Gemma
        haystack.contains("flash-lite") || haystack.contains("flash lite") ->
            if (arabic) "الأكثر توفيراً وسرعة للمهام المكثفة" else "Most cost-efficient for high-volume speed"
        haystack.contains("flash") ->
            if (arabic) "سريع ومتوازن للمهام اليومية المتنوعة" else "Fast, balanced workhorse for everyday tasks"
        haystack.contains("argon") || haystack.contains("ultra") ->
            if (arabic) "تفكير عميق رائد لأصعب المسائل" else "Frontier deep thinking for hardest problems"
        haystack.contains("neon") ->
            if (arabic) "جيل جديد للتفكير والبرمجة الوكيلة" else "Next-gen reasoning & agentic coding"
        haystack.contains("hydrogen") || haystack.contains("helium") ->
            if (arabic) "ذكاء متعدد الوسائط سريع من الجيل الجديد" else "Fast next-gen multimodal intelligence"
        haystack.contains("gemini") && haystack.contains("pro") ->
            if (arabic) "الأقوى للبرمجة المعقدة والتفكير المتقدم" else "Most capable for complex coding & reasoning"
        haystack.contains("gemma") ->
            if (arabic) "نموذج مفتوح وخفيف من Google" else "Open-weights lightweight model by Google"

        // OpenAI GPT, Codex & o-series
        haystack.contains("codex") && (haystack.contains("mini") || haystack.contains("spark")) ->
            if (arabic) "سريع وخفيف للبرمجة الوكيلة" else "Fast, lightweight agentic coding model"
        haystack.contains("codex") && (haystack.contains("max") || haystack.contains("pro")) ->
            if (arabic) "هندسة برمجيات مستقلة للمهام الثقيلة" else "Heavy-duty autonomous software engineering"
        haystack.contains("codex") ->
            if (arabic) "نموذج OpenAI المتخصص في البرمجة الوكيلة" else "OpenAI's agentic software engineering model"
        haystack.contains("gpt-oss") ->
            if (arabic) "نموذج تفكير مفتوح من OpenAI" else "Open-weight reasoning model by OpenAI"
        Regex("\\b(o3|o4)-mini\\b").containsMatchIn(haystack) ->
            if (arabic) "تفكير منطقي وعلمي سريع واقتصادي" else "Fast, cost-efficient STEM reasoning"
        Regex("\\b(o1|o3|o4)\\b").containsMatchIn(haystack) ->
            if (arabic) "تفكير متسلسل عميق للمسائل الصعبة" else "Step-by-step reasoning for hard problems"
        haystack.contains("gpt-4o") && haystack.contains("mini") ->
            if (arabic) "متعدد الوسائط سريع واقتصادي يومياً" else "Fast, affordable multimodal daily model"
        haystack.contains("gpt-4o") ->
            if (arabic) "متعدد الوسائط ومرن للمحادثة اليومية" else "Versatile multimodal flagship for chat"
        haystack.contains("gpt-4.1") && (haystack.contains("mini") || haystack.contains("nano")) ->
            if (arabic) "سريع في اتباع التعليمات والبرمجة" else "Fast instruction-following & coding"
        haystack.contains("gpt-4.1") ->
            if (arabic) "قوي في البرمجة والسياق الطويل" else "Strong coding & long-context instruction"
        haystack.contains("gpt-") && haystack.contains("pro") ->
            if (arabic) "أقصى دقة للتحليل والتفكير العميق" else "Maximum precision for deep analysis"
        haystack.contains("gpt-") && (haystack.contains("mini") || haystack.contains("nano")) ->
            if (arabic) "سريع واقتصادي للمهام الواضحة" else "Fast, cost-efficient for well-defined tasks"
        haystack.contains("gpt") ->
            if (arabic) "الرائد للبرمجة ومهام الوكلاء المتقدمة" else "Flagship for coding & agentic workflows"

        // DeepSeek
        haystack.contains("deepseek") && (haystack.contains("r1") || haystack.contains("reasoner")) ->
            if (arabic) "تفكير عميق ورياضيات بأوزان مفتوحة" else "Open-weights deep reasoning & math"
        haystack.contains("deepseek") && haystack.contains("coder") ->
            if (arabic) "متخصص في كتابة وتعديل الأكواد" else "Specialized code generation & editing"
        haystack.contains("deepseek") ->
            if (arabic) "نموذج MoE سريع للبرمجة والمهام العامة" else "Fast MoE model for coding & general tasks"

        // Qwen
        haystack.contains("qwen") && haystack.contains("coder") ->
            if (arabic) "نموذج مفتوح متخصص في البرمجة" else "Specialized open coding & repo model"
        haystack.contains("qwq") || (haystack.contains("qwen") && haystack.contains("think")) ->
            if (arabic) "نموذج تفكير عميق خطوة بخطوة" else "Deep step-by-step reasoning model"
        haystack.contains("qwen") ->
            if (arabic) "مرن متعدد اللغات وقوي في البرمجة" else "Versatile multilingual & coding model"

        // Meta Llama, xAI Grok, Mistral, Kimi, GLM, MiniMax
        haystack.contains("llama") ->
            if (arabic) "نموذج مفتوح للمهام العامة والبرمجة" else "Open-weights general & coding model"
        haystack.contains("grok") && (haystack.contains("mini") || haystack.contains("fast")) ->
            if (arabic) "تفكير سريع وإجابات فورية" else "Fast reasoning & real-time answers"
        haystack.contains("grok") ->
            if (arabic) "النموذج الرائد للتفكير والبرمجة من xAI" else "Flagship reasoning & coding by xAI"
        haystack.contains("codestral") || haystack.contains("devstral") ->
            if (arabic) "مصمم للبرمجة السريعة وتطوير الوكلاء" else "Built for fast code & agentic dev"
        haystack.contains("mistral") || haystack.contains("mixtral") ->
            if (arabic) "نموذج سريع وفعّال للمهام المتنوعة" else "Fast, efficient European open model"
        haystack.contains("kimi") ->
            if (arabic) "سياق طويل وبرمجة وكيلة وتفكير عميق" else "Long-context agentic coding & thinking"
        haystack.contains("glm") ->
            if (arabic) "قوي في البرمجة الوكيلة وتعدد اللغات" else "Strong agentic coding & multilingual"
        haystack.contains("minimax") ->
            if (arabic) "سريع وعالي الكفاءة للبرمجة والوكلاء" else "Fast high-throughput coding & agents"

        // Generic tier fallbacks for new/unknown vendors
        haystack.contains("reasoner") || haystack.contains("thinking") ->
            if (arabic) "تفكير عميق للمهام الصعبة" else "Deep reasoning for hard tasks"
        haystack.contains("coder") ->
            if (arabic) "متخصص في البرمجة" else "Built for coding"
        haystack.contains("pro") ->
            if (arabic) "أداء متقدم للتحليل والمهام المعقدة" else "Advanced reasoning & complex tasks"
        haystack.contains("mini") || haystack.contains("nano") || haystack.contains("small") ->
            if (arabic) "سريع وخفيف للمهام اليومية" else "Fast, compact for daily tasks"
        else -> ""
    }
}

internal fun modelCardDescription(
    model: AiModel,
    variants: List<ModelVariant> = emptyList(),
    extra: String? = null,
    arabic: Boolean = LanguageManager.currentId.contains("ar", ignoreCase = true)
): String {
    val rawDesc = model.description.trim()
    val inferred = inferModelRoleDescription(model, arabic)
    if (!isMetadataOnlyDescription(rawDesc, model)) {
        val title = model.baseName.ifBlank { model.displayName }
        val cleaned = stripLeadingTitlePrefix(rawDesc, title).replace(Regex("\\s+"), " ").trim()
        if (cleaned.isNotBlank()) return compactCardDescription(cleaned)
    }
    if (inferred.isNotBlank()) return inferred
    if (!isGenericModelDescription(rawDesc)) return compactCardDescription(rawDesc)
    val extraText = extra?.trim().orEmpty()
    if (extraText.isNotBlank()) return compactCardDescription(extraText)
    return compactCardDescription(modelSpecsLine(model, variants))
}

@Composable
private fun ModelQuotaBadge(window: QuotaWindowUi) {
    val color = quotaLeftColor(window.remaining)
    val ink = readableTint(color, MaterialTheme.colorScheme.surface)
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f),
        modifier = Modifier.padding(top = 1.dp)
    ) {
        Text(
            text = formatCardQuotaBadge(window),
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun RowScope.ModelChoiceCard(
    title: String,
    specs: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    quota: QuotaWindowUi? = null,
    warnSpecs: Boolean = false,
    footer: (@Composable ColumnScope.() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.13f) else colors.surfaceContainerHigh.copy(alpha = 0.55f),
        animationSpec = tween(180),
        label = "model_card_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.45f),
        animationSpec = tween(180),
        label = "model_card_border"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = containerColor,
        border = BorderStroke(
            width = if (selected) 1.2.dp else 0.75.dp,
            color = borderColor
        ),
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .semantics { this.selected = selected }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (quota != null) {
                    ModelQuotaBadge(quota)
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.padding(top = 1.dp).size(14.dp)
                    )
                }
            }
            if (specs.isNotBlank()) {
                Text(
                    text = specs,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = if (warnSpecs) ai.celiaag.theme.QuotaAmber else colors.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            footer?.invoke(this)
        }
    }
}
