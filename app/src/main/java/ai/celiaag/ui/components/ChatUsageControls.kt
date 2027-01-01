package ai.celiaag.ui.components

import ai.celiaag.domain.model.ChatMessage
import ai.celiaag.domain.model.RequestUsage
import ai.celiaag.i18n.L
import ai.celiaag.theme.AppColors
import ai.celiaag.ui.foundation.LocalReducedMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

internal enum class ContextLevel { Idle, Low, Medium, High, Critical }

internal fun contextLevel(fraction: Float?): ContextLevel = when {
    fraction == null || fraction <= 0f -> ContextLevel.Idle
    fraction >= .90f -> ContextLevel.Critical
    fraction >= .75f -> ContextLevel.High
    fraction >= .50f -> ContextLevel.Medium
    else -> ContextLevel.Low
}

@Composable
internal fun contextLevelColor(fraction: Float?): Color {
    val colors = MaterialTheme.colorScheme
    return when (contextLevel(fraction)) {
        ContextLevel.Idle -> colors.onSurfaceVariant
        ContextLevel.Low -> AppColors.success
        ContextLevel.Medium -> AppColors.warning
        ContextLevel.High -> lerp(AppColors.warning, colors.error, .5f)
        ContextLevel.Critical -> colors.error
    }
}

internal enum class CacheState { Active, Expiring, Expired, Inactive }

internal fun cacheState(usage: RequestUsage, nowMs: Long): CacheState {
    if (usage.compacted) return CacheState.Inactive
    val remaining = usage.remainingCacheMs(nowMs)
    return when {
        remaining != null && remaining > 60_000L -> CacheState.Active
        remaining != null && remaining > 0L -> CacheState.Expiring
        remaining != null -> CacheState.Expired
        usage.cacheRead > 0 || usage.cacheWrite > 0 -> CacheState.Active
        else -> CacheState.Inactive
    }
}

@Composable
internal fun ContextRingIcon(
    fraction: Float?,
    size: Dp,
    strokeWidth: Dp,
    live: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val level = contextLevel(fraction)
    val reduced = LocalReducedMotion.current
    val tint by animateColorAsState(contextLevelColor(fraction), tween(240), label = "Context color")
    val sweep by animateFloatAsState((fraction ?: 0f).coerceIn(0f, 1f), tween(300), label = "Context sweep")
    val animate = !reduced && (live || level == ContextLevel.Critical)
    val orbitAngle: Float
    val pulseAlpha: Float
    if (animate) {
        val transition = rememberInfiniteTransition(label = "Context ring live")
        orbitAngle = if (live) {
            transition.animateFloat(
                0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "Context orbit"
            ).value
        } else 0f
        pulseAlpha = transition.animateFloat(
            if (level == ContextLevel.Critical) .55f else .62f, 1f,
            infiniteRepeatable(tween(if (level == ContextLevel.Critical) 700 else 900), RepeatMode.Reverse),
            label = "Context pulse"
        ).value
    } else {
        orbitAngle = 0f
        pulseAlpha = 1f
    }
    val track = colors.onSurface.copy(alpha = if (sweep > 0f) .18f else .26f)
    Canvas(modifier.size(size)) {
        val line = strokeWidth.toPx()
        val inset = Offset(line / 2, line / 2)
        val area = Size(this.size.width - line, this.size.height - line)
        drawArc(track, 0f, 360f, false, inset, area, style = Stroke(line))
        if (sweep > 0f) {
            drawArc(
                tint.copy(alpha = if (animate) pulseAlpha else 1f),
                -90f, 360f * sweep, false, inset, area,
                style = Stroke(line, cap = StrokeCap.Round)
            )
            if (level == ContextLevel.Critical) {
                drawCircle(tint.copy(alpha = pulseAlpha), radius = line * .65f)
            }
        } else if (live && !reduced) {
            drawArc(
                colors.primary.copy(alpha = .75f),
                orbitAngle - 90f, 72f, false, inset, area,
                style = Stroke(line, cap = StrokeCap.Round)
            )
        }
    }
}

internal class UsageControls(
    val context: String,
    val fraction: Double?,
    val cache: String,
    val openContext: () -> Unit,
    val openCache: () -> Unit,
    val cacheState: CacheState = CacheState.Inactive
)

@Composable
internal fun AgentMenuScope.UsageActions(controls: UsageControls) {
    val colors = MaterialTheme.colorScheme
    val tint = contextLevelColor(controls.fraction?.toFloat())
    val (cacheIcon, cacheTint) = when (controls.cacheState) {
        CacheState.Active -> Icons.Outlined.Bolt to AppColors.success
        CacheState.Expiring -> Icons.Outlined.Timer to AppColors.warning
        CacheState.Expired -> Icons.Outlined.HourglassEmpty to colors.error
        CacheState.Inactive -> Icons.Outlined.Timer to colors.onSurfaceVariant
    }
    Action(L.local.chatUi.context, Icons.Outlined.DataUsage, controls.context, tint,
        chip = ChipOrder.Context, onClick = controls.openContext)
    Action(L.claude.chatControls.promptCache, cacheIcon, controls.cache, cacheTint,
        chip = ChipOrder.Extra, onClick = controls.openCache)
}

/** Avoid invalidating the composer on every streaming text delta. */
@Composable
internal fun hasChatMessages(messages: StateFlow<List<ChatMessage>>): Boolean {
    val present = remember(messages) { messages.map { it.isNotEmpty() }.distinctUntilChanged() }
    return present.collectAsState(messages.value.isNotEmpty()).value
}

private fun shortCount(n: Long) = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
    else -> n.toString()
}

private fun count(n: Long) = "%,d".format(n)

@Composable
internal fun ContextReading(usage: RequestUsage, hasMessages: Boolean) {
    val used = usage.used
    val limit = usage.window
    if (used > 0 && limit > 0) {
        val fraction = used.toDouble() / limit
        ContextMeter(
            L.claude.chatControls.compacttokensOfCompacttokens2TokensUsed(
                count(used), count(limit), (fraction * 100).toInt()
            ), fraction
        )
    } else {
        if (limit > 0) ContextTokenRow(L.claude.chatControls.contextWindow, count(limit))
        if (used > 0) Text(L.dsh.chatUi.tokensTokens(count(used)), fontSize = 13.sp)
        else Text(when {
            usage.compacted -> L.chatUsage.compacted
            hasMessages -> L.chatUsage.noUsage
            else -> L.chatUsage.waitForUsage
        }, fontSize = 13.sp)
    }
    if (usage.estimated && used > 0) {
        Text(L.components.tokenUsageDetails.tokenCountsAreEstimates, fontSize = 12.sp)
    }
}

/**
 * Own the dialogs outside both instances of AgentMenuScope. A menu closes before the chosen
 * dialog opens. Agents with refresh, sizing, or compaction controls keep their context dropdown.
 */
@Composable
internal fun rememberUsageControls(
    usage: RequestUsage,
    hasMessages: Boolean,
    onOpenContext: (() -> Unit)? = null
): UsageControls {
    val chat = LocalChatKey.current
    var showCache by remember(chat, usage.model) { mutableStateOf(false) }
    var showContext by remember(chat, usage.model) { mutableStateOf(false) }
    var now by remember(usage.atMs) { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Use the original timestamp on resume. Only a visible timer or open details need a clock.
    LaunchedEffect(lifecycle, usage.atMs, usage.ttlMs, showCache) {
        val start = usage.atMs ?: return@LaunchedEffect
        if (start <= 0 || (!showCache && usage.ttlMs <= 0)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                if (!showCache && (usage.remainingCacheMs(now) ?: 0) <= 0) break
                delay(60_000L - (now - start).coerceAtLeast(0) % 60_000L)
            }
        }
    }
    val fraction = if (usage.used > 0 && usage.window > 0) usage.used.toDouble() / usage.window else null
    val contextLabel = when {
        fraction != null -> "${(fraction * 100).toInt()}%"
        usage.used > 0 -> L.chatUsage.used(shortCount(usage.used))
        usage.window > 0 -> L.chatUsage.limit(shortCount(usage.window))
        !hasMessages || usage.compacted -> L.chatUsage.waiting
        else -> L.chatUsage.unavailable
    }
    val remaining = usage.remainingCacheMs(now)
    val cacheLabel = when {
        usage.compacted -> L.chatUsage.waiting
        remaining != null && remaining > 0 -> L.chatUsage.cacheTime((remaining + 59_999L) / 60_000L)
        remaining != null -> L.chatUsage.expired
        usage.cacheRead > 0 -> L.chatUsage.cacheRead(shortCount(usage.cacheRead))
        usage.cacheWrite > 0 -> L.chatUsage.cacheWrite(shortCount(usage.cacheWrite))
        else -> L.chatUsage.unavailable
    }
    if (onOpenContext == null) {
        ContextDropdown(showContext, { showContext = false }) {
            ContextReading(usage, hasMessages)
            if (usage.used > 0) {
                if (usage.input > 0) ContextTokenRow(L.dsh.chatUi.newInput, count(usage.input))
                CacheRows(usage)
                if (usage.output > 0) ContextTokenRow(L.dsh.chatUi.replyTokens, count(usage.output))
                Text(L.dsh.chatUi.fromLastRequest, fontSize = 12.sp)
            }
        }
    }
    if (showCache) {
        AlertDialog(
            onDismissRequest = { showCache = false },
            title = { Text(L.claude.chatControls.promptCache) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        usage.compacted -> Text(L.chatUsage.compacted)
                        usage.cacheRead <= 0 && usage.cacheWrite <= 0 -> Text(L.chatUsage.cacheUnavailable)
                        else -> {
                            CacheRows(usage)
                            Text(L.dsh.chatUi.fromLastRequest)
                            val at = usage.atMs
                            if (usage.cacheRead > 0 && at != null && at > 0 && at <= now) {
                                val age = (now - at) / 60_000L
                                Text(if (age == 0L) L.chatUsage.recentHit else L.chatUsage.lastHit(age))
                            }
                            if (remaining == null) Text(L.chatUsage.expiryUnknown)
                            else {
                                Text(cacheLabel)
                                Text(L.chatUsage.cacheEstimate(usage.ttlMs / 60_000L))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCache = false }) { Text(L.common.ok) } }
        )
    }
    return UsageControls(
        (if (usage.estimated && usage.used > 0) "≈" else "") + contextLabel, fraction, cacheLabel,
        onOpenContext ?: { showContext = true }, { showCache = true }, cacheState(usage, now)
    )
}

@Composable
private fun CacheRows(usage: RequestUsage) {
    if (usage.cacheRead > 0) ContextTokenRow(L.dsh.chatUi.cacheRead, count(usage.cacheRead))
    if (usage.cacheWrite > 0) ContextTokenRow(L.dsh.chatUi.cacheWrite, count(usage.cacheWrite))
}
