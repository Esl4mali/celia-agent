package ai.celiaag.data.skills

import ai.celiaag.data.skills.GitHubDiscover.Kind
import ai.celiaag.data.skills.GitHubDiscover.Order
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubDiscoverTest {
    private val today = LocalDate.of(2027, 1, 1)

    @Test fun trendingAsksForNewRepositoriesOfEachTopic() {
        val queries = GitHubDiscover.queries(Kind.SKILLS, Order.TRENDING, "", today)
        assertEquals(listOf(
            "topic:agent-skills created:>2026-11-02 stars:>=100 archived:false",
            "topic:claude-skills created:>2026-11-02 stars:>=100 archived:false"), queries.map { it.q })
        assertTrue(queries.all { it.sort == "stars" })
    }

    @Test fun popularAddsTheKnownCollections() {
        val last = GitHubDiscover.queries(Kind.MCP, Order.POPULAR, "", today).last()
        assertEquals("repo:upstash/context7 repo:ChromeDevTools/chrome-devtools-mcp", last.q)
    }

    @Test fun typedTextCannotChangeTheSearch() {
        assertEquals("video stars 1 user x", GitHubDiscover.words("  \"video\" stars:>1  user:x "))
        val query = GitHubDiscover.queries(Kind.PLUGINS, Order.UPDATED, "فيديو", today).first()
        assertEquals("فيديو topic:claude-code-plugin stars:>=20 archived:false", query.q)
        assertEquals("updated", query.sort)
    }

    @Test fun readsAnAnswerWithMissingParts() {
        val repos = GitHubDiscover.parse("""{"total_count":2,"items":[
            {"full_name":"a/one","description":null,"stargazers_count":5,"pushed_at":"1970-01-01T00:00:01Z","license":null},
            {"full_name":"b/two","description":" Two ","stargazers_count":9,"pushed_at":"1970-01-01T00:00:00Z","license":{"spdx_id":"MIT"},"fork":false}]}""")
        assertEquals(GitHubDiscover.Repo("a/one", "", 5, 1000, ""), repos[0])
        assertEquals(GitHubDiscover.Repo("b/two", "Two", 9, 0, "MIT"), repos[1])
        assertEquals(listOf("b/two", "a/one"), GitHubDiscover.merge(listOf(repos, repos), Order.TRENDING).map { it.name })
        assertEquals(listOf("a/one", "b/two"), GitHubDiscover.merge(listOf(repos), Order.UPDATED).map { it.name })
    }
}
