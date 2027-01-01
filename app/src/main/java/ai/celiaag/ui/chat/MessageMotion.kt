// Adapted from Mangi-11/Eta 0fbbd4b, AgentWorkProcess.kt, AgentChatBody.kt
// and ChatMessageItem.kt, GPL-3.0, 2026-12-15.
package ai.celiaag.ui.chat

import ai.celiaag.domain.model.ChatMessage
import ai.celiaag.domain.model.MessageRole
import ai.celiaag.ui.components.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

// Retain the very same lazy children during collapse. No duplicate tool cards,
// ghost copies of decisions or non-lazy column containing a whole trajectory.
internal class WorkSlide(val opening: Boolean, previous: WorkSlide? = null) {
    var done = false
    private val height: Animatable<Float, androidx.compose.animation.core.AnimationVector1D> = previous?.height ?: Animatable(if (opening) 0f else 1f)
    private val opacity: Animatable<Float, androidx.compose.animation.core.AnimationVector1D> = previous?.opacity ?: Animatable(height.value)

    suspend fun run() = coroutineScope {
        val target = if (opening) 1f else 0f
        launch { opacity.animateTo(target, tween(if (opening) 110 else 80)) }
        height.animateTo(target, spring(Spring.DampingRatioNoBouncy, 1000f))
    }

    val modifier = Modifier.clipToBounds().graphicsLayer { alpha = opacity.value }.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, (child.height * height.value).roundToInt().coerceAtLeast(constraints.minHeight)) {
            child.placeRelative(0, 0)
        }
    }
}

internal class WorkRows(
    val items: List<ChatFeedItem>,
    val slides: Map<String, WorkSlide>
) {
    // A closed thought may be followed by more tools. Only the final contiguous
    // work run follows automatically. Prose anywhere after a step ends that run.
    val trailingWorkStart: Int = run {
        var i = items.lastIndex
        if (items.getOrNull(i) is ChatFeedItem.AssistantFooter) i--
        while (i >= 0 && (items[i] as? ChatFeedItem.AssistantBlock)?.block?.isWork == true) i--
        i + 1
    }
}

@Composable
internal fun rememberWorkRows(
    chat: String, snapshot: FeedSnapshot?, enabled: Boolean, threshold: Int,
    manual: Map<String, Boolean>, active: Boolean
): WorkRows {
    val rows = remember(snapshot, enabled, threshold, manual, active) {
        StepGroups.apply(snapshot?.rows.orEmpty(), enabled, threshold,
            manual.filterValues { it }.keys, snapshot?.messages.orEmpty(),
            manual.filterValues { !it }.keys, active)
    }
    val previous = remember(chat, enabled, threshold) { mutableMapOf<String, Boolean>() }
    val slides = remember(chat, enabled, threshold) { mutableStateMapOf<String, WorkSlide>() }
    val groups = remember(rows, enabled) { if (enabled) rows.filterIsInstance<ChatFeedItem.StepGroup>() else emptyList() }
    val changes = remember(chat, enabled, threshold, groups) {
        groups.mapNotNull { group ->
            val old = previous[group.key]
            if (old != null && old != group.expanded) group.key to WorkSlide(group.expanded, slides[group.key]) else null
        }.toMap()
    }
    SideEffect {
        previous.clear()
        groups.forEach { previous[it.key] = it.expanded }
        slides.keys.toList().forEach { if (it !in previous) slides.remove(it) }
        changes.forEach { (id, slide) ->
            if (previous[id] == slide.opening && slides[id] !== slide && !slide.done) slides[id] = slide
        }
    }
    val moving = slides.toMap() + changes.filterValues { !it.done }
    for ((id, slide) in moving) key(id) {
        LaunchedEffect(slide) {
            slide.run()
            slide.done = true
            if (slides[id] === slide) slides.remove(id)
        }
    }
    return remember(rows, moving) {
        if (moving.isEmpty()) WorkRows(rows, emptyMap()) else {
            val children = mutableMapOf<String, WorkSlide>()
            val visible = buildList {
                for (row in rows) {
                    add(row)
                    if (row is ChatFeedItem.StepGroup) {
                        val slide = moving[row.key] ?: continue
                        row.steps.forEach { children[it.key] = slide }
                        if (!row.expanded) addAll(row.steps)
                    }
                }
            }
            WorkRows(visible, children)
        }
    }
}

internal class AnswerMotion(val id: String, val clock: SmoothTextRevealCoordinator) {
    var ready by mutableStateOf(false)
    var lastBlock = -1
}

@Composable
internal fun rememberAnswerMotion(
    chat: String, last: ChatMessage?, snapshot: FeedSnapshot?, talkBack: Boolean, selecting: Boolean
): AnswerMotion? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val enabled = !talkBack && (scale?.scaleFactor ?: 1f) > 0f
    val tail = remember(snapshot) {
        val block = snapshot?.rows?.lastOrNull { it is ChatFeedItem.AssistantBlock } as? ChatFeedItem.AssistantBlock
        if (block?.messageId == last?.id) block?.blockIndex ?: -1 else -1
    }
    // A second stream can reuse an id after retry. Keep the old clock only
    // across the streaming -> completed handoff, never across the reverse.
    val retained = remember(chat, last?.id, enabled) { arrayOfNulls<AnswerMotion>(1) }
    val opened = remember(chat) { System.currentTimeMillis() }
    val previousId = remember(chat) { arrayOfNulls<String>(1) }
    val motion = remember(retained, last?.isStreaming) {
        when {
            !enabled || last == null || last.role != MessageRole.ASSISTANT -> null
            !last.isStreaming -> retained[0]
            else -> AnswerMotion(last.id, SmoothTextRevealCoordinator()).apply {
                if (retained[0] == null && (previousId[0] == null || previousId[0] == last.id ||
                        last.createdAt < opened)) lastBlock = tail
            }
        }
    }
    SideEffect {
        previousId[0] = last?.id
        retained[0] = motion
    }
    if (motion == null) return null
    val clock = motion.clock
    val baseline = remember(motion, snapshot) { motion.lastBlock }
    SideEffect {
        clock.previousTail = baseline
        motion.lastBlock = tail
    }
    LaunchedEffect(clock, motion.ready) { if (!motion.ready) clock.runFrameClock() }
    DisposableEffect(clock, lifecycle, selecting) {
        fun sync() {
            if (selecting || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) clock.pauseAnimationsAndCatchUp()
            else if (clock.isAnimationPaused) clock.resumeAnimationsAfterCatchUp()
        }
        val observer = LifecycleEventObserver { _, _ -> sync() }
        lifecycle.addObserver(observer)
        sync()
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(motion, last?.isStreaming) {
        if (last?.isStreaming == false) {
            // Let the final layout (including any last delta) register before releasing the footer.
            withFrameNanos { }
            withFrameNanos { }
            clock.finished = true
            clock.drained.first { it }
            motion.ready = true
        }
    }
    return motion
}

private fun answerCardMessageId(item: ChatFeedItem?): String? = when (item) {
    is ChatFeedItem.AssistantBlock -> item.messageId
    is ChatFeedItem.AssistantFooter -> item.message.id.takeIf { !item.message.isStreaming && item.message.content.isNotBlank() }
    else -> null
}

@Composable
internal fun Modifier.answerMargins(
    item: ChatFeedItem.AssistantBlock, previous: ChatFeedItem?, next: ChatFeedItem?
): Modifier {
    val before = when (previous) {
        is ChatFeedItem.AssistantBlock -> previous.takeIf { it.messageId == item.messageId }?.block
        is ChatFeedItem.StepGroup -> previous.steps.lastOrNull()?.block
        else -> null
    }
    val isTop = answerCardMessageId(previous) != item.messageId
    val isBottom = answerCardMessageId(next) != item.messageId
    val innerTop = when {
        isTop -> 9.dp
        previous is ChatFeedItem.StepGroup && item.block.isWork -> 0.dp
        else -> blockGap(before, item.block)
    }
    val innerBottom = if (isBottom) 9.dp else 0.dp
    val shape = RoundedCornerShape(
        topStart = if (isTop) 16.dp else 0.dp,
        topEnd = if (isTop) 16.dp else 0.dp,
        bottomStart = if (isBottom) 16.dp else 0.dp,
        bottomEnd = if (isBottom) 16.dp else 0.dp
    )
    return padding(
        start = 14.dp,
        end = 14.dp,
        top = if (isTop) 4.dp else 0.dp,
        bottom = if (isBottom) 6.dp else 0.dp
    )
        .clip(shape)
        .background(assistantAnswerCardFill())
        .padding(start = 12.dp, end = 12.dp, top = innerTop, bottom = innerBottom)
}

@Composable
internal fun Modifier.answerFooterContainer(
    item: ChatFeedItem.AssistantFooter, previous: ChatFeedItem?, next: ChatFeedItem?, visible: Boolean = true
): Modifier {
    if (!visible) return this
    val id = answerCardMessageId(item) ?: return this
    val isTop = answerCardMessageId(previous) != id
    val isBottom = answerCardMessageId(next) != id
    val shape = RoundedCornerShape(
        topStart = if (isTop) 16.dp else 0.dp,
        topEnd = if (isTop) 16.dp else 0.dp,
        bottomStart = if (isBottom) 16.dp else 0.dp,
        bottomEnd = if (isBottom) 16.dp else 0.dp
    )
    return padding(
        start = 14.dp,
        end = 14.dp,
        top = if (isTop) 4.dp else 0.dp,
        bottom = if (isBottom) 6.dp else 0.dp
    )
        .clip(shape)
        .background(assistantAnswerCardFill())
        .padding(horizontal = 4.dp, vertical = 2.dp)
}
