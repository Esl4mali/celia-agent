package ai.celiaag.ui.settings

import ai.celiaag.data.skills.GitHubDiscover
import ai.celiaag.domain.model.AgentKind
import ai.celiaag.i18n.L
import ai.celiaag.ui.claude.ClaudeSettingsPage
import ai.celiaag.ui.codex.CodexSettingsPage
import ai.celiaag.ui.components.RefreshIconButton
import ai.celiaag.ui.settings.components.SettingsActions
import ai.celiaag.ui.settings.components.SettingsCardRow
import ai.celiaag.ui.settings.components.SettingsGap
import ai.celiaag.ui.settings.components.SettingsList
import ai.celiaag.ui.settings.navigation.SettingsNavigation
import ai.celiaag.ui.settings.navigation.SettingsRoute
import ai.celiaag.ui.settings.search.searchableSetting
import android.content.Context
import android.content.Intent
import android.icu.text.CompactDecimalFormat
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

/** A repository picked in Discover, waiting for the agent's own Plugins page to open with it filled in. */
internal object RepoHandoff {
    private var waiting: Pair<AgentKind, String>? = null

    fun offer(agent: AgentKind, repo: String) { waiting = agent to repo }

    fun take(agent: AgentKind): String? = waiting?.takeIf { it.first == agent }?.second?.also { waiting = null }
}

private val GitHubDiscover.Kind.label: String get() = when (this) {
    GitHubDiscover.Kind.SKILLS -> L.common.skills
    GitHubDiscover.Kind.MCP -> L.common.mcpServers
    GitHubDiscover.Kind.PLUGINS -> L.common.plugins
}

private val GitHubDiscover.Order.label: String get() = when (this) {
    GitHubDiscover.Order.TRENDING -> L.settings.discover.trending
    GitHubDiscover.Order.POPULAR -> L.settings.discover.popular
    GitHubDiscover.Order.UPDATED -> L.settings.discover.updated
}

private val AgentKind.discoverName: String get() = when (this) {
    AgentKind.CLAUDE -> L.common.claudeCode
    AgentKind.CODEX -> L.common.codex
    AgentKind.AGY -> L.common.antigravity
    AgentKind.OPENCODE -> SettingsSection.OPENCODE.title
    AgentKind.DSH -> L.common.deepseekHarness
    AgentKind.LOCAL -> L.common.onDevice
}

private fun ago(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

private fun stars(count: Int): String =
    CompactDecimalFormat.getInstance(Locale.getDefault(), CompactDecimalFormat.CompactStyle.SHORT).format(count.toLong())

private fun openPage(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.makeText(context, L.settings.connections.urlError, Toast.LENGTH_LONG).show() }
}

/** Add-ons for coding agents that are trending on GitHub now, each added to the agent the user picks. */
@Composable
internal fun DiscoverScreen(enabledAgents: StateFlow<Set<AgentKind>>, nav: SettingsNavigation) {
    val context = LocalContext.current
    val enabled by enabledAgents.collectAsState()
    val agents = AgentKind.entries.filter { it in enabled && it != AgentKind.LOCAL }
    var kind by rememberSaveable { mutableStateOf(GitHubDiscover.Kind.SKILLS) }
    var order by rememberSaveable { mutableStateOf(GitHubDiscover.Order.TRENDING) }
    var typed by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf("") }
    var refreshes by remember { mutableIntStateOf(0) }
    var handledRefresh by remember { mutableIntStateOf(0) }
    var listing by remember { mutableStateOf<GitHubDiscover.Listing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    // what was picked, and for which agent
    var skills by remember { mutableStateOf<Pair<AgentKind, String>?>(null) }
    var agyPlugin by remember { mutableStateOf<String?>(null) }
    var setup by remember { mutableStateOf<Triple<AgentKind, String, RepoSetupKind>?>(null) }

    if (LocalSettingsReady.current) LaunchedEffect(kind, order, searched, refreshes) {
        loading = true
        error = null
        listing = null
        try {
            listing = GitHubDiscover.load(context.applicationContext, kind, order, searched, force = refreshes != handledRefresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e is GitHubDiscover.RateLimited) L.settings.discover.limited else L.settings.discover.offline
        }
        handledRefresh = refreshes
        loading = false
    }

    fun add(agent: AgentKind, repo: String) {
        when (kind) {
            GitHubDiscover.Kind.SKILLS -> skills = agent to repo
            GitHubDiscover.Kind.MCP -> setup = Triple(agent, repo, RepoSetupKind.ALL)
            GitHubDiscover.Kind.PLUGINS -> when (agent) {
                AgentKind.CLAUDE -> { RepoHandoff.offer(agent, repo); nav.open(SettingsRoute.Claude(ClaudeSettingsPage.PLUGINS)) }
                AgentKind.CODEX -> { RepoHandoff.offer(agent, repo); nav.open(SettingsRoute.Codex(CodexSettingsPage.PLUGINS)) }
                AgentKind.AGY -> agyPlugin = repo
                else -> setup = Triple(agent, repo, RepoSetupKind.PLUGINS)
            }
        }
    }

    val repos = listing?.repos.orEmpty()
    SettingsList {
        item("find") {
            SettingsCardRow {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            typed, { typed = it; if (it.isBlank()) searched = "" }, singleLine = true,
                            placeholder = { Text(L.settings.discover.searchGithub) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { searched = typed.trim() }),
                            modifier = Modifier.weight(1f).searchableSetting(SettingsSection.DISCOVER, L.settings.discover.searchGithub,
                                keywords = "github trending popular skills mcp plugins repositories")
                        )
                        RefreshIconButton(loading) { refreshes++ }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GitHubDiscover.Kind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GitHubDiscover.Order.entries.forEach { o -> FilterChip(order == o, { order = o }, { Text(o.label) }) }
                    }
                    Text(L.settings.discover.trust, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (agents.isEmpty()) Text(L.settings.discover.noAgent, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    listing?.takeIf { it.stale }?.let {
                        Text(L.settings.discover.saved(ago(it.at)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        TextButton({ refreshes++ }) { Text(L.common.tryAgain) }
                    }
                    if (listing != null && repos.isEmpty()) Text(L.settings.discover.nothing, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(SettingsGap))
        }
        itemsIndexed(repos, key = { _, repo -> repo.name }, contentType = { _, _ -> "repo" }) { index, repo ->
            SettingsCardRow(index, repos.size) {
                DiscoverRow(repo, agents, onOpen = { openPage(context, repo.url) }) { add(it, repo.name) }
            }
        }
    }

    if (!LocalSettingsPresented.current) return
    skills?.let { (agent, repo) -> AgentSkillsDialog(agent, agent.discoverName, repo) { skills = null } }
    agyPlugin?.let { repo ->
        AgyGitHubPluginDialog(MaterialTheme.colorScheme.primary, onInstalled = {}, initial = repo) { agyPlugin = null }
    }
    setup?.let { (agent, repo, what) -> SetupWithAiDialog(repo, agent, null, what) { setup = null } }
}

@Composable
private fun DiscoverRow(repo: GitHubDiscover.Repo, agents: List<AgentKind>, onOpen: () -> Unit, onAdd: (AgentKind) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(repo.name.substringAfter('/'), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(
                repo.name.substringBefore('/'), "★ " + stars(repo.stars),
                repo.pushedAt.takeIf { it > 0 }?.let { L.settings.discover.updatedAt(ago(it)) },
                repo.license.ifBlank { null }
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (repo.description.isNotBlank()) Text(repo.description, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        SettingsActions(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.End)) {
            TextButton(onOpen) { Text(L.settings.gitHub.openOnGithub) }
            Box {
                Button(enabled = agents.isNotEmpty(), onClick = { agents.singleOrNull()?.let(onAdd) ?: run { choosing = true } }) { Text(L.common.add) }
                DropdownMenu(choosing, { choosing = false }) {
                    Text(L.settings.discover.addTo, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    agents.forEach { agent -> DropdownMenuItem({ Text(agent.discoverName) }, { choosing = false; onAdd(agent) }) }
                }
            }
        }
    }
}
