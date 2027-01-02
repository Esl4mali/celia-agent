// Model picker geometry and selection offset adapted from Mangi-11/Eta 0fbbd4b,
// AgentModelPicker.kt, 2026-12-16, GPL-3.0.
package ai.celiaag.ui.models

import ai.celiaag.domain.model.AgentKind
import ai.celiaag.domain.model.AiModel
import ai.celiaag.domain.model.ModelFamily
import ai.celiaag.domain.model.QuotaWindowUi
import ai.celiaag.domain.model.quotaPercentText
import ai.celiaag.i18n.L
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

private val LocalModelCardInnerWidth = compositionLocalOf { 160.dp }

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
        val cardInnerWidth = ((maxWidth - 26.dp) / 2 - 18.dp).coerceAtLeast(100.dp)
        CompositionLocalProvider(LocalModelCardInnerWidth provides cardInnerWidth) {
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = if (tiny) 2.dp else 8.dp)) {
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
                if (!tiny) {
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f), thickness = 0.75.dp)
                    Spacer(Modifier.height(4.dp))
                }
                content()
            }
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

internal fun shortTierLabel(label: String): String = when (label.trim().lowercase(java.util.Locale.ROOT)) {
    "minimal" -> "Min"
    "extra low", "xlow" -> "X-Low"
    "low" -> "Low"
    "medium", "med" -> "Med"
    "high" -> "High"
    "extra high", "xhigh" -> "X-High"
    "max" -> "Max"
    else -> label.trim()
}

private fun tierBarLevel(label: String): Int = when (label.trim().lowercase(java.util.Locale.ROOT)) {
    "minimal", "min" -> 0
    "low" -> 1
    "medium", "med" -> 2
    "high" -> 3
    "xhigh", "extra high", "x-high" -> 4
    "max" -> 5
    else -> 0
}

internal fun modelCardDescription(
    model: AiModel,
    variants: List<ModelVariant> = emptyList(),
    extra: String? = null
): String {
    val rawDesc = model.description.trim().takeIf { it.isNotBlank() && !isGenericModelDescription(it) }
        ?: variants.firstNotNullOfOrNull { v ->
            v.model.description.trim().takeIf { it.isNotBlank() && !isGenericModelDescription(it) }
        }
    if (rawDesc != null) {
        val title = model.baseName.ifBlank { model.displayName }
        val cleaned = stripLeadingTitlePrefix(rawDesc, title).replace(Regex("\\s+"), " ").trim()
        if (cleaned.isNotBlank()) return cleaned
    }
    val extraText = extra?.trim().orEmpty()
    if (extraText.isNotBlank()) return extraText
    return modelSpecsLine(model, variants)
}

@Composable
internal fun ModelTierRow(
    familyName: String,
    variants: List<ModelVariant>,
    selectedModelId: String,
    accent: Color,
    onSelect: (String) -> Unit
) {
    if (variants.size <= 1) return
    val colors = MaterialTheme.colorScheme
    val onAccent = if (accent.luminance() > 0.45f) Color(0xFF111111) else Color.White
    val trackShape = RoundedCornerShape(8.dp)
    val trackBg = lerp(colors.surfaceContainerLowest, colors.surfaceContainer, 0.32f)
    val availableWidth = LocalModelCardInnerWidth.current
    val showBars = availableWidth >= 205.dp
    val tight = availableWidth < 160.dp
    val barCount = if (variants.size > 3) variants.size else 3
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(trackBg)
            .border(0.75.dp, colors.outlineVariant.copy(alpha = 0.65f), trackShape)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        variants.forEachIndexed { index, variant ->
            val isSelected = variant.model.id == selectedModelId
            val rawLabel = variant.tierLabel.ifBlank { variant.model.levelKey }.ifBlank { variant.model.displayName }
            val level = if (variants.size > 3) index + 1 else tierBarLevel(variant.model.levelKey.ifBlank { rawLabel }).coerceIn(0, 3)
            val pillFg = if (isSelected) onAccent else colors.onSurfaceVariant
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isSelected) accent else Color.Transparent)
                    .semantics {
                        selected = isSelected
                        contentDescription = "$familyName · $rawLabel"
                    }
                    .clickable(role = Role.Button) { onSelect(variant.model.id) }
                    .padding(horizontal = if (tight) 1.dp else 3.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(if (showBars) 2.dp else 0.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showBars && level > 0) {
                    Row(
                        modifier = Modifier.height(9.dp),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        for (b in 1..barCount) {
                            Box(
                                Modifier
                                    .width(2.dp)
                                    .height((2f + (b * 6.5f) / barCount).dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(pillFg.copy(alpha = if (b <= level) 1f else 0.3f))
                            )
                        }
                    }
                }
                Text(
                    text = shortTierLabel(rawLabel),
                    fontSize = if (showBars) 10.5.sp else if (tight) 9.sp else 9.5.sp,
                    lineHeight = 12.sp,
                    letterSpacing = if (tight) (-0.2).sp else 0.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = pillFg,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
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
    tiers: (@Composable ColumnScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) lerp(colors.surfaceContainerHigh, accent, 0.14f) else colors.surfaceContainerHigh,
        animationSpec = tween(180),
        label = "model_card_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) lerp(colors.outline, accent, 0.72f) else colors.outlineVariant.copy(alpha = 0.85f),
        animationSpec = tween(180),
        label = "model_card_border"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = containerColor,
        border = BorderStroke(
            width = if (selected) 1.25.dp else 1.dp,
            color = borderColor
        ),
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .semantics { this.selected = selected }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
            tiers?.invoke(this)
            if (specs.isNotBlank()) {
                Text(
                    text = specs,
                    fontSize = 11.sp,
                    lineHeight = 14.5.sp,
                    color = if (warnSpecs) ai.celiaag.theme.QuotaAmber else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            footer?.invoke(this)
        }
    }
}
