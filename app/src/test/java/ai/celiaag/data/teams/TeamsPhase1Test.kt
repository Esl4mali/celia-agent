package ai.celiaag.data.teams

import ai.celiaag.data.remote.PromptExpansion
import ai.celiaag.data.teams.run.FreshChats
import ai.celiaag.data.teams.run.TurnNotes
import ai.celiaag.data.teams.store.TeamsDb
import ai.celiaag.domain.model.ChatMessage
import ai.celiaag.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamsPhase1Test {
    private val min = 60_000L

    @Test fun smartRulesNeedIdleAndSize() {
        val card = FreshCard()
        assertFalse("not idle long enough", FreshChats.shouldStartFresh(card, Place.DM, 59 * min, 100_000))
        assertFalse("too small", FreshChats.shouldStartFresh(card, Place.DM, 120 * min, 20_000))
        assertTrue(FreshChats.shouldStartFresh(card, Place.DM, 61 * min, 50_000))
        assertFalse("tasks are off by default", FreshChats.shouldStartFresh(card, Place.TASK, 600 * min, 500_000))
    }

    @Test fun extraRulesHardLimitAndModes() {
        val card = FreshCard(rules = listOf(FreshRule(60, 40_000), FreshRule(240, 0)), neverBelowTokens = 0, hardLimitTokens = 150_000)
        assertTrue("second rule: long idle, any size", FreshChats.shouldStartFresh(card, Place.DM, 300 * min, 1_000))
        assertTrue("hard limit, not idle", FreshChats.shouldStartFresh(card, Place.DM, 0, 160_000))
        assertFalse(FreshChats.shouldStartFresh(card.copy(mode = "continue"), Place.DM, 9_999 * min, 999_999))
        assertTrue(FreshChats.shouldStartFresh(card.copy(mode = "fresh"), Place.DM, 61 * min, 10))
        assertFalse(FreshChats.shouldStartFresh(card.copy(mode = "fresh"), Place.DM, 10 * min, 999_999))
        assertFalse("small sessions always continue", FreshChats.shouldStartFresh(FreshCard(neverBelowTokens = 8_000, rules = listOf(FreshRule(1, 0))), Place.DM, 99 * min, 7_000))
    }

    @Test fun cardsMemberThenModelThenAgent() {
        val agentCard = FreshCard(keepLines = 1)
        val modelCard = FreshCard(keepLines = 2)
        val own = FreshCard(keepLines = 3)
        val company = CompanySettings(fresh = mapOf("CLAUDE" to agentCard, "CLAUDE:opus" to modelCard))
        val m = Member(id = "m", name = "Raj", agent = "CLAUDE")
        assertEquals(2, FreshChats.cardFor(company, m, "opus").keepLines)
        assertEquals(1, FreshChats.cardFor(company, m, "haiku").keepLines)
        assertEquals(3, FreshChats.cardFor(company, m.copy(fresh = own), "opus").keepLines)
        assertEquals(10, FreshChats.cardFor(CompanySettings(), m, "x").keepLines)
    }

    @Test fun sinceLastHereFoldsOldLines() {
        val now = 1_800_000_000_000L
        val lines = (1..12).map { TeamsDb.LifeLine(it.toLong(), now - (12 - it) * min, "#product", "did thing $it", "s_other") }
        val text = TurnNotes.sinceLastHere(lines, now, maxLines = 8)!!
        assertTrue(text.contains("…and 4 earlier things"))
        assertTrue(text.contains("did thing 12"))
        assertFalse(text.contains("did thing 4\n"))
        assertNull(TurnNotes.sinceLastHere(emptyList(), now))
    }

    @Test fun transcriptAndLastLinesUseFinalWords() {
        val msgs = listOf(
            ChatMessage(conversationId = "c", role = MessageRole.USER, content = "Fix the login"),
            ChatMessage(conversationId = "c", role = MessageRole.ASSISTANT, content = "Looking.\n<!-- tool_call:1 -->\nDone: login fixed."),
            ChatMessage(conversationId = "c", role = MessageRole.USER, content = "Thanks")
        )
        val t = FreshChats.transcriptOf(msgs)
        assertTrue(t.contains("User: Fix the login"))
        assertTrue(t.contains("Member: Done: login fixed."))
        assertFalse(t.contains("tool_call"))
        assertEquals("User: Thanks", FreshChats.lastLines(msgs, 1))
        assertTrue(FreshChats.estimateTokens(msgs) > 0)
    }

    @Test fun retryPromptTextUsesTargetOrPrecedingUserPrompt() {
        val u1 = ChatMessage(id = "u1", conversationId = "c", role = MessageRole.USER, content = PromptExpansion.hidden("notes") + "First ask")
        val a1 = ChatMessage(id = "a1", conversationId = "c", role = MessageRole.ASSISTANT, content = "Reply 1")
        val u2 = ChatMessage(id = "u2", conversationId = "c", role = MessageRole.USER, content = PromptExpansion.hidden("notes") + "Second ask")
        val a2 = ChatMessage(id = "a2", conversationId = "c", role = MessageRole.ASSISTANT, content = "Reply 2")
        val msgs = listOf(u1, a1, u2, a2)

        assertEquals("First ask", retryPromptText(msgs, "u1"))
        assertEquals("First ask", retryPromptText(msgs, "a1"))
        assertEquals("Second ask", retryPromptText(msgs, "a2"))
        assertEquals("Second ask", retryPromptText(msgs, "missing"))
        assertEquals("retried message", retryPromptText(listOf(a1), "a1"))
    }

    @Test fun trackScreenTurnRecordsRetryWhenSeenAndSkipsWhenNeverStarted() = runTest {
        var clock = 0L
        var working = false
        var started = 0
        val endedSeen = mutableListOf<Boolean>()
        var completed = 0

        // 1. Retry sees work, then settles after 2s idle -> records start, end and completion
        var ticks = 0
        val seenRetry = trackScreenTurn(
            isWorking = {
                ticks++
                working = ticks in 2..3
                working
            },
            onStarted = { started++ },
            onEnded = { endedSeen += it },
            onComplete = { completed++ },
            recordOnlyIfSeen = true,
            now = { clock },
            sleep = { clock += it }
        )
        assertTrue(seenRetry)
        assertEquals(1, started)
        assertEquals(listOf(true), endedSeen)
        assertEquals(1, completed)

        // 2. Retry never starts within grace window -> skips callbacks
        clock = 0L
        started = 0
        endedSeen.clear()
        completed = 0
        val skippedRetry = trackScreenTurn(
            isWorking = { false },
            onStarted = { started++ },
            onEnded = { endedSeen += it },
            onComplete = { completed++ },
            recordOnlyIfSeen = true,
            now = { clock },
            sleep = { clock += it }
        )
        assertFalse(skippedRetry)
        assertEquals(0, started)
        assertEquals(listOf(false), endedSeen)
        assertEquals(0, completed)

        // 3. Regular send (recordOnlyIfSeen = false) still finishes and completes even if never seen working
        clock = 0L
        endedSeen.clear()
        completed = 0
        val regularSend = trackScreenTurn(
            isWorking = { false },
            onEnded = { endedSeen += it },
            onComplete = { completed++ },
            recordOnlyIfSeen = false,
            now = { clock },
            sleep = { clock += it }
        )
        assertTrue(regularSend)
        assertEquals(listOf(false), endedSeen)
        assertEquals(1, completed)
    }

    @Test fun compactCommandAndTeamNotesPlacementPreserveLeadingCommands() {
        assertTrue(isCompactCommand("/compact"))
        assertTrue(isCompactCommand("  /COMPACT focus on bugs"))
        assertFalse(isCompactCommand("/compacting"))
        assertFalse(isCompactCommand("run /compact"))

        assertEquals("/compact", placeTeamNotes("/compact", "dm note", HiddenPlacement.HOLD))

        val after = placeTeamNotes("/goal fix bug", "dm note", HiddenPlacement.AFTER)
        assertTrue(after.startsWith("/goal fix bug\n\n<celia-expansion"))
        assertTrue(after.endsWith("</celia-expansion>"))

        val front = placeTeamNotes("hello", "dm note", HiddenPlacement.FRONT)
        assertTrue(front.startsWith("<celia-expansion"))
        assertTrue(front.endsWith("hello"))
    }
}
