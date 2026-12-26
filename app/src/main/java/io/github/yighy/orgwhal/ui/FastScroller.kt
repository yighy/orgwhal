package io.github.yighy.orgwhal.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * A handle on the right edge of a long list, to go anywhere in it at once: it shows while the
 * list is scrolled by hand and goes a moment after it stops. Held and slid, it moves the list as
 * the finger moves along the edge, the bottom being the end, with [label] in a bubble beside the
 * finger: where the list is (the part, the day).
 *
 * [rows] are the items that take room, in order (the notes not folded away), all of them when
 * null: the handle moves along them, not along items of no height.
 */
@Composable
fun FastScroller(
    state: LazyListState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    rows: (() -> List<Int>)? = null,
    label: (@Composable (LazyListItemInfo) -> String?)? = null,
) {
    val currentRows by rememberUpdatedState(rows)
    fun rowsNow(): List<Int> = currentRows?.invoke() ?: List(state.layoutInfo.totalItemsCount) { it }
    // The first row on screen, and how many there are
    fun top(): LazyListItemInfo? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.size > 0 && it.offset + it.size > 0 }
    fun onScreen() = state.layoutInfo.visibleItemsInfo.count { it.size > 0 }.coerceAtLeast(1)
    FastScroller(
        interactions = state.interactionSource,
        inProgress = { state.isScrollInProgress },
        long = { rowsNow().size > onScreen() * LONG_SCREENS },
        fraction = {
            val all = rowsNow()
            val top = top()
            val span = all.size - onScreen()
            when {
                !state.canScrollForward -> 1f
                top == null || span <= 0 -> 0f
                else -> {
                    val rank = all.binarySearch(top.index).let { if (it < 0) -it - 1 else it }
                    ((rank + (-top.offset).toFloat() / top.size) / span).coerceIn(0f, 1f)
                }
            }
        },
        scrollTo = { f ->
            val all = rowsNow()
            if (all.isNotEmpty()) {
                if (f >= 0.999f) {
                    state.requestScrollToItem(all.last())
                } else {
                    val sizes = state.layoutInfo.visibleItemsInfo.map { it.size }.filter { it > 0 }
                    val guess = if (sizes.isEmpty()) 0 else sizes.sum() / sizes.size
                    val at = f * (all.size - onScreen()).coerceAtLeast(0)
                    val rank = at.toInt().coerceIn(0, all.lastIndex)
                    state.requestScrollToItem(all[rank], ((at - rank) * guess).toInt())
                }
            }
        },
        label = label?.let { l -> @Composable { top()?.let { l(it) } } },
        modifier = modifier,
        enabled = enabled,
    )
}

/** [FastScroller] for a page scrolled as a whole (a note), its bubble saying how far in. */
@Composable
fun FastScroller(state: ScrollState, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val percent = NumberFormat.getPercentInstance(LocalConfiguration.current.locales[0])
    val fraction = { if (state.maxValue > 0) state.value.toFloat() / state.maxValue else 0f }
    FastScroller(
        interactions = state.interactionSource,
        inProgress = { state.isScrollInProgress },
        long = { state.maxValue > state.viewportSize * (LONG_SCREENS - 1) },
        fraction = fraction,
        scrollTo = { f -> state.dispatchRawDelta(f * state.maxValue - state.value) },
        label = { percent.format(fraction()) },
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
private fun FastScroller(
    interactions: InteractionSource,
    inProgress: () -> Boolean,
    long: () -> Boolean,
    /** Where the list is, from 0 (top) to 1 (end). */
    fraction: () -> Float,
    scrollTo: (Float) -> Unit,
    label: (@Composable () -> String?)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    var byHand by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var held by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { if (it is DragInteraction.Start) byHand = true }
    }
    // Only scrolled by hand (a fling included), not when the screen scrolls by itself
    val scrolling = inProgress()
    LaunchedEffect(scrolling, byHand, dragging) {
        if (dragging || (scrolling && byHand)) {
            shown = true
        } else if (!scrolling) {
            delay(HIDE_MS)
            shown = false
            byHand = false
        }
    }
    // The list read as it scrolls, each frame: the handle only recomposes as what it shows changes
    val currentEnabled by rememberUpdatedState(enabled)
    val visible by remember(long) { derivedStateOf { currentEnabled && (shown || dragging) && long() } }
    val haptics = LocalHapticFeedback.current
    val currentFraction by rememberUpdatedState(fraction)
    val currentScrollTo by rememberUpdatedState(scrollTo)

    AnimatedVisibility(visible, modifier.fillMaxHeight().padding(top = 8.dp, bottom = 88.dp), enter = fadeIn(), exit = fadeOut()) {
        BoxWithConstraints(Modifier.fillMaxHeight(), contentAlignment = Alignment.TopEnd) {
            val thumb = with(LocalDensity.current) { THUMB_HEIGHT.toPx() }
            val range = (constraints.maxHeight - thumb).coerceAtLeast(1f)
            val currentRange by rememberUpdatedState(range)
            // Where the handle is laid out: the finger is followed from there, the handle moving under it
            var laidOut by remember { mutableFloatStateOf(0f) }
            val f = if (dragging) held else fraction()
            Row(
                Modifier.offset { IntOffset(0, (f * range).roundToInt().also { laidOut = it.toFloat() }) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val text = if (dragging) label?.invoke() else null
                if (text != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shadowElevation = 2.dp,
                    ) {
                        Text(
                            text,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 240.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Box(
                    Modifier
                        .size(width = 32.dp, height = THUMB_HEIGHT)
                        // Android's back gesture starts from the same edge
                        .systemGestureExclusion()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                val grab = down.position.y
                                held = currentFraction()
                                dragging = true
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                try {
                                    while (true) {
                                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) break
                                        change.consume()
                                        held = ((change.position.y + laidOut - grab) / currentRange).coerceIn(0f, 1f)
                                        currentScrollTo(held)
                                    }
                                } finally {
                                    dragging = false
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = if (dragging) 8.dp else 6.dp, height = 40.dp)
                            .background(
                                if (dragging) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                RoundedCornerShape(50),
                            ),
                    )
                }
            }
        }
    }
}

/** How many screens long a list must be for [FastScroller] to show. */
private const val LONG_SCREENS = 3

/** How long [FastScroller] stays once the scrolling stops. */
private const val HIDE_MS = 1500L

private val THUMB_HEIGHT = 48.dp
