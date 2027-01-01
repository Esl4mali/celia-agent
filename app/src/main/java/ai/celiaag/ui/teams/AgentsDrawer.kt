package ai.celiaag.ui.teams

import ai.celiaag.data.teams.Member
import ai.celiaag.data.teams.TeamCore
import ai.celiaag.data.teams.TeamSession
import ai.celiaag.data.teams.chats.ChatRouter
import ai.celiaag.data.teams.health.MemberHealth
import ai.celiaag.i18n.L
import ai.celiaag.theme.AppColors
import ai.celiaag.ui.components.readableTint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the sidebar's agents section can do. */
internal class AgentsDrawerActions(
    val openChat: (TeamSession) -> Unit,
    val newChat: (Member) -> Unit,
    val openAgent: (Member) -> Unit,
    val newAgent: () -> Unit,
    /** A group of several agents; null with fewer than two. */
    val newGroup: (() -> Unit)?
)

private const val SHOWN_CHATS = 5

internal fun agentCardDescription(m: Member): String {
    val role = m.role.trim()
    val about = m.about.trim()
    return when {
        role.isNotEmpty() && about.isNotEmpty() && !about.startsWith(role, ignoreCase = true) -> "$role · $about"
        role.isNotEmpty() -> role
        about.isNotEmpty() -> about
        else -> MemberHealth.agentName(m.agentKind)
    }
}

internal fun filterMentionCandidates(
    members: List<Member>,
    ownerId: String?,
    query: String,
    alreadyMentioned: Set<String> = emptySet()
): List<Member> {
    val eligible = members.filter { it.id != ownerId && it.id !in alreadyMentioned }
    if (query.isBlank()) return eligible
    val matching = eligible.filter { it.name.contains(query, ignoreCase = true) }
    val (starts, contains) = matching.partition { it.name.startsWith(query, ignoreCase = true) }
    return starts + contains
}

/** The user's agents (Teams members) in the sidebar as a collapsible folder of cards, with the selected agent's chats below it. */
@Composable
internal fun AgentsDrawerSection(currentChatId: String?, actions: AgentsDrawerActions) {
    val members by TeamCore.members.collectAsState()
    val version by TeamCore.version.collectAsState()
    var sectionExpanded by rememberSaveable { mutableStateOf(true) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val activeOwnerId = remember(currentChatId, version) {
        if (TeamCore.attached) TeamCore.memberOfChat(currentChatId)?.id else null
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (sectionExpanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
        label = "agents_section_chevron"
    )
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .semantics {
                        heading()
                        stateDescription = if (sectionExpanded) L.components.a11y.expanded else L.components.a11y.collapsed
                    }
                    .clickable(role = Role.Button) { sectionExpanded = !sectionExpanded }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    L.teams.drawer.myAgents,
                    Modifier.weight(1f, fill = false),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (members.isNotEmpty()) {
                    Text(
                        members.size.toString(),
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp).rotate(chevronRotation),
                    tint = colors.onSurfaceVariant
                )
            }
            actions.newGroup?.let { HeaderButton(Icons.Outlined.Groups, L.teams.drawer.newGroupChat, TeamsAccent, it) }
            HeaderButton(Icons.Filled.Add, L.teams.drawer.newAgent, colors.primary, actions.newAgent)
        }
        AnimatedVisibility(
            visible = sectionExpanded,
            enter = fadeIn(tween(180)) + expandVertically(
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                expandFrom = Alignment.Top
            ),
            exit = fadeOut(tween(140)) + shrinkVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 460f),
                shrinkTowards = Alignment.Top
            )
        ) {
            if (members.isEmpty()) {
                Text(
                    L.teams.drawer.firstAgent,
                    fontSize = 11.5.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = actions.newAgent)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    members.forEach { m ->
                        val working = remember(m.id, version) { TeamCore.isWorking(m.id) }
                        val selected = open == m.id
                        Column(Modifier.fillMaxWidth()) {
                            AgentMemberCard(
                                m = m,
                                working = working,
                                hasActiveChat = activeOwnerId == m.id,
                                selected = selected
                            ) { open = if (selected) null else m.id }
                            AnimatedVisibility(
                                visible = selected,
                                enter = fadeIn(tween(180)) + expandVertically(
                                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                                    expandFrom = Alignment.Top
                                ),
                                exit = fadeOut(tween(140)) + shrinkVertically(
                                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 460f),
                                    shrinkTowards = Alignment.Top
                                )
                            ) {
                                AgentChatsPanel(m, version, currentChatId, actions)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderButton(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(icon, label, Modifier.size(18.dp), tint = tint)
    }
}

@Composable
private fun AgentMemberCard(
    m: Member,
    working: Boolean,
    hasActiveChat: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accentInk = readableTint(TeamsAccent, colors.surface)
    val description = remember(m.role, m.about, m.agent) { agentCardDescription(m) }
    val containerColor by animateColorAsState(
        targetValue = if (selected) TeamsAccent.copy(alpha = 0.13f) else colors.surfaceContainerHigh.copy(alpha = 0.55f),
        animationSpec = tween(180),
        label = "agent_card_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) TeamsAccent.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.45f),
        animationSpec = tween(180),
        label = "agent_card_border"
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
            .fillMaxWidth()
            .semantics { this.selected = selected }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                MemberFace(m, 36.dp, faceStateOf(m.id, m.paused, working, healthOk = true))
                val dotColor = when {
                    working -> AppColors.success
                    hasActiveChat -> TeamsAccent
                    else -> null
                }
                if (dotColor != null) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(8.dp)
                            .clip(CircleShape).background(dotColor)
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    m.name,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) accentInk else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (description.isNotBlank()) {
                    Text(
                        description,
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

@Composable
private fun AgentChatsPanel(m: Member, version: Long, currentChatId: String?, actions: AgentsDrawerActions) {
    val colors = MaterialTheme.colorScheme
    val accentInk = readableTint(TeamsAccent, colors.surface)
    val chats by produceState<List<TeamSession>>(emptyList(), m.id, version) {
        value = withContext(Dispatchers.IO) { if (TeamCore.attached) TeamCore.dmTopics(m.id) else emptyList() }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.surface.copy(alpha = .72f),
        border = BorderStroke(1.dp, TeamsAccent.copy(alpha = .28f))
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MemberFace(m, 20.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        m.name,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (m.role.isNotBlank()) {
                        Text(
                            m.role,
                            fontSize = 10.sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    onClick = { actions.newChat(m) },
                    shape = RoundedCornerShape(50),
                    color = TeamsAccent.copy(alpha = .14f)
                ) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(13.dp), tint = accentInk)
                        Text(L.teams.screen.newChat, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = accentInk)
                    }
                }
                IconButton(onClick = { actions.openAgent(m) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.Person, L.teams.drawer.agentPage, Modifier.size(15.dp), tint = colors.onSurfaceVariant)
                }
            }
            chats.take(SHOWN_CHATS).forEach { s ->
                val selected = s.nativeChatId == currentChatId
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (selected) TeamsAccent.copy(alpha = .14f) else Color.Transparent)
                        .clickable(role = Role.Button) { actions.openChat(s) }
                        .heightIn(min = 36.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        null,
                        Modifier.size(13.dp),
                        tint = if (selected) accentInk else colors.onSurfaceVariant
                    )
                    Text(
                        topicTitle(s),
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) accentInk else colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (chats.size > SHOWN_CHATS) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { actions.openAgent(m) }
                        .heightIn(min = 32.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        L.teams.drawer.allAgentChats,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = accentInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** In any chat (new, normal, or a member's DM): text-only "@Name" suggestions for agents not yet mentioned in the message. */
@Composable
internal fun ColleagueSuggestions(chatId: String?, query: String, otherInputText: String = "", onPick: (String) -> Unit) {
    if (!TeamCore.attached) return
    val members by TeamCore.members.collectAsState()
    val version by TeamCore.version.collectAsState()
    val pending by TeamCore.pending.collectAsState()
    val owner = remember(chatId, version, pending) { TeamCore.memberOfChat(chatId) }
    val alreadyMentioned = remember(otherInputText, members) {
        if (otherInputText.isBlank()) emptySet() else ChatRouter.called(otherInputText, members).toSet()
    }
    val shown = remember(members, owner?.id, query, alreadyMentioned) {
        filterMentionCandidates(members, owner?.id, query, alreadyMentioned)
    }
    if (shown.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val accentInk = readableTint(TeamsAccent, colors.surface)
    LazyRow(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(shown, key = { it.id }) { m ->
            Surface(
                onClick = { onPick(m.name) },
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceContainerHigh,
                border = BorderStroke(1.dp, TeamsAccent.copy(alpha = .35f))
            ) {
                Row(
                    Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("@${m.name}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accentInk)
                    if (m.role.isNotBlank()) {
                        Text(m.role, fontSize = 10.5.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
