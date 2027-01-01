package ai.celiaag.ui.teams

import ai.celiaag.data.teams.Member
import ai.celiaag.data.teams.TeamCore
import ai.celiaag.data.teams.TeamSession
import ai.celiaag.i18n.L
import ai.celiaag.theme.ChatType
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

/** The user's agents (Teams members) in the sidebar, each with its own chats under it. */
@Composable
internal fun AgentsDrawerSection(currentChatId: String?, actions: AgentsDrawerActions) {
    val members by TeamCore.members.collectAsState()
    val version by TeamCore.version.collectAsState()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L.teams.drawer.myAgents, Modifier.weight(1f).semantics { heading() },
                style = ChatType.section, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions.newGroup?.let { HeaderButton(Icons.Outlined.Groups, L.teams.drawer.newGroupChat, it) }
            HeaderButton(Icons.Filled.Add, L.teams.drawer.newAgent, actions.newAgent)
        }
        if (members.isEmpty()) Text(
            L.teams.drawer.firstAgent, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = actions.newAgent)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )
        members.forEach { m ->
            val expanded = open == m.id
            AgentRow(m, version, expanded) { open = if (expanded) null else m.id }
            if (expanded) AgentChats(m, version, currentChatId, actions)
        }
    }
}

@Composable
private fun HeaderButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, label, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun AgentRow(m: Member, version: Long, expanded: Boolean, onClick: () -> Unit) {
    val working = remember(m.id, version) { TeamCore.isWorking(m.id) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MemberFace(m, 32.dp, faceStateOf(m.id, m.paused, working, healthOk = true))
        Column(Modifier.weight(1f)) {
            Text(m.name, style = ChatType.history, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (m.role.isNotBlank()) Text(m.role, style = ChatType.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AgentChats(m: Member, version: Long, currentChatId: String?, actions: AgentsDrawerActions) {
    val chats by produceState<List<TeamSession>>(emptyList(), m.id, version) {
        value = withContext(Dispatchers.IO) { if (TeamCore.attached) TeamCore.dmTopics(m.id) else emptyList() }
    }
    Column(Modifier.fillMaxWidth().padding(start = 30.dp, bottom = 4.dp)) {
        ChildRow(L.teams.screen.newChat, Icons.Filled.Add) { actions.newChat(m) }
        chats.take(SHOWN_CHATS).forEach { s ->
            ChildRow(topicTitle(s), selected = s.nativeChatId == currentChatId) { actions.openChat(s) }
        }
        ChildRow(if (chats.size > SHOWN_CHATS) L.teams.drawer.allAgentChats else L.teams.drawer.agentPage, Icons.Outlined.Person) { actions.openAgent(m) }
    }
}

@Composable
private fun ChildRow(text: String, icon: ImageVector? = null, selected: Boolean = false, onClick: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = quiet)
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (icon != null) quiet else MaterialTheme.colorScheme.onSurface)
    }
}

/** In a member's own chat: the colleagues whose names start with the "@…" being typed. */
@Composable
internal fun ColleagueSuggestions(chatId: String?, query: String, onPick: (String) -> Unit) {
    val members by TeamCore.members.collectAsState()
    val version by TeamCore.version.collectAsState()
    val pending by TeamCore.pending.collectAsState()
    val owner = remember(chatId, version, pending) { TeamCore.memberOfChat(chatId) } ?: return
    val shown = members.filter { it.id != owner.id && it.name.startsWith(query, ignoreCase = true) }
    if (shown.isEmpty()) return
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(shown, key = { it.id }) { m ->
            Surface(
                onClick = { onPick(m.name) }, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Row(Modifier.padding(start = 5.dp, end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MemberFace(m, 20.dp)
                    Text("@${m.name}", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
