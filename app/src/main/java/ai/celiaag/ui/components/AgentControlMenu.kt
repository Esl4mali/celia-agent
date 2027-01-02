// Celia's agent controls use the anchor, press and selection patterns of
// Mangi-11/Eta 0fbbd4b, AgentChatInputBar.kt, 2026-12-15, GPL-3.0.
package ai.celiaag.ui.components

import ai.celiaag.data.skills.SkillEngineClient
import ai.celiaag.data.skills.SmartMode
import ai.celiaag.domain.model.AgentKind
import ai.celiaag.i18n.L
import ai.celiaag.theme.AppColors
import kotlinx.coroutines.launch
import ai.celiaag.ui.foundation.LocalReducedMotion
import ai.celiaag.ui.navigation.LocalWindowNavigation
import ai.celiaag.ui.settings.settingsSection
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

internal data class ControlsButtonState(val agent: AgentKind, val indicator: Color?, val status: String?)

@Composable
internal fun Sliders(state: ControlsButtonState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val iconTint by animateColorAsState(
        state.indicator?.let { lerp(it, colors.onSurface, .25f) } ?: colors.onSurfaceVariant,
        tween(180), label = "Sliders tint"
    )
    Box(modifier.size(20.dp)) {
        Icon(
            rememberSymbolPainter(MiuixIcons.Symbol.Tune), null, Modifier.fillMaxSize(),
            tint = iconTint
        )
        state.indicator?.let { tint ->
            val color by animateColorAsState(tint, tween(160), label = "Agent mode")
            val dotAlpha = if (LocalComposerStreaming.current && !LocalReducedMotion.current) {
                rememberInfiniteTransition(label = "Sliders dot").animateFloat(
                    .45f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "Sliders dot alpha"
                ).value
            } else 1f
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(7.dp)
                    .background(color.copy(alpha = dotAlpha), CircleShape)
                    .border(1.5.dp, colors.surfaceContainer, CircleShape)
            )
        }
    }
}

@Composable
internal fun AgentControlsButton(size: Dp) {
    val choices = LocalComposerChoices.current ?: return
    val state = choices.controlsButton ?: return
    val feedback = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val anchor = choices.controls
    val description = "${state.agent.label()} · ${L.common.options}"
    Box(
        Modifier.size(size).chatAnchor(anchor, size / 2).clip(CircleShape)
            .glassPress(interaction)
            .clickable(
                interactionSource = interaction, indication = null, role = Role.Button,
                onClick = {
                    feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    choices.controlsOpen = true
                }
            )
            .semantics {
                contentDescription = description
                state.status?.let { stateDescription = it }
            },
        contentAlignment = Alignment.Center
    ) {
        Sliders(state, Modifier.chatAnchorContent(anchor))
    }
}

/**
 * The optional chip row and popup share the same declarations. Agent state, listeners, detailed
 * pickers and dialogs stay in the footer when the popup hands off to them.
 */
@Composable
internal fun AgentControlMenu(
    agent: AgentKind,
    indicator: Color? = null,
    status: String? = null,
    content: @Composable AgentMenuScope.() -> Unit
) {
    val choices = LocalComposerChoices.current ?: return
    val navigation = LocalWindowNavigation.current
    val scope = rememberCoroutineScope()
    val smartMode by SkillEngineClient.mode.collectAsState()
    val smartStatus by SkillEngineClient.status.collectAsState()
    val smartTint = when (smartMode) {
        SmartMode.SAVER -> AppColors.success
        SmartMode.PRO -> AppColors.warning
        SmartMode.AUTO -> MaterialTheme.colorScheme.primary
    }
    val smartIcon = when (smartMode) {
        SmartMode.SAVER -> Icons.Outlined.Bolt
        SmartMode.PRO -> Icons.Outlined.Psychology
        SmartMode.AUTO -> Icons.Outlined.AutoAwesome
    }
    LaunchedEffect(Unit) { SkillEngineClient.refresh() }
    val button = ControlsButtonState(agent, indicator, status)
    SideEffect {
        choices.controlsButton = button
        choices.quick = content
    }
    DisposableEffect(choices) {
        onDispose {
            choices.controlsOpen = false
            choices.controlsButton = null
            choices.quick = null
        }
    }
    if (LocalShowControlChips.current) {
        key(choices, agent) {
            val chips = remember { AgentMenuScope(choices, null, agent) }
            ControlChipRow {
                chips.content()
                chips.Choice(
                    title = "Smart Mode",
                    icon = smartIcon,
                    value = smartMode.label,
                    tint = smartTint,
                    options = SmartMode.entries,
                    selected = smartMode,
                    label = { it.label },
                    detail = { it.detail },
                    chipOrder = ChipOrder.Extra,
                    optionIcon = {
                        when (it) {
                            SmartMode.AUTO -> Icons.Outlined.AutoAwesome
                            SmartMode.SAVER -> Icons.Outlined.Bolt
                            SmartMode.PRO -> Icons.Outlined.Psychology
                        }
                    },
                    select = { next -> scope.launch { SkillEngineClient.setMode(next) } }
                )
            }
        }
    }
    ChatDropdownMenu(
        anchor = choices.controls,
        expanded = choices.controlsOpen,
        maxWidth = 276.dp,
        maxHeight = 520.dp,
        onDismissRequest = { choices.controlsOpen = false },
        visual = { Sliders(button) }
    ) {
        val entry = LocalMenuEntry.current
        val menu = remember(choices, entry) { AgentMenuScope(choices, entry) }
        val page = menu.page
        val reducedMotion = LocalReducedMotion.current
        if (page != null) {
            val back = { menu.page = null }
            BackHandler(onBack = back)
            DisposableEffect(entry) {
                entry?.backToParent = back
                onDispose { entry?.backToParent = null }
            }
        }
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else if (targetState != null) {
                    (slideInHorizontally(tween(200)) { it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { -it / 5 } + fadeOut(tween(120)))
                } else {
                    (slideInHorizontally(tween(200)) { -it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { it / 5 } + fadeOut(tween(120)))
                }
            },
            label = "Agent menu page"
        ) { currentPage ->
            CompositionLocalProvider(LocalRenderedMenuPage provides currentPage) {
            Column(Modifier.fillMaxWidth()) {
                if (currentPage == null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                            .semantics(mergeDescendants = true) { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AgentLogo(agent, Modifier.size(16.dp))
                        Text(agent.label(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { menu.page = null }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, L.common.back, Modifier.size(18.dp))
                        }
                        Text(
                            currentPage, Modifier.weight(1f).padding(end = 12.dp).semantics { heading() },
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                ChatMenuDivider()
                menu.content()
                if (currentPage == null) {
                    val saved = smartStatus?.stats?.rawTokensAvoided ?: 0
                    val valueLabel = if (saved > 0) "${smartMode.label} · ${SkillEngineClient.formatSavedTokens(saved)}" else smartMode.label
                    menu.Choice(
                        title = "Smart Mode",
                        icon = smartIcon,
                        value = valueLabel,
                        tint = smartTint,
                        options = SmartMode.entries,
                        selected = smartMode,
                        label = { it.label },
                        detail = { it.detail },
                        optionIcon = {
                            when (it) {
                                SmartMode.AUTO -> Icons.Outlined.AutoAwesome
                                SmartMode.SAVER -> Icons.Outlined.Bolt
                                SmartMode.PRO -> Icons.Outlined.Psychology
                            }
                        },
                        select = { next -> scope.launch { SkillEngineClient.setMode(next) } }
                    )
                }
                if (currentPage == null && choices.prompts.available) {
                    ChatMenuDivider()
                    menu.Action(
                        L.chat.promptNav.prompts, Icons.Filled.FormatListNumbered,
                        tint = AppColors.accentIndigo,
                        onLongClickLabel = L.chat.promptNav.showArrows,
                        onLongClick = {
                            choices.prompts.arrowsOn = true
                        }
                    ) { choices.prompts.openList(fromCounter = false) }
                }
                if (currentPage == null) {
                    menu.Action(L.common.settings, Icons.Outlined.Settings, tint = AppColors.info) {
                        navigation.settings(agent.settingsSection)
                    }
                }
            }
            }
        }
    }
}

private val LocalRenderedMenuPage = compositionLocalOf<String?> { null }

internal class AgentMenuScope(
    private val choices: ComposerChoices,
    private val entry: ChatMenuEntry?,
    private val chipAgent: AgentKind? = null
) {
    val showingChips get() = chipAgent != null
    var page by mutableStateOf<String?>(null)

    fun choose(action: () -> Unit) {
        if (!choices.controlsOpen || entry?.accepted == true || entry?.shown == false) return
        entry?.accepted = true
        choices.controlsOpen = false
        action()
    }

    @Composable
    fun Action(
        title: String,
        icon: ImageVector,
        value: String? = null,
        tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        enabled: Boolean = true,
        chip: ChipOrder? = null,
        onLongClickLabel: String? = null,
        onLongClick: (() -> Unit)? = null,
        onClick: (() -> Unit)? = null
    ) {
        val renderedPage = if (chipAgent != null) null else LocalRenderedMenuPage.current
        if (renderedPage != null) return
        if (chipAgent != null) {
            if (chip == null || onClick == null || !enabled) return
            val anchor = rememberChatAnchor(title)
            DisposableEffect(anchor) {
                onDispose { if (choices.contextChip === anchor) choices.contextChip = null }
            }
            val feedback = LocalHapticFeedback.current
            val text = if (value.isNullOrBlank()) title else "$title $value"
            AgentControlChip(chip, icon, text, accent = tint, anchor = anchor) {
                feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                if (chip == ChipOrder.Context) choices.contextChip = anchor
                onClick()
            }
            return
        }
        val modifier = if (onClick == null) Modifier.semantics(mergeDescendants = true) {} else
            Modifier.combinedClickable(
                enabled = enabled, role = Role.Button, onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick?.let { action -> { choose(action) } },
                onClick = { choose(onClick) }
            )
        ControlRow(title, icon, value, tint, modifier, enabled) {
            if (onClick != null) Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) .40f else .18f)
            )
        }
    }

    @Composable
    fun Toggle(title: String, icon: ImageVector, checked: Boolean, onChange: (Boolean) -> Unit) {
        if (chipAgent == null && LocalRenderedMenuPage.current != null) return
        val feedback = LocalHapticFeedback.current
        if (chipAgent != null) {
            val label = if (checked) title else "$title · ${L.common.off}"
            AgentControlChip(ChipOrder.Toggle, icon, label, description = title, checked = checked, accent = chipAgent.accent()) {
                onChange(!checked)
                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            return
        }
        val colors = MaterialTheme.colorScheme
        val track by animateColorAsState(
            if (checked) colors.primary else colors.onSurface.copy(alpha = .23f), tween(160), label = "Switch track"
        )
        val position by animateDpAsState(if (checked) 16.dp else 3.dp, tween(160), label = "Switch thumb")
        ControlRow(
            title, icon, null, if (checked) colors.primary else colors.onSurfaceVariant,
            Modifier.toggleable(checked, role = Role.Switch) {
                if (choices.controlsOpen) {
                    onChange(it)
                    feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        ) {
            Box(Modifier.size(35.dp, 22.dp).background(track, CircleShape)) {
                Box(Modifier.offset(x = position, y = 3.dp).size(16.dp).background(Color.White, CircleShape))
            }
        }
    }

    @Composable
    fun Section(
        title: String,
        icon: ImageVector,
        value: String,
        tint: Color,
        content: @Composable () -> Unit
    ) {
        if (chipAgent != null) return
        val renderedPage = LocalRenderedMenuPage.current
        // Keep the declarations composed so changes in model capabilities
        // also update the open page. Only one list is ever measured or drawn.
        if (renderedPage == page) {
            DisposableEffect(title) {
                onDispose { if (page == title) page = null }
            }
        }
        if (renderedPage == title) {
            content()
        } else if (renderedPage == null) {
            val feedback = LocalHapticFeedback.current
            ControlRow(title, icon, value, tint, Modifier.clickable(role = Role.Button) {
                if (choices.controlsOpen && page == null) {
                    feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    page = title
                }
            }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = .40f))
            }
        }
    }

    @Composable
    fun <T> Choice(
        title: String, icon: ImageVector, value: String, tint: Color,
        options: List<T>, selected: T, label: (T) -> String,
        enabled: Boolean = true, off: ((T) -> Boolean)? = null,
        effortChip: Boolean = false,
        chipOrder: ChipOrder? = null,
        detail: ((T) -> String?)? = null,
        optionIcon: ((T) -> ImageVector?)? = null,
        select: (T) -> Unit
    ) {
        if (enabled && off != null && options.size == 2 && options.count(off) == 1 && selected in options) {
            Toggle(title, icon, !off(selected)) { checked ->
                select(options.first { off(it) != checked })
            }
            return
        }
        val feedback = LocalHapticFeedback.current
        val rows: @Composable (() -> Unit) -> Unit = { close ->
            if (!enabled) {
                Text(
                    L.models.modelSelectorBottom.waitForReply, Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            options.forEach { option ->
                ChatMenuRow(
                    label = label(option),
                    icon = optionIcon?.invoke(option),
                    detail = detail?.invoke(option),
                    active = option == selected,
                    enabled = enabled
                ) {
                    close()
                    select(option)
                    feedback.performHapticFeedback(HapticFeedbackType.Confirm)
                }
            }
        }
        if (chipAgent != null) {
            ChipChoice(title, icon, value, chipOrder ?: if (effortChip) ChipOrder.Effort else ChipOrder.Mode, tint, hasDetails = detail != null, options = rows)
        } else {
            Section(title, icon, value, tint) { rows { choices.controlsOpen = false } }
        }
    }
}

@Composable
private fun ControlRow(
    title: String,
    icon: ImageVector,
    value: String?,
    tint: Color,
    modifier: Modifier,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit
) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(RoundedCornerShape(10.dp))
            .then(modifier).heightIn(min = if (LocalTalkBackOn.current) 48.dp else 38.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = if (enabled) tint else ink.copy(alpha = .35f))
        Text(title, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal,
            color = ink.copy(alpha = if (enabled) .92f else .4f))
        if (value != null) {
            Text(
                value, Modifier.weight(1f), textAlign = TextAlign.End,
                fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium,
                color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        trailing()
    }
}
