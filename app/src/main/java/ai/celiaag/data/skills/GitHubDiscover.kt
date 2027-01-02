package ai.celiaag.data.skills

import android.content.Context
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * What is trending on GitHub among add-ons for coding agents, asked from GitHub's public search each time (no account,
 * no token), so the lists follow the world instead of this app's releases. The last answer is kept for an hour and
 * shown when GitHub can't be reached.
 */
object GitHubDiscover {
    enum class Kind(internal val topics: List<String>, internal val known: List<String>) {
        SKILLS(listOf("agent-skills", "claude-skills"), listOf(
            "anthropics/skills", "vercel-labs/skills", "obra/superpowers", "mattpocock/skills",
            "tt-a1i/archify", "nextlevelbuilder/ui-ux-pro-max-skill", "pbakaus/impeccable",
            "addyosmani/agent-skills", "coreyhaines31/marketingskills", "K-Dense-AI/scientific-agent-skills")),
        MCP(listOf("mcp-server", "mcp-servers"), listOf("upstash/context7", "ChromeDevTools/chrome-devtools-mcp")),
        PLUGINS(listOf("claude-code-plugin", "claude-code-plugins"), listOf("anthropics/claude-plugins-official", "wshobson/agents"))
    }

    enum class Order { TRENDING, POPULAR, UPDATED }

    @Serializable
    data class Repo(val name: String, val description: String, val stars: Int, val pushedAt: Long, val license: String) {
        val url: String get() = "https://github.com/$name"
    }

    /** [stale]: GitHub didn't answer, so this is the list saved at [at]. */
    data class Listing(val repos: List<Repo>, val at: Long, val stale: Boolean = false)

    class RateLimited : IOException("GitHub rate limit")

    internal data class Query(val q: String, val sort: String)

    @Serializable
    private data class Saved(val at: Long, val repos: List<Repo>)

    @Serializable
    private data class License(@SerialName("spdx_id") val id: String? = null)

    @Serializable
    private data class Item(
        @SerialName("full_name") val name: String,
        val description: String? = null,
        @SerialName("stargazers_count") val stars: Int = 0,
        @SerialName("pushed_at") val pushed: String? = null,
        val license: License? = null
    )

    @Serializable
    private data class Answer(val items: List<Item> = emptyList())

    private const val FRESH_MS = 60 * 60 * 1000L
    private const val TRENDING_DAYS = 60L
    private const val ACTIVE_DAYS = 90L
    private const val SHOWN = 60
    private val json = Json { ignoreUnknownKeys = true }
    private val memory = ConcurrentHashMap<String, Listing>()
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    /** What the user typed as plain words: no search qualifiers, no quotes. */
    internal fun words(text: String): String =
        text.replace(Regex("[^\\p{L}\\p{N} ._/-]"), " ").trim().replace(Regex("\\s+"), " ").take(60)

    /** A star minimum keeps out throwaway and spam repositories; GitHub can't "or" topics, so each is its own query. */
    internal fun queries(kind: Kind, order: Order, text: String, today: LocalDate): List<Query> {
        val words = words(text)
        val sort = if (order == Order.UPDATED) "updated" else "stars"
        val limits = when {
            words.isNotEmpty() -> "stars:>=20"
            order == Order.TRENDING -> "created:>${today.minusDays(TRENDING_DAYS)} stars:>=100"
            order == Order.POPULAR -> "pushed:>${today.minusDays(ACTIVE_DAYS)} stars:>=500"
            else -> "stars:>=200"
        }
        val byTopic = kind.topics.map { Query(listOf(words, "topic:$it", limits, "archived:false").filter(String::isNotEmpty).joinToString(" "), sort) }
        // well-known collections that don't carry the topic
        val known = if (order == Order.POPULAR && words.isEmpty()) listOf(Query(kind.known.joinToString(" ") { "repo:$it" }, sort)) else emptyList()
        return byTopic + known
    }

    internal fun parse(body: String): List<Repo> = json.decodeFromString<Answer>(body).items.map {
        Repo(it.name, it.description.orEmpty().trim(), it.stars,
            it.pushed?.let { p -> runCatching { Instant.parse(p).toEpochMilli() }.getOrNull() } ?: 0L,
            it.license?.id?.takeIf { id -> id != "NOASSERTION" }.orEmpty())
    }

    internal fun merge(answers: List<List<Repo>>, order: Order): List<Repo> {
        val all = answers.flatten().distinctBy { it.name.lowercase() }
        return (if (order == Order.UPDATED) all.sortedByDescending { it.pushedAt } else all.sortedByDescending { it.stars }).take(SHOWN)
    }

    suspend fun load(context: Context, kind: Kind, order: Order, text: String, force: Boolean): Listing = withContext(Dispatchers.IO) {
        val words = words(text).lowercase()
        val key = "${kind.name}-${order.name}-$words"
        // searches stay in memory only; the plain lists are also kept on disk for offline use
        val file = if (words.isEmpty()) File(context.cacheDir, "discover/${kind.name}-${order.name}.json") else null
        val last = memory[key] ?: file?.takeIf { it.isFile }?.let { f ->
            runCatching { json.decodeFromString<Saved>(f.readText()) }.getOrNull()?.let { Listing(it.repos, it.at) }
        }
        val now = System.currentTimeMillis()
        if (!force && last != null && now - last.at in 0 until FRESH_MS) return@withContext last

        var failure: Throwable? = null
        val answers = queries(kind, order, text, LocalDate.now(ZoneOffset.UTC)).mapNotNull { query ->
            ensureActive()
            runCatching { parse(fetch(query)) }.onFailure { failure = it }.getOrNull()
        }
        ensureActive()
        if (answers.isEmpty()) return@withContext last?.copy(stale = true) ?: throw (failure ?: IOException("No answer"))
        val listing = Listing(merge(answers, order), now)
        // a partial answer is shown, but not kept as if it were the whole list
        if (failure == null) {
            memory[key] = listing
            file?.let { f -> runCatching { f.parentFile?.mkdirs(); f.writeText(json.encodeToString(Saved.serializer(), Saved(now, listing.repos))) } }
        }
        listing
    }

    private fun fetch(query: Query): String {
        val url = "https://api.github.com/search/repositories".toHttpUrl().newBuilder()
            .addQueryParameter("q", query.q).addQueryParameter("sort", query.sort)
            .addQueryParameter("order", "desc").addQueryParameter("per_page", "40").build()
        return client.newCall(Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
            if (r.code == 403 || r.code == 429) throw RateLimited()
            if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
            r.body?.string() ?: throw IOException("Empty answer")
        }
    }
}
