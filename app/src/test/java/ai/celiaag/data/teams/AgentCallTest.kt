package ai.celiaag.data.teams

import ai.celiaag.data.teams.chats.ChatRouter
import ai.celiaag.data.teams.chats.DmCall
import ai.celiaag.data.teams.run.Persona
import ai.celiaag.domain.model.ChatMessage
import ai.celiaag.domain.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCallTest {
    private fun m(name: String) = Member(id = "m_$name", name = name, agent = "CLAUDE")
    private val designer = m("مصمم")
    private val coder = m("Coder")
    private val roster = listOf(designer, coder)

    @Test fun fullNamesCallInOrder() {
        assertEquals(listOf(coder.id, designer.id), ChatRouter.called("@coder ثم @مصمم، راجعوا الصفحة", roster))
        assertEquals(listOf(coder.id), ChatRouter.called("ask @Coder. and @Coder again", roster))
    }

    @Test fun filesMailAndPartialNamesCallNobody() {
        for (text in listOf("@Coder/app.kt", "@Coder.kt", "@src/Coder", "me@Coder", "@Cod", "@Coders", "@Coder-old", "no one"))
            assertEquals(text, emptyList<String>(), ChatRouter.called(text, roster))
    }

    @Test fun theChatSoFarBecomesTranscriptLines() {
        val said = DmCall.spoken("c", designer.id, listOf(
            ChatMessage(conversationId = "x", role = MessageRole.USER, content = "Design a header"),
            ChatMessage(conversationId = "x", role = MessageRole.ASSISTANT, content = "Looking.\n<!-- tool_call:1 -->\nHeader is ready."),
            ChatMessage(conversationId = "x", role = MessageRole.ASSISTANT, content = "")
        ))
        assertEquals(listOf("user" to "Design a header", designer.id to "Header is ready."), said.map { it.speaker to it.text })
        val more = said + ChatLine(chatId = "c", speaker = "user", text = "Make it green")
        assertEquals(listOf("Make it green"), DmCall.fresh(more, said).map { it.text })
    }

    private fun persona(m: Member) = Persona.build(Persona.Input(member = m, soul = "", self = "", people = "", memory = "", you = "",
        teams = emptyList(), teamNotes = emptyMap(), roster = listOf(m), hasTools = true))

    @Test fun chosenSkillsReachThePersona() {
        val text = persona(coder.copy(skills = listOf(MemberSkill("tdd", "/home/.claude/skills/tdd/"))))
        assertTrue(text.contains("- tdd (/home/.claude/skills/tdd/SKILL.md)"))
        assertFalse(persona(coder).contains("Your skills"))
    }

    @Test fun membersSavedBeforeSkillsStillLoad() {
        val old = TeamJson.decodeFromString(Member.serializer(), """{"id":"m_1","name":"Raj","agent":"CLAUDE"}""")
        assertEquals(emptyList<MemberSkill>(), old.skills)
    }
}
