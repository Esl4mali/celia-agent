package ai.celiaag.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.scale
import ai.celiaag.ui.foundation.LocalReducedMotion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.celiaag.domain.model.ToolCall
import ai.celiaag.domain.model.ToolType
import ai.celiaag.i18n.L
import ai.celiaag.theme.AppColors
import ai.celiaag.ui.components.LocalTalkBackOn
import ai.celiaag.ui.components.MarkdownBlock
import ai.celiaag.ui.components.ToolOutcome
import ai.celiaag.ui.components.WorkChevron
import ai.celiaag.ui.components.WorkIcon
import ai.celiaag.ui.components.a11yMinTouchTarget
import ai.celiaag.ui.components.outcome
import ai.celiaag.ui.components.workShimmer
import kotlinx.coroutines.delay

// Adapted from Mangi-11/Eta 0fbbd4b, AgentWorkProcess.kt, GPL-3.0, 2026-12-15.
// Only the clock observes seconds. The shimmer reads progress while drawing.
@Composable
fun StepGroupPill(group: ChatFeedItem.StepGroup, onToggle: (() -> Unit)?, modifier: Modifier = Modifier) {
    val summary = remember(group.steps) { summarizeSteps(group.steps) }
    val liveItems = remember(group.steps, group.live, group.expanded) {
        if (group.live && !group.expanded) buildLiveProgressItems(group.steps) else emptyList()
    }
    val accent = MaterialTheme.colorScheme.primary
    val danger = AppColors.danger
    val worked = !group.live && group.startedAt > 0 && group.endedAt > group.startedAt
    val hasClock = group.live || worked
    // "5 tool calls · 2 running" (the clock before it is a separate text)
    val counts = remember(summary, hasClock, accent, danger, group.live) {
        buildAnnotatedString {
            val parts = mutableListOf<Pair<String, Color?>>()
            if (summary.tools > 0) parts += plural(summary.tools, L.chat.stepGroupPill.toolCall, L.chat.stepGroupPill.toolCalls) to null
            if (summary.thoughts > 0) parts += plural(summary.thoughts, "thought", "thoughts") to null
            if (group.live && summary.running > 0) parts += "${summary.running} running" to accent
            else if (group.live && summary.thinking) parts += "thinking" to accent
            if (summary.failed > 0) parts += L.chat.stepGroupPill.failedCount(summary.failed) to danger
            if (summary.nonZero > 0) parts += L.chat.stepGroupPill.nonZeroCount(summary.nonZero) to null
            parts.forEachIndexed { i, (text, color) ->
                if (i > 0 || hasClock) append(" · ")
                if (color != null) withStyle(SpanStyle(color = color)) { append(text) } else append(text)
            }
        }
    }
    val titleStyle = ai.celiaag.theme.ChatType.thinking.body.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontFeatureSettings = "tnum"
    )
    // A Settings specimen uses the same summary, without a second expansion action.
    val action = if (onToggle == null) Modifier else Modifier
        .a11yMinTouchTarget(LocalTalkBackOn.current)
        .clip(RoundedCornerShape(8.dp))
        .clickable(
            onClickLabel = if (group.expanded) L.chat.stepGroupPill.hideSteps else L.chat.stepGroupPill.showSteps,
            role = Role.Button, onClick = onToggle
        )
        .semantics { stateDescription = if (group.expanded) L.components.a11y.expanded else L.components.a11y.collapsed }
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 2.dp).then(action)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (summary.failed > 0) {
                Icon(Icons.Default.Warning, L.common.failed, Modifier.size(18.dp), tint = danger)
                Spacer(Modifier.width(8.dp))
            } else WorkIcon(group.live)
            Row(Modifier.weight(1f, fill = false).workShimmer(group.live), verticalAlignment = Alignment.CenterVertically) {
                when {
                    group.live && group.startedAt > 0 -> WorkingClock(group.startedAt, titleStyle)
                    group.live -> Text(L.chat.stepGroupPill.working, style = titleStyle, maxLines = 1)
                    worked -> Text(
                        L.chat.stepGroupPill.workedElapsed(elapsed(group.endedAt - group.startedAt)),
                        style = titleStyle, maxLines = 1
                    )
                }
                Text(
                    text = buildAnnotatedString {
                        append(counts)
                        if (liveItems.isEmpty() && summary.latest.isNotBlank()) append(" · " + summary.latest)
                    },
                    style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            WorkChevron(group.expanded)
        }
        AnimatedVisibility(
            visible = liveItems.isNotEmpty(),
            enter = fadeIn(tween(180)) + expandVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                expandFrom = Alignment.Top
            ),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(160), shrinkTowards = Alignment.Top)
        ) {
            LiveStepChecklist(items = liveItems, accent = accent, danger = danger)
        }
    }
}

internal enum class LiveStepState { DONE, ACTIVE, PENDING, FAILED }

@Immutable
internal data class LiveStepItem(val text: String, val state: LiveStepState)

@Composable
private fun LiveStepChecklist(items: List<LiveStepItem>, accent: Color, danger: Color) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val success = Color(0xFF22C55E)
    val reducedMotion = LocalReducedMotion.current
    val pulseScale = if (!reducedMotion && items.any { it.state == LiveStepState.ACTIVE }) {
        rememberInfiniteTransition(label = "Step pulse").animateFloat(
            initialValue = 0.85f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "Step dot scale"
        ).value
    } else 1f
    val pulseAlpha = if (!reducedMotion && items.any { it.state == LiveStepState.ACTIVE }) {
        rememberInfiniteTransition(label = "Step halo").animateFloat(
            initialValue = 0.45f,
            targetValue = 0.08f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "Step halo alpha"
        ).value
    } else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, top = 2.dp, bottom = 3.dp, end = 6.dp)
            .animateContentSize(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items.forEach { item ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (item.state) {
                        LiveStepState.DONE -> Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = success.copy(alpha = 0.82f)
                        )
                        LiveStepState.ACTIVE -> {
                            if (pulseAlpha > 0f) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .scale(pulseScale)
                                        .clip(CircleShape)
                                        .background(accent.copy(alpha = pulseAlpha))
                                )
                            }
                            Box(
                                modifier = Modifier.size(5.5.dp).clip(CircleShape).background(accent)
                            )
                        }
                        LiveStepState.PENDING -> Box(
                            modifier = Modifier
                                .size(5.dp)
                                .border(1.dp, muted.copy(alpha = 0.48f), CircleShape)
                        )
                        LiveStepState.FAILED -> Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = danger
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                val color = when (item.state) {
                    LiveStepState.ACTIVE -> onSurface.copy(alpha = 0.94f)
                    LiveStepState.FAILED -> danger
                    LiveStepState.DONE -> muted.copy(alpha = 0.72f)
                    LiveStepState.PENDING -> muted.copy(alpha = 0.56f)
                }
                if (item.state == LiveStepState.ACTIVE && !reducedMotion) {
                    AnimatedContent(
                        targetState = item.text,
                        transitionSpec = {
                            (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(160))) togetherWith
                                (slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
                        },
                        label = "Active step text"
                    ) { label ->
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Text(
                        text = item.text,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Normal,
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** "Working 12s": the only text that changes every second, so a tick redraws just this (once, right on the second). */
@Composable
private fun WorkingClock(startedAt: Long, style: TextStyle) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000L - (now - startedAt).mod(1_000L))
        }
    }
    Text(L.chat.stepGroupPill.workingElapsed(elapsed(now - startedAt)), style = style, maxLines = 1,
        modifier = Modifier.clearAndSetSemantics { })
}

/** What the pill says about its steps. */
@Immutable
internal data class StepSummary(
    val tools: Int,
    val thoughts: Int,
    val running: Int,
    val thinking: Boolean,
    val failed: Int,
    val nonZero: Int,
    val latest: String
)

internal fun summarizeSteps(steps: List<ChatFeedItem.AssistantBlock>): StepSummary {
    var tools = 0
    var thoughts = 0
    var running = 0
    var thinking = false
    var failed = 0
    var nonZero = 0
    for (step in steps) {
        when (val block = step.block) {
            is MarkdownBlock.AgentTool -> {
                tools++
                if (block.toolCall.status == "RUNNING") running++
                when (block.toolCall.outcome(block.hasContinuation)) {
                    ToolOutcome.FAILED, ToolOutcome.STOPPED -> failed++
                    ToolOutcome.NON_ZERO -> nonZero++
                    else -> Unit
                }
            }
            is MarkdownBlock.AgentThought -> {
                thoughts++
                if (block.isStreaming) thinking = true
            }
            else -> {}
        }
    }
    return StepSummary(tools, thoughts, running, thinking, failed, nonZero, steps.lastOrNull()?.let { stepLabel(it) }.orEmpty())
}

private const val MAX_LIVE_ITEMS = 3
private val CHECKBOX_LINE = Regex("""^[-*+]\s*\[(x|X|\s)]\s+(.+)$""")

/**
 * Builds up to [MAX_LIVE_ITEMS] concise plain-language progress lines (no raw code).
 * Prefers an explicit checklist/todo plan if present (showing done, active, and upcoming items),
 * otherwise summarizes the recent steps cleanly.
 */
internal fun buildLiveProgressItems(steps: List<ChatFeedItem.AssistantBlock>): List<LiveStepItem> {
    extractChecklist(steps)?.let { return sliceChecklist(it, MAX_LIVE_ITEMS) }
    val items = mutableListOf<LiveStepItem>()
    for (step in steps) {
        val item = toCompactLiveItem(step) ?: continue
        if (items.lastOrNull()?.let { it.text == item.text && it.state == item.state } != true) {
            items += item
        }
    }
    return items.takeLast(MAX_LIVE_ITEMS)
}

private fun extractChecklist(steps: List<ChatFeedItem.AssistantBlock>): List<LiveStepItem>? {
    for (step in steps.asReversed()) {
        val text = when (val b = step.block) {
            is MarkdownBlock.AgentThought -> b.thought
            is MarkdownBlock.AgentTool -> if (b.toolCall.name.contains("todo", ignoreCase = true)) b.toolCall.command + "\n" + b.toolCall.output else null
            else -> null
        } ?: continue
        val parsed = mutableListOf<LiveStepItem>()
        for (raw in text.lineSequence()) {
            val m = CHECKBOX_LINE.matchEntire(raw.trim()) ?: continue
            val done = m.groupValues[1].equals("x", ignoreCase = true)
            val label = cleanShortText(m.groupValues[2], 48)
            if (label.isNotEmpty()) {
                parsed += LiveStepItem(label, if (done) LiveStepState.DONE else LiveStepState.PENDING)
            }
        }
        if (parsed.size >= 2) {
            val firstPending = parsed.indexOfFirst { it.state == LiveStepState.PENDING }
            if (firstPending >= 0) {
                parsed[firstPending] = parsed[firstPending].copy(state = LiveStepState.ACTIVE)
            }
            return parsed
        }
    }
    return null
}

private fun sliceChecklist(items: List<LiveStepItem>, limit: Int): List<LiveStepItem> {
    if (items.size <= limit) return items
    val active = items.indexOfFirst { it.state == LiveStepState.ACTIVE }.takeIf { it >= 0 } ?: (items.size - 1)
    val start = (active - 1).coerceIn(0, items.size - limit)
    return items.subList(start, start + limit)
}

private fun toCompactLiveItem(step: ChatFeedItem.AssistantBlock): LiveStepItem? = when (val block = step.block) {
    is MarkdownBlock.AgentThought -> {
        val text = firstLine(block.thought)?.let { cleanShortText(it, 46) }
        if (block.isStreaming) LiveStepItem(text ?: L.chat.stepGroupPill.thinking, LiveStepState.ACTIVE)
        else text?.let { LiveStepItem(it, LiveStepState.DONE) }
    }
    is MarkdownBlock.AgentTool -> {
        val t = block.toolCall
        val runningNow = t.status == "RUNNING"
        val outcome = t.outcome(block.hasContinuation)
        val state = when {
            runningNow -> LiveStepState.ACTIVE
            outcome == ToolOutcome.FAILED || outcome == ToolOutcome.STOPPED || t.status == "REJECTED" -> LiveStepState.FAILED
            else -> LiveStepState.DONE
        }
        LiveStepItem(humanToolSummary(t, runningNow), state)
    }
    else -> null
}

/** Plain-language 1-line tool summary without raw shell commands or full paths. */
private fun humanToolSummary(t: ToolCall, running: Boolean): String {
    val file = shortPathName(t.filePath ?: t.command)
    return when (t.toolType) {
        ToolType.VIEW_FILE -> "${if (running) L.chat.stepGroupPill.reading else L.chat.stepGroupPill.read}${file?.let { " $it" }.orEmpty()}"
        ToolType.EDIT_FILE -> {
            val verb = when {
                t.createdFile && running -> "Creating"
                t.createdFile -> "Created"
                running -> L.chat.stepGroupPill.editing
                else -> L.chat.stepGroupPill.edited
            }
            "$verb${file?.let { " $it" }.orEmpty()}"
        }
        ToolType.LIST_DIR -> "${if (running) L.chat.stepGroupPill.listing else L.chat.stepGroupPill.listed}${file?.let { " $it" }.orEmpty()}"
        ToolType.GREP_SEARCH, ToolType.FIND -> if (running) L.chat.stepGroupPill.searching else L.chat.stepGroupPill.searched
        ToolType.SEARCH_WEB -> if (running) L.chat.stepGroupPill.searchingWeb else L.chat.stepGroupPill.searchedWeb
        ToolType.READ_URL -> if (running) L.chat.stepGroupPill.fetching else L.chat.stepGroupPill.fetched
        ToolType.MATH -> if (running) L.chat.stepGroupPill.evaluating else L.chat.stepGroupPill.evaluated
        ToolType.MCP -> "${if (running) L.chat.stepGroupPill.runningMcp else "MCP"} ${cleanShortText(t.name, 28)}".trim()
        ToolType.BASH -> summarizeShellIntent(t.command, running)
        else -> {
            val verb = if (running) L.common.running else L.chat.stepGroupPill.ran
            val name = cleanShortText(t.name, 28)
            if (name.isNotEmpty() && !name.equals("bash", ignoreCase = true)) "$verb $name" else verb
        }
    }
}

private fun summarizeShellIntent(cmd: String, running: Boolean): String {
    val c = cmd.lowercase()
    return when {
        c.contains("git ") -> if (running) "Updating Git" else "Updated Git"
        c.contains("test") || c.contains("pytest") || c.contains("jest") || c.contains("vitest") ->
            if (running) "Running tests" else "Ran tests"
        c.contains("build") || c.contains("compile") || c.contains("tsc") || c.contains("vite") || c.contains("assemble") ->
            if (running) "Building project" else "Built project"
        c.contains("install") || c.contains("npm ci") || c.contains("pnpm ") ->
            if (running) "Installing packages" else "Installed packages"
        c.contains("gh ") -> if (running) "Checking GitHub" else "Checked GitHub"
        c.contains("curl ") || c.contains("wget ") -> if (running) "Fetching data" else "Fetched data"
        else -> if (running) L.common.running else L.chat.stepGroupPill.ran
    }
}

private fun shortPathName(raw: String?): String? {
    val first = firstLine(raw.orEmpty())?.trim('"', '\'', '`') ?: return null
    if (first.contains('\n') || first.contains("&&") || first.contains('|')) return null
    val seg = first.substringAfterLast('/').substringAfterLast('\\').trim()
    return cleanShortText(seg.ifEmpty { first }, 36).takeIf { it.isNotEmpty() }
}

private fun cleanShortText(raw: String, maxChars: Int): String {
    val clean = raw.replace("`", "").replace(Regex("""\s+"""), " ").trim()
    return if (clean.length <= maxChars) clean else clean.take(maxChars - 1).trimEnd() + "…"
}

private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

/** "8s", "1m 05s", "1h 02m". */
private fun elapsed(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> String.format(java.util.Locale.US, "%dm %02ds", s / 60, s % 60)
        else -> String.format(java.util.Locale.US, "%dh %02dm", s / 3600, (s % 3600) / 60)
    }
}

/** One line about a step: "Running: npm test", "Read: src/App.kt", "Thinking…", "Thought: Checking the config". */
private fun stepLabel(step: ChatFeedItem.AssistantBlock): String? = when (val block = step.block) {
    is MarkdownBlock.AgentThought -> if (block.isStreaming) L.chat.stepGroupPill.thinking else firstLine(block.thought)?.let { L.chat.stepGroupPill.thoughtValue(it) }
    is MarkdownBlock.AgentTool -> {
        val t = block.toolCall
        val runningNow = t.status == "RUNNING"
        val outcome = t.outcome(block.hasContinuation)
        val verb = when {
            outcome == ToolOutcome.FAILED -> L.common.failed
            outcome == ToolOutcome.STOPPED -> L.common.stopped
            outcome == ToolOutcome.NON_ZERO -> L.chat.stepGroupPill.ran
            t.status == "REJECTED" -> L.chat.stepGroupPill.rejected
            else -> when (t.toolType) {
                ToolType.VIEW_FILE -> if (runningNow) L.chat.stepGroupPill.reading else L.chat.stepGroupPill.read
                ToolType.EDIT_FILE -> if (runningNow) L.chat.stepGroupPill.editing else L.chat.stepGroupPill.edited
                ToolType.LIST_DIR -> if (runningNow) L.chat.stepGroupPill.listing else L.chat.stepGroupPill.listed
                ToolType.GREP_SEARCH, ToolType.FIND -> if (runningNow) L.chat.stepGroupPill.searching else L.chat.stepGroupPill.searched
                ToolType.SEARCH_WEB -> if (runningNow) L.chat.stepGroupPill.searchingWeb else L.chat.stepGroupPill.searchedWeb
                ToolType.READ_URL -> if (runningNow) L.chat.stepGroupPill.fetching else L.chat.stepGroupPill.fetched
                ToolType.MATH -> if (runningNow) L.chat.stepGroupPill.evaluating else L.chat.stepGroupPill.evaluated
                ToolType.MCP -> if (runningNow) L.chat.stepGroupPill.runningMcp else "MCP"
                else -> if (runningNow) L.common.running else L.chat.stepGroupPill.ran
            }
        }
        val target = firstLine(t.command)
        if (target != null) "$verb: $target" else verb
    }
    else -> null
}

private fun firstLine(text: String): String? =
    text.lineSequence()
        .map { it.trim().trimStart('#', '*', '-', '>', ' ').trimEnd('*', ' ') }
        .firstOrNull { it.isNotBlank() }
        ?.take(200)
