package ai.celiaag.domain.chat

import ai.celiaag.data.files.AttachedFiles
import ai.celiaag.data.files.FileKinds
import ai.celiaag.data.media.InlineMediaStore
import ai.celiaag.data.remote.services.AgyModelService
import ai.celiaag.domain.model.ChatAttachment

/** Bind trajectory processing to the current bridge and the app's live model registry. */
class TrajectoryEngine(toolPreviews: Boolean = false) : TrajectoryProcessor(toolPreviews, InlineMediaStore) {
    override fun resolveCloudModel(name: String) = AgyModelService.modelEnumForCloudName(name)
    override fun formatSize(bytes: Long) = FileKinds.formatSize(bytes)
    override fun attachedFiles(text: String, idPrefix: String) = extractAttachedFiles(text, idPrefix)
    override fun visiblePrompt(text: String) = ai.celiaag.data.agent.PromptText.cleanTitle(text).trim()
}

internal fun extractAttachedFiles(text: String, idPrefix: String): List<ChatAttachment> =
    AttachedFiles.extract(text, idPrefix).second
