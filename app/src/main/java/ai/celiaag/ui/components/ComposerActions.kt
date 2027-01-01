// Adapted from Mangi-11/Eta 0fbbd4b, AgentChatInputBar.kt, 2026-12-16, GPL-3.0.
package ai.celiaag.ui.components

import ai.celiaag.domain.model.AgentKind
import ai.celiaag.domain.model.ModelQuota
import ai.celiaag.i18n.L
import ai.celiaag.theme.AppColors
import ai.celiaag.theme.ChatType
import ai.celiaag.ui.foundation.LocalReducedMotion
import androidx.compose.animation.*
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

internal enum class ComposerAction { Inactive, Record, Transcribe, Send, Queue, Stop }

@Composable
internal fun ComposerActions(
    name: String,
    quota: ModelQuota?,
    familyColor: Color,
    agent: AgentKind? = null,
    onModel: () -> Unit,
    onAttach: () -> Unit,
    onCall: (() -> Unit)?,
    callActive: Boolean,
    onDictate: (() -> Unit)?,
    action: ComposerAction,
    blocked: String?,
    warning: Boolean,
    separateStop: Boolean,
    onStop: () -> Unit,
    onPrimary: () -> Unit
) {
    val regular = if (rememberTalkBackOn()) 48.dp else 40.dp
    val colors = MaterialTheme.colorScheme
    val choices = LocalComposerChoices.current
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    val callLabel = if (callActive) L.components.chatInputBar.openVoiceCall else L.components.chatInputBar.startVoiceCall
    val dictateLabel = L.components.chatInputBar.liveDictation
    // Typing over a running reply adds Stop. Calls give up their place so the row stays on one line.
    val quick = choices?.takeIf { it.quick != null && !ai.celiaag.theme.ModernUi.controlChips }
    val call = onCall.takeUnless { quick != null && separateStop }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val modelSpace = with(LocalDensity.current) { 96.sp.toDp() }
        val layout = composerRow(maxWidth, modelSpace, regular, quick != null, separateStop, call != null, onDictate != null)
        val button = layout.button
        val quickSlot = layout.quickSlot
        val showQuick = layout.showQuick
        val overflow = layout.overflow
        val narrow = layout.narrow
        val dictate = onDictate.takeIf { layout.dictate }
        val stacked = narrow && maxHeight >= 132.dp
        val model: @Composable (Modifier) -> Unit = { space ->
            Box(
                modifier = space.heightIn(min = 44.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Surface(
                    onClick = {
                        feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ContextClick)
                        onModel()
                    },
                    modifier = Modifier.heightIn(min = 32.dp)
                        .then(if (choices == null) Modifier else Modifier.chatAnchor(choices.model, 14.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.onSurface.copy(alpha = .05f)
                ) {
                    ComposerModelLabel(name, quota, familyColor, agent)
                }
            }
        }
        Column {
            if (stacked) model(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                // Tiny floating windows can scroll secondary tools without moving Stop or Send.
                Row(
                    Modifier.weight(1f).then(if (narrow) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AttachButton(button, onAttach)
                    // Match the width already reserved above while the new agent registers its menu.
                    if (choices != null) Box(Modifier.size(button)) { AgentControlsButton(button) }
                    if (!stacked) model(if (narrow) Modifier.width(modelSpace) else Modifier.weight(1f))
                    if (showQuick && quick != null) QuickControls(quick, quickSlot)
                    if (overflow && call != null && dictate != null) {
                        val anchor = rememberChatAnchor()
                        var open by remember(anchor) { mutableStateOf(false) }
                        IconButton({ open = true }, Modifier.size(button).chatAnchor(anchor, button / 2)) {
                            Icon(Icons.Default.MoreHoriz, "$callLabel, $dictateLabel", Modifier.size(20.dp).chatAnchorContent(anchor),
                                tint = if (callActive) AppColors.success else colors.onSurfaceVariant)
                        }
                        ChatDropdownMenu(anchor, open, { open = false }, visual = { Icon(Icons.Default.MoreHoriz, null) }) {
                            ChatMenuRow(callLabel, Icons.Rounded.HeadsetMic, active = callActive) { open = false; call() }
                            ChatMenuRow(dictateLabel, Icons.Rounded.GraphicEq) { open = false; dictate() }
                        }
                    } else {
                        if (call != null) {
                            val callAlpha = if (callActive && !LocalReducedMotion.current) {
                                rememberInfiniteTransition(label = "Voice call").animateFloat(
                                    .55f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "Voice call alpha"
                                ).value
                            } else 1f
                            IconButton(call, Modifier.size(button).semantics { if (callActive) stateDescription = L.common.active }) {
                                Icon(Icons.Rounded.HeadsetMic, callLabel, Modifier.size(20.dp),
                                    tint = if (callActive) AppColors.success.copy(alpha = callAlpha) else colors.onSurfaceVariant)
                            }
                        }
                        if (dictate != null) {
                            IconButton(dictate, Modifier.size(button)) {
                                Icon(Icons.Rounded.GraphicEq, dictateLabel, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (separateStop) {
                    ComposerButton(ComposerAction.Stop, null, false, Modifier.size(button), onStop)
                }
                ComposerButton(action, blocked, warning, Modifier.size(button), onPrimary)
            }
        }
    }
}

/** What fits in the composer's action row. Sizes are measured against [maxWidth]. */
internal data class ComposerRow(
    val button: Dp, val quickSlot: Dp, val showQuick: Boolean,
    val overflow: Boolean, val dictate: Boolean, val narrow: Boolean
)

/** On a small phone the buttons tighten a little, so context, permissions and effort stay next to the model. */
internal fun composerRow(
    maxWidth: Dp, modelSpace: Dp, regular: Dp, quick: Boolean, stop: Boolean, call: Boolean, dictate: Boolean
): ComposerRow {
    fun row(button: Dp, slot: Dp, model: Dp, dictate: Boolean): ComposerRow {
        val buttons = 3 + (if (stop) 1 else 0) + (if (call) 1 else 0) + (if (dictate) 1 else 0)
        val quickSpace = if (quick) slot * QuickOrder.size else 0.dp
        val overflow = call && dictate && maxWidth < button * buttons + modelSpace + quickSpace
        val buttonSpace = button * (if (overflow) buttons - 1 else buttons)
        val least = minOf(model, modelSpace)
        // Without room the same controls remain in the options menu.
        val showQuick = quick && maxWidth - buttonSpace - quickSpace >= least
        val reserved = buttonSpace + if (showQuick) quickSpace else 0.dp
        return ComposerRow(button, slot, showQuick, overflow, dictate, maxWidth - reserved < least)
    }
    val large = regular > 40.dp
    val usual = row(regular, if (large) regular else 34.dp, 80.dp, dictate)
    if (!quick || usual.showQuick || large) return usual
    // Dictation gives up its place only while typing over a running reply, as calls do.
    return row(36.dp, 32.dp, 64.dp, dictate && !stop).takeIf { it.showQuick } ?: usual
}

@Composable
internal fun ComposerButton(
    action: ComposerAction,
    blocked: String?,
    warning: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val muted = blocked != null || action == ComposerAction.Inactive
    val fill by animateColorAsState(
        when {
            muted -> colors.onSurface.copy(alpha = if (colors.surface.luminance() < .5f) .10f else .06f)
            action == ComposerAction.Stop -> colors.error
            warning -> AppColors.warning
            action == ComposerAction.Queue -> AppColors.info
            action == ComposerAction.Record || action == ComposerAction.Transcribe -> AppColors.accentAlt
            else -> colors.primary
        }, tween(160), label = "Composer action"
    )
    val ink = when {
        muted -> colors.onSurfaceVariant
        action == ComposerAction.Stop -> colors.onError
        warning -> if (AppColors.warning.luminance() > .25f) Color.Black else Color.White
        action == ComposerAction.Queue -> if (AppColors.info.luminance() > .35f) Color.Black else Color.White
        action == ComposerAction.Record || action == ComposerAction.Transcribe -> if (AppColors.accentAlt.luminance() > .35f) Color.Black else Color.White
        else -> colors.onPrimary
    }
    val label = when (action) {
        ComposerAction.Stop -> L.common.stop
        ComposerAction.Queue -> L.queue.add
        ComposerAction.Record -> L.components.chatInputBar.recordVoiceNote
        ComposerAction.Transcribe -> L.components.chatInputBar.recordAndTranscribe
        else -> L.common.send
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.size(32.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = action,
                transitionSpec = {
                    (fadeIn(tween(130)) + scaleIn(tween(160), initialScale = .72f)) togetherWith
                        (fadeOut(tween(90)) + scaleOut(tween(110), targetScale = .72f))
                },
                contentAlignment = Alignment.Center,
                label = "Composer glyph"
            ) { glyph ->
                when (glyph) {
                    ComposerAction.Stop -> Icon(rememberSymbolPainter(MiuixIcons.Symbol.Close1), null, Modifier.size(15.dp), tint = ink)
                    ComposerAction.Queue -> Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, Modifier.size(20.dp), tint = ink)
                    ComposerAction.Record, ComposerAction.Transcribe -> Icon(Icons.Rounded.Mic, null, Modifier.size(20.dp), tint = ink)
                    else -> Icon(rememberSymbolPainter(MiuixIcons.Symbol.Send), null, Modifier.size(17.dp), tint = ink)
                }
            }
        }
        // Only the glyph animates. Replacing this target cancels a down in progress
        // if, for example, the agent finishes before a finger lifts from Queue.
        key(action, blocked, warning) {
            Box(Modifier.matchParentSize().clip(CircleShape)
                .clickable(enabled = action != ComposerAction.Inactive, role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = label
                    if (blocked != null) stateDescription = blocked
                })
        }
    }
}

/** Use the space actually left by controls, voice and queue actions, including in a floating window. */
@Composable
internal fun ComposerModelLabel(name: String, quota: ModelQuota?, familyColor: Color, agent: AgentKind? = null) {
    val left = quota?.pillRemaining
    val pct = quota?.pillText
    val density = androidx.compose.ui.platform.LocalDensity.current
    BoxWithConstraints(
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp).chatAnchorContent(LocalComposerChoices.current?.model),
        contentAlignment = Alignment.CenterStart
    ) {
        val stacked = left != null && pct != null && maxWidth < with(density) { 154.sp.toDp() }
        val showChevron = maxWidth >= with(density) { 96.sp.toDp() }
        val showIcon = maxWidth >= with(density) { 104.sp.toDp() }
        @Composable
        fun QuotaLabel() {
            if (quota != null && left != null && pct != null) {
                Text(
                    if (quota.pillIsWeekly) "7d $pct" else pct,
                    fontSize = 10.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                    color = lerp(ai.celiaag.ui.models.quotaLeftColor(left), AppColors.onBackground, .22f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = if (quota.pillIsWeekly) L.components.a11y.quotaLeftWeekly(pct)
                            else L.components.a11y.quotaLeft(pct)
                    }
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showIcon) {
                val sparkAlpha = if (LocalComposerStreaming.current && !LocalReducedMotion.current) {
                    rememberInfiniteTransition(label = "Model sparkle").animateFloat(
                        .5f, 1f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "Model sparkle alpha"
                    ).value
                } else 1f
                if (agent != null) {
                    AgentLogo(agent, Modifier.size(14.dp).alpha(sparkAlpha), monochrome = false)
                } else {
                    Icon(Icons.Outlined.AutoAwesome, null, tint = familyColor.copy(alpha = familyColor.alpha * sparkAlpha), modifier = Modifier.size(13.5.dp))
                }
                Spacer(Modifier.width(5.dp))
            }
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    name, modifier = Modifier.clearAndSetSemantics {
                        contentDescription = "$name, ${L.components.chatInputBar.switchModel}"
                    }, style = ChatType.effort, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = .92f), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (stacked) QuotaLabel()
            }
            if (!stacked && pct != null) {
                Spacer(Modifier.width(5.dp))
                QuotaLabel()
            }
            if (showChevron) {
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .75f))
            }
        }
    }
}

