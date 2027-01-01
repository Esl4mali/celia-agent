package ai.celiaag.ui.components

import ai.celiaag.domain.model.AgentKind
import ai.celiaag.theme.AppColors
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Context, permissions, then effort: the order they are read beside the model name. */
internal val QuickOrder = listOf(ChipOrder.Context, ChipOrder.Mode, ChipOrder.Effort)

private val percent = Regex("""(\d{1,3})\s?%""")

/** The used share of the context window in a label such as "Context 38%", or null while it is unknown. */
internal fun contextFraction(label: String): Float? =
    percent.find(label)?.groupValues?.get(1)?.toIntOrNull()?.let { (it / 100f).coerceIn(0f, 1f) }

/** The agent's declarations drawn as icons. Dialogs and listeners stay with the footer that declares them. */
@Composable
internal fun QuickControls(choices: ComposerChoices, slot: Dp) {
    val controls = choices.quick ?: return
    val agent: AgentKind = choices.controlsButton?.agent ?: return
    CompositionLocalProvider(LocalQuickControls provides true) {
        key(choices, agent) {
            val scope = remember { AgentMenuScope(choices, null, agent) }
            Layout(content = { scope.controls() }) { children, constraints ->
                val width = slot.roundToPx()
                val slotSize = constraints.copy(minWidth = 0, maxWidth = width, minHeight = 0)
                // A closed menu may leave an empty node here. Only the icons take a slot.
                val items = children.filter { it.layoutId in QuickOrder }
                    .sortedBy { QuickOrder.indexOf(it.layoutId) }.map { it.measure(slotSize) }
                val height = items.maxOfOrNull { it.height } ?: 0
                layout(width * items.size, height) {
                    items.forEachIndexed { i, item ->
                        item.placeRelative(width * i + (width - item.width) / 2, (height - item.height) / 2)
                    }
                }
            }
        }
    }
}

/** [color] moved away from [surface] until it is easy to see on it, in light and dark themes. */
internal fun readableTint(color: Color, surface: Color): Color {
    val end = if (surface.luminance() < .5f) Color.White else Color.Black
    var tint = color.copy(alpha = 1f)
    repeat(8) {
        val a = tint.luminance() + .05f
        val b = surface.luminance() + .05f
        if (maxOf(a, b) / minOf(a, b) >= 4.5f) return tint
        tint = lerp(tint, end, .12f)
    }
    return tint
}

@Composable
internal fun QuickControl(
    order: ChipOrder,
    icon: ImageVector,
    text: String,
    description: String,
    accent: Color,
    anchor: ChatAnchor?,
    onClick: (() -> Unit)?
) {
    // Switches and secondary actions stay in the options menu.
    if (order !in QuickOrder || onClick == null) return
    val colors = MaterialTheme.colorScheme
    val used = if (order == ChipOrder.Context) contextFraction(text) else null
    // Each control keeps its own colour, so the three are told apart at a glance.
    val tint = readableTint(when {
        (used ?: 0f) >= .92f -> colors.error
        (used ?: 0f) >= .75f -> AppColors.warning
        order == ChipOrder.Context -> AppColors.accentTeal
        order == ChipOrder.Effort -> AppColors.accentAlt
        else -> accent
    }, colors.surface)
    Box(
        Modifier.layoutId(order).width(48.dp).height(48.dp)
            .then(if (anchor == null) Modifier else Modifier.chatAnchor(anchor, 14.dp))
            .clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(28.dp).background(tint.copy(alpha = .13f), CircleShape))
        if (order == ChipOrder.Context) {
            val track = colors.onSurface.copy(alpha = .22f)
            Canvas(Modifier.size(17.dp)) {
                val line = 2.5.dp.toPx()
                val inset = Offset(line / 2, line / 2)
                val area = Size(size.width - line, size.height - line)
                drawArc(track, 0f, 360f, false, inset, area, style = Stroke(line))
                if (used != null && used > 0f) {
                    drawArc(tint, -90f, 360f * used, false, inset, area, style = Stroke(line, cap = StrokeCap.Round))
                }
            }
        } else {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
        }
    }
}
