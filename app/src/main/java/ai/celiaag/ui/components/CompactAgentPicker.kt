package ai.celiaag.ui.components

import ai.celiaag.domain.model.AgentKind
import ai.celiaag.i18n.L
import ai.celiaag.i18n.LanguageManager
import ai.celiaag.ui.jarvis.Cyan
import ai.celiaag.ui.jarvis.JarvisBotIcon
import ai.celiaag.ui.teams.TeamsAccent
import ai.celiaag.ui.teams.TeamsEmblemIcon
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private class AgentChoice(
    val id: String,
    val name: String,
    val description: String,
    val accent: Color,
    val active: Boolean,
    val logo: @Composable (Int) -> Unit,
    val status: String? = null,
    val dot: Color? = null,
    val pick: () -> Unit
)

internal fun AgentKind.pickerDescription(
    arabic: Boolean = LanguageManager.currentId.contains("ar", ignoreCase = true)
): String = when (this) {
    AgentKind.AGY -> if (arabic) "نماذج Gemini وClaude بخطة Google" else "Gemini & Claude · Google plan"
    AgentKind.CLAUDE -> if (arabic) "وكيل Anthropic للبرمجة المتقدمة" else "Anthropic's agentic coding CLI"
    AgentKind.OPENCODE -> if (arabic) "مفتوح المصدر · +200 مزود ونماذج مجانية" else "Open-source · 200+ providers & free"
    AgentKind.CODEX -> if (arabic) "وكيل OpenAI للبرمجة المستقلة" else "OpenAI's autonomous coding agent"
    AgentKind.DSH -> if (arabic) "وكيل DeepSeek · أي مزود أو API" else "DeepSeek agent · any API endpoint"
    AgentKind.LOCAL -> if (arabic) "نماذج محلية على الهاتف بدون إنترنت" else "Offline on-device GPU models"
}

private fun jarvisPickerDescription(arabic: Boolean = LanguageManager.currentId.contains("ar", ignoreCase = true)): String =
    if (arabic) "تحكم صوتي ذكي بالتطبيق بالكامل" else "Hands-free voice command center"

private fun teamsPickerDescription(arabic: Boolean = LanguageManager.currentId.contains("ar", ignoreCase = true)): String =
    if (arabic) "فريق وكلاء بأدوار وذاكرة مستقلة" else "AI colleagues with roles & memory"

@Composable
internal fun CompactAgentPicker(
    selected: AgentKind,
    agents: List<AgentKind>,
    statusColors: Map<AgentKind, Color>,
    statusLabels: Map<AgentKind, String>,
    teamsSelected: Boolean,
    onSelect: (AgentKind) -> Unit,
    onNewJarvisChat: (() -> Unit)?,
    onOpenTeams: (() -> Unit)?,
    modifier: Modifier
) {
    val choices = buildList {
        agents.forEach { agent ->
            add(AgentChoice(
                id = agent.name,
                name = agent.label(),
                description = agent.pickerDescription(),
                accent = agent.accent(),
                active = selected == agent && !teamsSelected,
                logo = { AgentLogo(agent, Modifier.size(it.dp)) },
                status = statusLabels[agent],
                dot = statusColors[agent],
                pick = { onSelect(agent) }
            ))
        }
        if (onNewJarvisChat != null) {
            add(AgentChoice(
                id = "jarvis",
                name = L.common.jarvis,
                description = jarvisPickerDescription(),
                accent = Cyan,
                active = false,
                logo = { JarvisBotIcon(it.dp, Cyan) },
                pick = onNewJarvisChat
            ))
        }
        if (onOpenTeams != null) {
            add(AgentChoice(
                id = "teams",
                name = L.common.teams,
                description = teamsPickerDescription(),
                accent = TeamsAccent,
                active = teamsSelected,
                logo = { TeamsEmblemIcon(it.dp, TeamsAccent) },
                pick = onOpenTeams
            ))
        }
    }
    val current = choices.firstOrNull { it.active } ?: choices.firstOrNull() ?: return
    val canSwitch = choices.size > 1
    val anchor = rememberChatAnchor()
    var open by remember(anchor, canSwitch) { mutableStateOf(false) }
    var pendingId by remember(anchor, canSwitch) { mutableStateOf<String?>(null) }
    val pending = choices.firstOrNull { it.id == pendingId }
    // Switching agents replaces the draft and its anchor. Both glass and solid
    // menus release the anchor after their exit transition has finished.
    if (pendingId != null && !anchor.handingOff) {
        LaunchedEffect(anchor, pendingId) {
            pendingId = null
            pending?.pick?.invoke()
        }
    }
    val haptics = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latest by rememberUpdatedState(choices)
    var railWidth by remember { mutableIntStateOf(0) }
    var dragging by remember(agents, choices.size) { mutableStateOf(false) }
    var hover by remember { mutableIntStateOf(-1) }
    val slide = if (!canSwitch || LocalTalkBackOn.current) Modifier else {
        Modifier.pointerInput(agents, choices.size, rtl) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    hover = -1
                    dragging = true
                },
                onDrag = { change, _ ->
                    // The trigger and the strip share a center. Lifting outside cancels the switch.
                    val x = change.position.x + (railWidth - size.width) / 2f
                    hover = if (x < 0f || x >= railWidth || change.position.y !in -size.height.toFloat()..size.height * 2f) -1
                    else {
                        val index = (x * latest.size / railWidth).toInt()
                        if (rtl) latest.lastIndex - index else index
                    }
                },
                onDragCancel = { dragging = false },
                onDragEnd = {
                    dragging = false
                    latest.getOrNull(hover)?.pick?.invoke()
                }
            )
        }
    }
    Box(
        modifier.widthIn(max = (choices.size * 54).coerceAtLeast(224).dp).fillMaxWidth()
            .onSizeChanged { railWidth = it.width },
        contentAlignment = Alignment.Center
    ) {
        val trigger = if (canSwitch) {
            Modifier.chatAnchor(anchor, 19.dp)
                .clickable(role = Role.Button, onClickLabel = L.chat.screen.chooseAgent) {
                    if (!dragging && !open && pendingId == null) {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        open = true
                    }
                }
        } else Modifier
        Box(
            Modifier.alpha(if (dragging) 0f else 1f).then(slide)
                .heightIn(min = 48.dp).padding(vertical = 6.dp)
                .then(trigger).chatGlass(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            AgentPickerLabel(pending ?: current, canSwitch, Modifier.chatAnchorContent(anchor.takeIf { canSwitch }))
        }
        if (dragging) {
            Row(Modifier.fillMaxWidth().chatGlass(CircleShape).height(46.dp)) {
                choices.forEachIndexed { index, choice ->
                    val over = hover == index
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .background(if (over) MaterialTheme.colorScheme.primary.copy(alpha = .21f) else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { choice.logo(if (over) 25 else 20) }
                }
            }
        }
    }
    // Center the menu on the pill as in Mangi-11/Eta 0fbbd4b, AgentModelPicker.kt.
    // The host owns scrolling, keyboard clearance and the reverse animation.
    if (canSwitch) ChatDropdownMenu(
        anchor = anchor,
        expanded = open,
        onDismissRequest = { open = false },
        horizontalAlignment = Alignment.CenterHorizontally,
        maxWidth = 316.dp,
        maxHeight = 560.dp,
        visual = { AgentPickerLabel(pending ?: current, canSwitch) }
    ) {
        val entry = LocalMenuEntry.current
        // One column lets the glass popup measure all agents and optional shortcuts.
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            choices.forEachIndexed { index, choice ->
                if (index == agents.size && index > 0) ChatMenuDivider()
                AgentPickerOption(choice, checked = pending?.let { it.id == choice.id } ?: choice.active) {
                    if (open && (entry == null || (entry.shown && !entry.accepted))) {
                        entry?.accepted = true
                        pendingId = choice.id
                        open = false
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                }
            }
            if (!LocalTalkBackOn.current) {
                Text(
                    L.chat.screen.slideToChoose, fontSize = 11.5.sp, lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
internal fun CompactAgentPickerSample(agent: AgentKind) {
    val sample = AgentChoice(agent.name, agent.label(), agent.pickerDescription(), agent.accent(), true, { AgentLogo(agent, Modifier.size(it.dp)) }, pick = {})
    Box(Modifier.heightIn(min = 48.dp).padding(vertical = 6.dp).chatGlass(CircleShape),
        contentAlignment = Alignment.Center) {
        AgentPickerLabel(sample, canSwitch = true)
    }
}

@Composable
private fun AgentPickerLabel(current: AgentChoice, canSwitch: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .animateContentSize(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f))
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        current.logo(19)
        Text(
            current.name, Modifier.weight(1f, fill = false), fontSize = 13.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface
        )
        if (canSwitch) Icon(
            Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AgentPickerOption(choice: AgentChoice, checked: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(choice.active) { if (choice.active) requester.bringIntoView() }
    val containerColor by animateColorAsState(
        targetValue = if (checked) choice.accent.copy(alpha = 0.13f) else colors.surfaceContainerHigh.copy(alpha = 0.55f),
        animationSpec = tween(180),
        label = "agent_opt_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) choice.accent.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.45f),
        animationSpec = tween(180),
        label = "agent_opt_border"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = containerColor,
        border = BorderStroke(
            width = if (checked) 1.2.dp else 0.75.dp,
            color = borderColor
        ),
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(requester)
            .semantics { selected = checked }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                    .background(choice.accent.copy(alpha = 0.11f)),
                contentAlignment = Alignment.Center
            ) {
                choice.logo(22)
                choice.dot?.let { dot ->
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(2.dp).size(7.dp)
                            .clip(CircleShape).background(dot)
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            choice.name,
                            fontSize = 13.5.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (!choice.status.isNullOrBlank()) {
                            Text(
                                choice.status,
                                fontSize = 10.5.sp,
                                lineHeight = 13.sp,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (checked) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            null,
                            Modifier.size(15.dp),
                            tint = choice.accent
                        )
                    }
                }
                if (choice.description.isNotBlank()) {
                    Text(
                        choice.description,
                        fontSize = 11.sp,
                        lineHeight = 14.5.sp,
                        color = colors.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
