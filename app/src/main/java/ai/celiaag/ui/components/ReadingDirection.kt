package ai.celiaag.ui.components

import ai.celiaag.theme.LocalChatType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/** The direction of the block being drawn; null when its lines differ and each one follows its own first letter. */
private val LocalReadingDirection = compositionLocalOf<TextDirection?> { null }

// Code, links' targets and addresses say nothing about the language of the sentence around them.
private val NotProse = Regex("`[^`]*`|\\]\\([^)]*\\)|https?://\\S+|<[^>]*>")
private val Word = Regex("\\p{L}[\\p{L}\\p{M}]*")

private fun Char.isRightToLeft() = when (Character.getDirectionality(this)) {
    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
    else -> false
}

/**
 * Whether [text] reads from right to left, or null without any word. An Arabic sentence that only begins with an
 * English name still does, and so does one that holds many English terms; an English one quoting a word does not.
 */
internal fun readsRightToLeft(text: String): Boolean? {
    var rtl = 0
    var ltr = 0
    var startsRtl = false
    for (word in Word.findAll(NotProse.replace(text, " "))) {
        val right = word.value.first().isRightToLeft()
        if (rtl + ltr == 0) startsRtl = right
        if (right) rtl++ else ltr++
    }
    if (rtl + ltr == 0) return null
    return rtl > 0 && rtl * (if (startsRtl) 4 else 2) >= ltr
}

/** The prose of a block whose sides and text follow its own language; null for blocks that keep the app's sides. */
private fun MarkdownBlock.prose(): String? = when (this) {
    is MarkdownBlock.Header -> text
    is MarkdownBlock.Bullet -> text
    is MarkdownBlock.Numbered -> text
    is MarkdownBlock.Task -> text
    is MarkdownBlock.Alert -> text
    is MarkdownBlock.Blockquote -> text
    is MarkdownBlock.Paragraph -> text
    is MarkdownBlock.Table -> (headers + rows.take(8).flatten()).joinToString(" ")
    else -> null
}

/** Lays [content] out from the side [block] is read from: markers, numbers and the quote bar move with its text. */
@Composable
internal fun ReadingSide(block: MarkdownBlock, content: @Composable () -> Unit) {
    val outer = LocalLayoutDirection.current
    val (side, text) = remember(block, outer) {
        val prose = block.prose()
        val rtl = prose?.let(::readsRightToLeft)
        val side = when (rtl) {
            null -> outer
            true -> LayoutDirection.Rtl
            false -> LayoutDirection.Ltr
        }
        // Table cells and lines in different languages each keep their own direction.
        val mixed = block is MarkdownBlock.Table || prose != null && '\n' in prose &&
            prose.lineSequence().mapNotNull(::readsRightToLeft).distinct().count() > 1
        side to if (rtl == null || mixed) null else if (rtl) TextDirection.Rtl else TextDirection.Ltr
    }
    CompositionLocalProvider(LocalLayoutDirection provides side, LocalReadingDirection provides text, content = content)
}

/** [style] for the current block. In the chat, Arabic gets more room between lines and its letters stay joined. */
@Composable
internal fun readingStyle(style: TextStyle): TextStyle {
    val direction = LocalReadingDirection.current ?: return style
    return style.towards(direction, LocalChatType.current != null)
}

internal fun TextStyle.towards(direction: TextDirection, chat: Boolean): TextStyle =
    if (direction == TextDirection.Rtl && chat) copy(
        textDirection = direction, letterSpacing = 0.em,
        lineHeight = if (lineHeight.isSpecified && lineHeight.isSp) (lineHeight.value * 1.12f).sp else lineHeight
    ) else copy(textDirection = direction)
