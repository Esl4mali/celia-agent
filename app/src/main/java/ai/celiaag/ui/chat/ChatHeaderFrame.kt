// Adapted from Mangi-11/Eta 0fbbd4b, AgentAppShell.kt and AgentModelPicker.kt,
// 2026-12-15, GPL-3.0. Keeps the centered title + project/agent-status slot balanced on both sides.
package ai.celiaag.ui.chat

import ai.celiaag.ui.components.ChatTitleGap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout

/**
 * Balanced 3-slot header bar shared by Android and Desktop:
 * reserves `maxOf(start.width, end.width) + ChatTitleGap` on both sides so the centered title and
 * project/status subtitle remain visually centered regardless of asymmetric action counts, and uses
 * `placeRelative` for clean RTL mirroring.
 */
@Composable
internal fun ChatHeaderFrame(
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
    center: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** Chat header: the title sits right after the start actions (breadcrumb style) instead of centered. */
    startAligned: Boolean = false,
) {
    Layout(
        content = {
            start()
            end()
            center()
        },
        modifier = modifier.fillMaxWidth()
    ) { (startSlot, endSlot, centerSlot), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val left = startSlot.measure(loose)
        val right = endSlot.measure(loose)
        val margin = maxOf(left.width, right.width) + ChatTitleGap.roundToPx()
        val gap = ChatTitleGap.roundToPx()
        val room = if (startAligned) constraints.maxWidth - left.width - right.width - 2 * gap
            else constraints.maxWidth - 2 * margin
        val middle = centerSlot.measure(loose.copy(maxWidth = room.coerceAtLeast(0)))
        val height = maxOf(HeaderMinHeight.roundToPx(), left.height, right.height, middle.height)
            .coerceAtMost(constraints.maxHeight)
        layout(constraints.maxWidth, height) {
            left.placeRelative(0, (height - left.height) / 2)
            right.placeRelative(constraints.maxWidth - right.width, (height - right.height) / 2)
            middle.placeRelative(if (startAligned) left.width + gap else (constraints.maxWidth - middle.width) / 2,
                (height - middle.height) / 2)
        }
    }
}
