package ai.celiaag.data.teams.chats

import ai.celiaag.data.remote.HostFileUri
import ai.celiaag.data.remote.PromptExpansion
import ai.celiaag.data.teams.ChatKind
import ai.celiaag.data.teams.ChatLine
import ai.celiaag.data.teams.Place
import ai.celiaag.data.teams.TeamChat
import ai.celiaag.data.teams.TeamCore
import ai.celiaag.data.teams.run.FinalText
import ai.celiaag.domain.model.ChatMessage
import ai.celiaag.domain.model.Conversation
import ai.celiaag.domain.model.MessageRole
import ai.celiaag.i18n.L
import ai.celiaag.ui.chat.forConversation
import ai.celiaag.ui.components.AppToastHelper
import ai.celiaag.ui.teams.TeamsNav

/**
 * "@Colleague …" written in a member's one-to-one chat. That chat belongs to one agent process, which can't speak for
 * another member, so it goes on as a group: same title, the words said so far, and everyone named answers there.
 */
internal object DmCall {
    private const val MAX_LINES = 60
    private val c get() = TeamCore

    /** True when [text] named a colleague and was posted in the group (now on screen). */
    fun call(conv: Conversation, text: String): Boolean {
        val owner = c.memberOfChat(conv.id) ?: return false
        if (c.db.sessionByNative(conv.id)?.let { it.place != Place.DM || it.archived } == true) return false
        val called = ChatRouter.called(text, c.members.value) - owner.id
        if (called.isEmpty()) return false
        // a chat that never started has no session: its own id names the group
        val session = c.sessionIdOfNative(conv.id)
        val id = "c_dm_" + (session ?: conv.id)
        val old = c.chat(id)
        val said = if (session == null) emptyList() else spoken(id, owner.id, c.vm.messages.value.forConversation(conv.id))
        val title = conv.title.takeIf { it.isNotBlank() && it != "New Chat" && !it.startsWith("◆") }
            ?: (listOf(owner.id) + called).mapNotNull { c.member(it)?.name }.joinToString(", ")
        c.db.putChat(old?.copy(memberIds = (old.memberIds + called).distinct())
            ?: TeamChat(id = id, kind = ChatKind.GROUP, title = title, memberIds = listOf(owner.id) + called, hostId = owner.id))
        fresh(said, if (old == null) emptyList() else c.lines(id, 500)).forEach { c.db.addLine(it) }
        val folder = conv.workspaceUri.takeIf { it.isNotBlank() }?.let { HostFileUri.toPath(it) }.orEmpty()
        if (old == null && folder.isNotBlank()) c.db.addLine(ChatLine(chatId = id, speaker = "core", text = L.teams.teamChat.projectFolder(folder)))
        if (session == null) c.unlinkEmptyChat(conv.id)
        ChatEngine.postUser(id, text)
        TeamsNav.openChatInMain(id)
        AppToastHelper.showToast(L.teams.teamChat.joinedGroup(called.mapNotNull { c.member(it)?.name }.joinToString(", ")))
        return true
    }

    /** The one-to-one chat as transcript lines: final words only, nothing hidden. */
    fun spoken(chatId: String, ownerId: String, messages: List<ChatMessage>): List<ChatLine> = messages.mapNotNull { m ->
        val words = when (m.role) {
            MessageRole.USER -> PromptExpansion.collapse(m.content).trim()
            MessageRole.ASSISTANT -> FinalText.ofRaw(m.content).text.trim()
            else -> ""
        }
        if (words.isEmpty()) null
        else ChatLine(chatId = chatId, speaker = if (m.role == MessageRole.USER) "user" else ownerId, text = words, createdAt = m.createdAt)
    }.takeLast(MAX_LINES)

    /** What was said one to one since the group was last called from there. */
    fun fresh(said: List<ChatLine>, have: List<ChatLine>): List<ChatLine> {
        val known = have.mapTo(HashSet()) { it.speaker to it.text }
        return said.filter { (it.speaker to it.text) !in known }
    }
}
