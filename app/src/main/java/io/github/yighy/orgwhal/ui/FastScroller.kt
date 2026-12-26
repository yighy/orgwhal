package io.github.yighy.orgwhal.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A handle on the right edge of a long list, to go anywhere in it at once: it shows while the
 * list is scrolled by hand and goes a moment after it stops. Held and slid, it moves the list as
 * the finger moves along the edge, the bottom being the end, with [label] in a bubble beside the
 * finger: where the list is (the part, the day).
 *
 * [rows] are the items that take room, in order (the notes not folded away), all of them when
 * null: the handle moves along them, not along items of no height.
 *
 * [outline] (the notes of a notebook, in order) makes an index along the edge while the handle is
 * held, each title where the handle brings its item to the top: the handle slid onto one stops
 * there, the item at the top. The top-level titles show, and the next levels too while they fit;
 * too close to the one above, a title is left out. Slid left, the handle zooms into the part it is
 * at, if longer than a screen: the edge then runs along that part only, its sub-notes lining it;
 * slid right, back out.
 */
@Composable
fun FastScroller(
    state: LazyListState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    rows: (() -> List<Int>)? = null,
    label: (@Composable (LazyListItemInfo) -> String?)? = null,
    outline: (() -> List<OutlineEntry>)? = null,
) {
    val currentOutline by rememberUpdatedState(outline)
    val currentRows by rememberUpdatedState(rows)
    // The parts zoomed into, the innermost last
    val scopes = remember { mutableStateListOf<Scope>() }
    fun rowsNow(): List<Int> = currentRows?.invoke() ?: List(state.layoutInfo.totalItemsCount) { it }
    // The first row on screen, and how many there are
    fun top(): LazyListItemInfo? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.size > 0 && it.offset + it.size > 0 }
    fun onScreen() = state.layoutInfo.visibleItemsInfo.count { it.size > 0 }.coerceAtLeast(1)
    fun rankOf(all: List<Int>, item: Int) = all.binarySearch(item).let { if (it < 0) -it - 1 else it }
    // The rank the top of the edge is at, and how many ranks the edge runs along
    fun from() = scopes.lastOrNull()?.from ?: 0
    fun span(all: List<Int>) = scopes.lastOrNull()?.let { it.to - it.from - 1 } ?: (all.size - onScreen())
    FastScroller(
        interactions = state.interactionSource,
        inProgress = { state.isScrollInProgress },
        long = { rowsNow().size > onScreen() * LONG_SCREENS },
        fraction = {
            val all = rowsNow()
            val top = top()
            val span = span(all)
            when {
                scopes.isEmpty() && !state.canScrollForward -> 1f
                top == null || span <= 0 -> 0f
                else -> ((rankOf(all, top.index) - from() + (-top.offset).toFloat() / top.size) / span).coerceIn(0f, 1f)
            }
        },
        scrollTo = { f ->
            val all = rowsNow()
            if (all.isNotEmpty()) {
                if (scopes.isEmpty() && f >= 0.999f) {
                    state.requestScrollToItem(all.last())
                } else {
                    val sizes = state.layoutInfo.visibleItemsInfo.map { it.size }.filter { it > 0 }
                    val guess = if (sizes.isEmpty()) 0 else sizes.sum() / sizes.size
                    val at = from() + f * span(all).coerceAtLeast(0)
                    val rank = at.toInt().coerceIn(0, all.lastIndex)
                    state.requestScrollToItem(all[rank], ((at - rank) * guess).toInt())
                }
            }
        },
        label = label?.let { l -> @Composable { top()?.let { l(it) } } },
        modifier = modifier,
        enabled = enabled,
        marks = currentOutline?.let { find ->
            {
                val all = rowsNow()
                val notes = find()
                // How deep each note is in the outline, levels skipped or not
                val open = ArrayList<Int>()
                val depths = notes.map { n ->
                    while (open.isNotEmpty() && open.last() >= n.level) open.removeAt(open.lastIndex)
                    open.size.also { open.add(n.level) }
                }
                // The note after a note's part
                fun end(i: Int) = (i + 1 until notes.size).firstOrNull { depths[it] <= depths[i] } ?: notes.size
                fun endRank(j: Int) = if (j == notes.size) all.size else rankOf(all, notes[j].item)
                val scope = scopes.lastOrNull()
                val first = scope?.let { it.note + 1 } ?: 0
                val last = scope?.let { end(it.note) } ?: notes.size
                val base = scope?.let { depths[it.note] + 1 } ?: 0
                val span = span(all).coerceAtLeast(1).toFloat()
                fun at(rank: Int) = ((rank - from()) / span).coerceIn(0f, 1f)
                buildList {
                    if (scope != null) {
                        val parent = notes[scope.note]
                        add(Mark(0f, parent.title, -1, { state.requestScrollToItem(parent.item) }))
                    }
                    for (i in first until last) {
                        val rank = all.binarySearch(notes[i].item)
                        if (rank < 0) continue
                        val to = endRank(end(i))
                        // A part shown whole on one screen needs no zooming into
                        val zoom: (() -> Unit)? = if (to - rank > onScreen()) ({ scopes.add(Scope(i, rank, to)); Unit }) else null
                        add(Mark(at(rank), notes[i].title, depths[i] - base, { state.requestScrollToItem(notes[i].item) }, zoom))
                    }
                }
            }
        },
        zoomOut = { scopes.removeLastOrNull() != null },
        reset = { scopes.clear() },
    )
}

/** A note of [FastScroller]'s outline: its list item, its level, its title. */
class OutlineEntry(val item: Int, val level: Int, val title: String)

/** A part [FastScroller] is zoomed into: its note in the outline, and the ranks of its rows. */
private class Scope(val note: Int, val from: Int, val to: Int)

/**
 * A title of [FastScroller]'s index: where along the edge, how deep below the edge's top level
 * (-1 for the part zoomed into, at the top), going to its item, and zooming into its part.
 */
private class Mark(val at: Float, val title: String, val level: Int, val go: () -> Unit, val zoom: (() -> Unit)? = null)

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
    marks: (() -> List<Mark>)? = null,
    zoomOut: () -> Boolean = { false },
    reset: () -> Unit = {},
) {
    var byHand by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var held by remember { mutableFloatStateOf(0f) }
    // The index's titles shown, for the handle to stop on
    var kept by remember { mutableStateOf(emptyList<Mark>()) }
    // How many parts the edge is zoomed into
    var depth by remember { mutableIntStateOf(0) }
    // The edge changed by zooming: the handle glides from where it was to where the list is
    var jumps by remember { mutableIntStateOf(0) }
    var jumpFrom by remember { mutableFloatStateOf(0f) }
    val jump = remember { Animatable(1f) }
    LaunchedEffect(jumps) {
        if (jumps > 0) {
            jump.snapTo(0f)
            jump.animateTo(1f, tween(ZOOM_MS, easing = FastOutSlowInEasing))
        }
    }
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
            // The index while held: as many levels as fit with no two titles overlapping, else the
            // top level thinned out, the title of the part zoomed into kept if there is room
            val gap = with(LocalDensity.current) { MARK_GAP.toPx() }
            val shownMarks = remember(dragging, range, depth) {
                if (!dragging) return@remember emptyList()
                val all = marks?.invoke().orEmpty()
                fun thin(ms: List<Mark>): List<Mark> {
                    var last = Float.NEGATIVE_INFINITY
                    return ms.filter { m -> (m.at * range >= last + gap).also { if (it) last = m.at * range } }
                }
                val children = all.filter { it.level >= 0 }
                var pick = thin(children.filter { it.level == 0 })
                for (d in 1..(children.maxOfOrNull { it.level } ?: 0)) {
                    val more = children.filter { it.level <= d }
                    val fit = thin(more)
                    // A title may hide behind a shallower one just above (its part, which leads
                    // nearly there) and at the very end, all at the bottom, but not behind its like
                    val kept = fit.toSet()
                    var above: Mark? = null
                    val fits = more.all { m ->
                        if (m in kept) true.also { above = m } else m.at >= 1f || (above?.level ?: Int.MAX_VALUE) < m.level
                    }
                    if (!fits) break
                    pick = fit
                }
                val head = all.firstOrNull { it.level < 0 }
                if (head != null && (pick.firstOrNull()?.at ?: 1f) * range >= gap) listOf(head) + pick else pick
            }
            kept = shownMarks
            // The title the list is at: the last one above the handle
            val current = shownMarks.lastOrNull { it.at <= f + 0.0001f }
            // The index comes in from the edge, and slides aside for the next as the handle zooms
            AnimatedContent(
                Index(depth, shownMarks),
                Modifier.fillMaxHeight(),
                transitionSpec = {
                    val time = tween<IntOffset>(ZOOM_MS, easing = FastOutSlowInEasing)
                    when {
                        initialState.marks.isEmpty() ->
                            fadeIn(tween(ZOOM_MS)) + slideInHorizontally(time) { it / 4 } togetherWith fadeOut(tween(0))
                        targetState.marks.isEmpty() ->
                            fadeIn(tween(0)) togetherWith fadeOut(tween(ZOOM_MS / 2))
                        else -> {
                            // Deeper from the right, back out from the left
                            val way = if (targetState.depth > initialState.depth) 1 else -1
                            fadeIn(tween(ZOOM_MS)) + slideInHorizontally(time) { way * it / 3 } togetherWith
                                fadeOut(tween(ZOOM_MS / 2)) + slideOutHorizontally(time) { -way * it / 3 }
                        }
                    } using SizeTransform(clip = false)
                },
                contentAlignment = Alignment.TopEnd,
                contentKey = { if (it.marks.isEmpty()) -1 else it.depth },
                label = "index",
            ) { index ->
                Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.TopEnd) {
                    index.marks.forEach { m ->
                        key(m) {
                            IndexTitle(m, active = m === current && index.marks === shownMarks, range, thumb, gap)
                        }
                    }
                }
            }
            Row(
                Modifier.offset {
                    val p = jump.value
                    val at = if (p < 1f) jumpFrom + (f - jumpFrom) * p else f
                    IntOffset(0, (at * range).roundToInt().also { laidOut = it.toFloat() })
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val text = if (dragging && shownMarks.isEmpty()) label?.invoke() else null
                // The last words kept for the bubble to fade with
                var said by remember { mutableStateOf("") }
                if (text != null) said = text
                AnimatedVisibility(
                    text != null,
                    enter = fadeIn(tween(ZOOM_MS / 2)) + scaleIn(tween(ZOOM_MS / 2), 0.8f, TransformOrigin(1f, 0.5f)),
                    exit = fadeOut(tween(ZOOM_MS / 2)) + scaleOut(tween(ZOOM_MS / 2), 0.8f, TransformOrigin(1f, 0.5f)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shadowElevation = 2.dp,
                        ) {
                            Text(
                                said,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 240.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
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
                                held = currentFraction()
                                dragging = true
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                // Where the finger and the handle were as the edge last changed
                                var held0 = held
                                var finger0 = down.position.y + laidOut
                                var x0 = down.position.x
                                val step = ZOOM_STEP.toPx()
                                var on: Mark? = null
                                try {
                                    while (true) {
                                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) break
                                        change.consume()
                                        val y = change.position.y + laidOut
                                        val x = change.position.x
                                        // Slid left into the part the handle is at, right back out
                                        val zoom = if (x < x0 - step) {
                                            kept.lastOrNull { it.level >= 0 && it.at <= held + 0.0001f }?.zoom
                                        } else {
                                            null
                                        }
                                        val zoomed = when {
                                            zoom != null -> true.also { zoom(); depth++ }
                                            x > x0 + step * 0.75f && depth > 0 && zoomOut() -> true.also { depth-- }
                                            else -> false
                                        }
                                        if (zoomed) {
                                            jumpFrom = laidOut / currentRange
                                            jumps++
                                            kept = emptyList()
                                            held = currentFraction()
                                            held0 = held
                                            finger0 = y
                                            x0 = x
                                            on = null
                                            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                            continue
                                        }
                                        val at = (held0 + (y - finger0) / currentRange).coerceIn(0f, 1f)
                                        // Near a title of the index, the handle stops on it
                                        val near = kept.minByOrNull { abs(it.at - at) }
                                            ?.takeIf { abs(it.at - at) * currentRange < MARK_GAP.toPx() / 2 }
                                        if (near != null) {
                                            held = near.at
                                            near.go()
                                            if (near !== on) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        } else {
                                            held = at
                                            currentScrollTo(at)
                                        }
                                        on = near
                                    }
                                } finally {
                                    dragging = false
                                    depth = 0
                                    reset()
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val width by animateDpAsState(if (dragging) 8.dp else 6.dp, label = "thumb width")
                    val color by animateColorAsState(
                        if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        label = "thumb color",
                    )
                    Box(Modifier.size(width = width, height = 40.dp).background(color, RoundedCornerShape(50)))
                }
            }
        }
    }
}

/** The titles [FastScroller]'s index shows, and how many parts it is zoomed into. */
private class Index(val depth: Int, val marks: List<Mark>)

/** A title of [FastScroller]'s index, lighting up as the list comes to it. */
@Composable
private fun IndexTitle(m: Mark, active: Boolean, range: Float, thumb: Float, gap: Float) {
    val colors = MaterialTheme.colorScheme
    val back by animateColorAsState(
        when {
            active -> colors.primaryContainer
            m.level < 0 -> colors.secondaryContainer
            else -> colors.surfaceContainerHigh
        },
        tween(ZOOM_MS / 2),
        label = "title back",
    )
    val fore by animateColorAsState(
        when {
            active -> colors.onPrimaryContainer
            m.level < 0 -> colors.onSecondaryContainer
            else -> colors.onSurfaceVariant
        },
        tween(ZOOM_MS / 2),
        label = "title text",
    )
    val grow by animateFloatAsState(if (active) 1.08f else 1f, label = "title size")
    Text(
        // The part the handle is at, to zoom into
        if (active && m.zoom != null) "‹ ${m.title}" else m.title,
        style = MaterialTheme.typography.labelLarge,
        color = fore,
        fontWeight = if (m.level < 0) FontWeight.Bold else null,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .offset { IntOffset(0, (m.at * range + (thumb - gap) / 2).roundToInt()) }
            .padding(end = 40.dp)
            .graphicsLayer {
                scaleX = grow
                scaleY = grow
                transformOrigin = TransformOrigin(1f, 0.5f)
            }
            .widthIn(max = 220.dp)
            .background(back, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** How many screens long a list must be for [FastScroller] to show. */
private const val LONG_SCREENS = 3

/** How long [FastScroller] stays once the scrolling stops. */
private const val HIDE_MS = 1500L

private val THUMB_HEIGHT = 48.dp

/** How far the handle slides sideways to zoom into a part or back out. */
private val ZOOM_STEP = 40.dp

/** How long the index takes to come in or zoom. */
private const val ZOOM_MS = 250

/** The room a title of the index takes along the edge. */
private val MARK_GAP = 28.dp
