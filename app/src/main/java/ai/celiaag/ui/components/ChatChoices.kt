package ai.celiaag.ui.components

import ai.celiaag.i18n.L
import ai.celiaag.domain.model.AgentKind
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

internal class ComposerChoices(val model: ChatAnchor, val controls: ChatAnchor) {
    val prompts = ai.celiaag.ui.chat.PromptNav()
    var contextChip by mutableStateOf<ChatAnchor?>(null)
    var controlsOpen by mutableStateOf(false)
    /** The agent's own controls, drawn as icons beside the model name. */
    var quick by mutableStateOf<(@Composable AgentMenuScope.() -> Unit)?>(null)
    var controlsButton by mutableStateOf<ControlsButtonState?>(null)
}

internal val LocalComposerChoices = compositionLocalOf<ComposerChoices?> { null }

@Composable
internal fun ProvideComposerChoices(agent: AgentKind, content: @Composable () -> Unit) {
    val model = rememberChatAnchor(agent)
    val controls = rememberChatAnchor(agent)
    val choices = remember(model, controls) { ComposerChoices(model, controls) }
    CompositionLocalProvider(LocalComposerChoices provides choices, content = content)
}

@Composable
internal fun AttachButton(size: androidx.compose.ui.unit.Dp, openSheet: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = openSheet, modifier = Modifier.size(size)) {
        Icon(rememberSymbolPainter(MiuixIcons.Symbol.Add), L.components.chatInputBar.addAttachments, Modifier.size(20.dp),
            tint = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Keep shared code blocks outside chat silent. Only a successful clipboard write confirms. */
@Composable
internal fun rememberChatCopy(): (String, CharSequence) -> Boolean {
    val context = LocalContext.current
    val feedback = if (LocalChatOverlays.current != null) LocalHapticFeedback.current else null
    return remember(context, feedback) {
        { label, text ->
            ai.celiaag.data.clipboard.SafeClipboard.copy(context, label, text).also { copied ->
                if (copied) feedback?.performHapticFeedback(HapticFeedbackType.Confirm)
            }
        }
    }
}

@Composable
internal fun rememberChatConfirmation(): () -> Unit {
    val feedback = if (LocalChatOverlays.current != null) LocalHapticFeedback.current else null
    return { if (feedback != null) feedback.performHapticFeedback(HapticFeedbackType.Confirm) }
}
