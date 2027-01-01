package ai.celiaag.ui.teams

import ai.celiaag.data.skills.AgentSkillDto
import ai.celiaag.data.skills.AgentSkillsClient
import ai.celiaag.data.teams.MemberSkill
import ai.celiaag.data.teams.health.MemberHealth
import ai.celiaag.domain.model.AgentKind
import ai.celiaag.i18n.L
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The skills a member reaches for first: the chosen ones as chips, and a picker of what [agent] has installed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemberSkillsField(agent: AgentKind, chosen: List<MemberSkill>, onChange: (List<MemberSkill>) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Text(L.teams.memberEditor.skillsHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chosen.forEach { s ->
            InputChip(selected = true, onClick = { onChange(chosen - s) }, label = { Text(s.name) },
                trailingIcon = { Icon(Icons.Default.Close, L.teams.memberEditor.removeSkill(s.name), Modifier.size(16.dp)) })
        }
        TextButton(onClick = { picking = true }) { Text(L.teams.memberEditor.chooseSkills) }
    }
    if (picking) SkillsDialog(agent, chosen, onChange) { picking = false }
}

@Composable
private fun SkillsDialog(agent: AgentKind, chosen: List<MemberSkill>, onChange: (List<MemberSkill>) -> Unit, onDismiss: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Result<List<AgentSkillDto>>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(agent, attempt) {
        result = null
        result = AgentSkillsClient.list(agent).map { r -> r.skills.filter { it.kind == "skill" && it.enabled } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(L.common.done) } },
        title = { Text(L.teams.memberEditor.chooseSkills) },
        text = {
            val skills = result?.getOrNull()
            when {
                result == null -> Text(L.common.loading)
                skills == null -> Column {
                    Text(result?.exceptionOrNull()?.message ?: L.settings.agentSkills.couldNotListTheSkills)
                    TextButton(onClick = { attempt++ }) { Text(L.common.retry) }
                }
                skills.isEmpty() -> Text(L.teams.memberEditor.noSkillsInstalled(MemberHealth.agentName(agent)))
                else -> Column {
                    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(L.teams.memberEditor.searchSkills) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    val q = query.trim()
                    LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                        items(skills.filter { q.isEmpty() || it.name.contains(q, true) || it.description.contains(q, true) }, key = { it.id }) { s ->
                            val on = chosen.any { it.path == s.path }
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox) { add ->
                                    onChange(if (add) chosen + MemberSkill(s.name, s.path) else chosen.filter { it.path != s.path })
                                },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Checkbox(checked = on, onCheckedChange = null)
                                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                    Text(s.name, style = MaterialTheme.typography.bodyLarge)
                                    if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}
