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
                .animateItem(),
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

private const val CARD_DESC_MAX_CHARS = 34

private fun compactCardDescription(text: String, maxChars: Int = CARD_DESC_MAX_CHARS): String {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    if (clean.length <= maxChars) return clean
    for (sep in listOf(". ", " — ", " - ", "; ", "، ", ", ", " · ")) {
        val clause = clean.substringBefore(sep).trim().trimEnd('.', ',', ';', ':', '-', '·', '—', '،')
        if (clause.length in 6..maxChars) return clause
    }
    val cut = clean.take(maxChars)
    val wordEnd = cut.lastIndexOf(' ')
    val shortened = if (wordEnd >= 10) cut.substring(0, wordEnd) else cut
    return shortened.trim().trimEnd('.', ',', ';', ':', '-', '·', '—', '،')
}

private fun inferModelRoleDescription(model: AiModel, arabic: Boolean): String {
    val haystack = "${model.baseName} ${model.displayName} ${model.id} ${model.key}".lowercase(java.util.Locale.ROOT)
    return when {
        haystack.contains("opus") -> if (arabic) "الأذكى للمهام المعقدة" else "Best for complex work"
        haystack.contains("sonnet") -> if (arabic) "متوازن للبرمجة واليوم" else "Balanced coding & daily"
        haystack.contains("haiku") -> if (arabic) "سريع للمهام البسيطة" else "Fast for quick tasks"
        haystack.contains("flash-lite") || haystack.contains("flash lite") ->
            if (arabic) "فائق السرعة واقتصادي" else "Ultra-fast & low cost"
        haystack.contains("flash") -> if (arabic) "سريع للاستخدام اليومي" else "Fast everyday model"
        haystack.contains("argon") || haystack.contains("ultra") || haystack.contains("reasoner") ||
            Regex("\\b(o1|o3|o4|r1)\\b").containsMatchIn(haystack) ->
            if (arabic) "تفكير عميق للمهام الصعبة" else "Deep complex reasoning"
        haystack.contains("codex") || haystack.contains("coder") ->
            if (arabic) "متخصص في البرمجة" else "Built for coding"
        haystack.contains("pro") -> if (arabic) "تفكير متقدم وتحليل" else "Advanced reasoning"
        haystack.contains("mini") || haystack.contains("nano") || haystack.contains("small") ->
            if (arabic) "سريع وخفيف لليوميات" else "Fast, compact daily"
        haystack.contains("gpt") || haystack.contains("deepseek") ->
            if (arabic) "متعدد المهام والبرمجة" else "Versatile coding & chat"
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
    if (!isGenericModelDescription(rawDesc)) {
        val title = model.baseName.ifBlank { model.displayName }
        val cleaned = stripLeadingTitlePrefix(rawDesc, title).replace(Regex("\\s+"), " ").trim()
        if (cleaned.length <= CARD_DESC_MAX_CHARS) return cleaned
        if (inferred.isNotBlank()) return inferred
        return compactCardDescription(cleaned)
    }
    if (inferred.isNotBlank()) return inferred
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
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = if (selected) accent.copy(alpha = 0.13f) else colors.surfaceContainerHigh.copy(alpha = 0.55f),
        border = BorderStroke(
            width = if (selected) 1.2.dp else 0.75.dp,
            color = if (selected) accent.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.45f)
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
