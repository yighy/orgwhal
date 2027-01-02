package io.github.yighy.orgwhal.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.floor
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
 * With an [outline] (the notes of a notebook, in order), the handle held opens a table of contents
 * beside it instead, one title under another: the top-level notes, and the parts the handle is in
 * opened out, their sub-notes indented. Slid, the handle goes from title to title, each bringing
 * its note to the top of the list. Nothing else moves while it slides: held still a moment on a
 * part, the part opens, the one open before closing.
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
        outline = currentOutline?.let { find ->
            {
                // Only the notes on the list: those folded away are left out
                val all = rowsNow()
                val notes = find().filter { all.binarySearch(it.item) >= 0 }
                if (notes.isEmpty()) {
                    null
                } else {
                    val at = top()?.index ?: 0
                    Outline(notes, notes.indexOfLast { it.item <= at }.coerceAtLeast(0)) { state.requestScrollToItem(it.item, -it.room()) }
                }
            }
        },
    )
}

/**
 * A note of [FastScroller]'s outline: its list item, its level, its title, and how far below the
 * top of the list it is to be brought (what stays over the list there).
 */
class OutlineEntry(val item: Int, val level: Int, val title: String, val room: () -> Int = { 0 })

/** The notes [FastScroller]'s table of contents is made of, [start] the one the list is at. */
private class Outline(val notes: List<OutlineEntry>, val start: Int, val go: (OutlineEntry) -> Unit) {
    /** How deep each note is, levels skipped or not. */
    val depths = IntArray(notes.size)

    // The note each note is under (-1 at the top), and the notes under each
    private val parents = IntArray(notes.size)
    private val children = List(notes.size) { ArrayList<Int>() }
    private val roots = ArrayList<Int>()

    init {
        val open = ArrayList<Int>()
        notes.forEachIndexed { i, n ->
            while (open.isNotEmpty() && notes[open.last()].level >= n.level) open.removeAt(open.lastIndex)
            depths[i] = open.size
            parents[i] = open.lastOrNull() ?: -1
            (open.lastOrNull()?.let { children[it] } ?: roots).add(i)
            open.add(i)
        }
    }

    fun hasChildren(i: Int) = children[i].isNotEmpty()

    /** The parts [i] is in. */
    fun path(i: Int): Set<Int> = generateSequence(parents[i].takeIf { it >= 0 }) { parents[it].takeIf { p -> p >= 0 } }.toSet()

    /** The titles shown: the top level, and the sub-notes of the parts [open]. */
    fun rows(open: Set<Int>): List<Int> {
        val out = ArrayList<Int>()
        fun add(i: Int) {
            out.add(i)
            if (i in open) children[i].forEach(::add)
        }
        roots.forEach(::add)
        return out
    }
}

/** What [FastScroller]'s table of contents shows: its titles, the one held, and where they start. */
private class Contents(val outline: Outline, val open: Set<Int>, val rows: List<Int>, val focus: Int, val top: Float)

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
    outline: (() -> Outline?)? = null,
) {
    var byHand by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var held by remember { mutableFloatStateOf(0f) }
    // The table of contents while held, and the last one, to fade out with
    var contents by remember { mutableStateOf<Contents?>(null) }
    var lastContents by remember { mutableStateOf<Contents?>(null) }
    // The handle let go of the table of contents glides back to where the list is
    var jumps by remember { mutableIntStateOf(0) }
    var jumpFrom by remember { mutableFloatStateOf(0f) }
    val jump = remember { Animatable(1f) }
    LaunchedEffect(jumps) {
        if (jumps > 0) {
            jump.snapTo(0f)
            jump.animateTo(1f, tween(ANIMATION_MS, easing = FastOutSlowInEasing))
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
    val currentOutline by rememberUpdatedState(outline)

    AnimatedVisibility(visible, modifier.fillMaxHeight().padding(top = 8.dp, bottom = 88.dp), enter = fadeIn(), exit = fadeOut()) {
        BoxWithConstraints(Modifier.fillMaxHeight(), contentAlignment = Alignment.TopEnd) {
            val thumb = with(LocalDensity.current) { THUMB_HEIGHT.toPx() }
            val height = constraints.maxHeight.toFloat()
            val range = (height - thumb).coerceAtLeast(1f)
            val currentRange by rememberUpdatedState(range)
            val currentHeight by rememberUpdatedState(height)
            // Where the handle is laid out: the finger is followed from there, the handle moving under it
            var laidOut by remember { mutableFloatStateOf(0f) }
            val f = if (dragging) held else fraction()

            AnimatedVisibility(
                contents != null,
                enter = fadeIn(tween(ANIMATION_MS)) + slideInHorizontally(tween(ANIMATION_MS)) { it / 10 },
                exit = fadeOut(tween(ANIMATION_MS / 2)),
            ) {
                (contents ?: lastContents)?.let { c -> Contents(c, height, Modifier.padding(end = 40.dp)) }
            }

            Row(
                Modifier.offset {
                    val p = jump.value
                    val at = if (p < 1f) jumpFrom + (f - jumpFrom) * p else f
                    IntOffset(0, (at * range).roundToInt().also { laidOut = it.toFloat() })
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val text = if (dragging && contents == null) label?.invoke() else null
                // The last words kept for the bubble to fade with
                var said by remember { mutableStateOf("") }
                if (text != null) said = text
                AnimatedVisibility(
                    text != null,
                    enter = fadeIn(tween(ANIMATION_MS / 2)) + scaleIn(tween(ANIMATION_MS / 2), 0.8f, TransformOrigin(1f, 0.5f)),
                    exit = fadeOut(tween(ANIMATION_MS / 2)) + scaleOut(tween(ANIMATION_MS / 2), 0.8f, TransformOrigin(1f, 0.5f)),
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
                                val grab = down.position.y
                                held = currentFraction()
                                dragging = true
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val gap = ROW_HEIGHT.toPx()
                                val toc = currentOutline?.invoke()
                                // The finger along the edge, and how far the handle's middle is from it
                                var finger = down.position.y + laidOut
                                var offset = 0f

                                // Since when and where the finger has been still: still a moment on a
                                // closed part, the part opens
                                var since = SystemClock.uptimeMillis()
                                var stillAt = finger
                                var lastRepeat = since
                                val still = STILL.toPx()
                                // Not before the handle has left the title it started on: held
                                // still as it is taken, nothing opens
                                var moved = false

                                // Holds [focus], its title where [center] was if there is room for
                                // all the titles, and away from the ends if there is not; the handle
                                // goes on it, the finger following on from there
                                fun hold(o: Outline, focus: Int, open: Set<Int>, center: Float) {
                                    val h = currentHeight
                                    val rows = o.rows(open)
                                    val i = rows.indexOf(focus)
                                    val all = rows.size * gap
                                    fun fit(t: Float) = if (all <= h) t.coerceIn(0f, h - all) else t.coerceIn(h - all, 0f)
                                    var top = fit(center - (i + 0.5f) * gap)
                                    val margin = (2 * gap).coerceAtMost(h / 2)
                                    val at = top + (i + 0.5f) * gap
                                    if (at < margin) top = fit(top + margin - at)
                                    if (at > h - margin) top = fit(top - (at - (h - margin)))
                                    contents = Contents(o, open, rows, focus, top)
                                    lastContents = contents
                                    val middle = top + (i + 0.5f) * gap
                                    offset = middle - finger
                                    held = ((middle - thumb / 2) / currentRange).coerceIn(0f, 1f)
                                }

                                // Holds [focus] in place of the title held, bringing its note to the top
                                fun go(o: Outline, focus: Int) {
                                    val c = contents ?: return
                                    if (focus == c.focus) return
                                    // The titles stay where they are, the handle moving on to the next
                                    hold(o, focus, c.open, c.top + (c.rows.indexOf(focus) + 0.5f) * gap)
                                    since = SystemClock.uptimeMillis()
                                    stillAt = finger
                                    moved = true
                                    o.go(o.notes[focus])
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }

                                if (toc != null) hold(toc, toc.start, toc.path(toc.start), finger)
                                try {
                                    while (true) {
                                        val event: PointerEvent? =
                                            if (toc != null) withTimeoutOrNull(POLL_MS) { awaitPointerEvent() } else awaitPointerEvent()
                                        if (event == null) {
                                            val c = contents ?: continue
                                            val o = c.outline
                                            val now = SystemClock.uptimeMillis()
                                            val i = c.rows.indexOf(c.focus)
                                            val h = currentHeight
                                            val end = c.top + c.rows.size * gap
                                            when {
                                                // Held at an end of the edge with titles hidden beyond it,
                                                // they come one by one
                                                finger < gap && c.top < -1f && i > 0 && now - lastRepeat >= REPEAT_MS -> {
                                                    lastRepeat = now
                                                    go(o, c.rows[i - 1])
                                                }
                                                finger > h - gap && end > h + 1f && i < c.rows.lastIndex && now - lastRepeat >= REPEAT_MS -> {
                                                    lastRepeat = now
                                                    go(o, c.rows[i + 1])
                                                }
                                                // Held still a moment on a closed part, it opens, the one open before closing
                                                moved && c.focus !in c.open && o.hasChildren(c.focus) && now - since >= OPEN_MS -> {
                                                    hold(o, c.focus, o.path(c.focus) + c.focus, c.top + (i + 0.5f) * gap)
                                                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                                }
                                            }
                                            continue
                                        }
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) break
                                        change.consume()
                                        finger = change.position.y + laidOut
                                        if (abs(finger - stillAt) > still) {
                                            since = SystemClock.uptimeMillis()
                                            stillAt = finger
                                        }
                                        if (toc != null) {
                                            // The title under the handle, which follows the finger
                                            val c = contents ?: continue
                                            val at = finger + offset
                                            val row = floor((at - c.top) / gap).toInt().coerceIn(0, c.rows.lastIndex)
                                            if (c.rows[row] != c.focus) {
                                                go(toc, c.rows[row])
                                            } else {
                                                held = ((at - thumb / 2) / currentRange).coerceIn(0f, 1f)
                                            }
                                        } else {
                                            val at = ((finger - grab) / currentRange).coerceIn(0f, 1f)
                                            held = at
                                            currentScrollTo(at)
                                        }
                                    }
                                } finally {
                                    if (contents != null) {
                                        jumpFrom = held
                                        jumps++
                                    }
                                    contents = null
                                    dragging = false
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

/** [FastScroller]'s table of contents: one title under another, those within [height] shown. */
@Composable
private fun Contents(c: Contents, height: Float, modifier: Modifier) {
    val gap = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    // A sheet behind the titles shown, growing and shrinking as parts open and close
    val from by animateFloatAsState(c.top.coerceAtLeast(0f), spring(stiffness = Spring.StiffnessMediumLow), label = "sheet top")
    val to by animateFloatAsState((c.top + c.rows.size * gap).coerceAtMost(height), spring(stiffness = Spring.StiffnessMediumLow), label = "sheet end")
    val pad = with(LocalDensity.current) { SHEET_PADDING.toPx() }
    Box(modifier.width(CONTENTS_WIDTH).fillMaxHeight()) {
        Surface(
            Modifier
                .offset { IntOffset(0, (from - pad).roundToInt()) }
                .layout { measurable, constraints ->
                    val h = (to - from + 2 * pad).roundToInt().coerceAtLeast(0)
                    val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                    layout(p.width, p.height) { p.place(0, 0) }
                }
                .width(CONTENTS_WIDTH),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 1.dp,
        ) {}
        c.rows.forEachIndexed { i, note ->
            val y = c.top + i * gap
            if (y > -gap && y < height) {
                // A part's title says whether it is open or closed
                val mark = when {
                    !c.outline.hasChildren(note) -> ""
                    note in c.open -> "▾ "
                    else -> "▸ "
                }
                key(note) { ContentsTitle(mark, c.outline.notes[note].title, c.outline.depths[note], note == c.focus, y) }
            }
        }
    }
}

/** A title of [FastScroller]'s table of contents, gliding as titles open out above it. */
@Composable
private fun ContentsTitle(mark: String, title: String, depth: Int, held: Boolean, y: Float) {
    val colors = MaterialTheme.colorScheme
    val at by animateFloatAsState(y, spring(stiffness = Spring.StiffnessMediumLow), label = "title place")
    // Each title fades in as its part opens
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(ANIMATION_MS)) }
    val back by animateColorAsState(
        if (held) colors.primaryContainer else colors.primaryContainer.copy(alpha = 0f),
        tween(ANIMATION_MS / 2),
        label = "title back",
    )
    val fore by animateColorAsState(
        when {
            held -> colors.onPrimaryContainer
            depth == 0 -> colors.onSurface
            else -> colors.onSurfaceVariant
        },
        tween(ANIMATION_MS / 2),
        label = "title text",
    )
    Box(
        Modifier
            .offset { IntOffset((SHEET_PADDING + INDENT * depth).roundToPx(), at.roundToInt()) }
            .size(width = CONTENTS_WIDTH - SHEET_PADDING * 2 - INDENT * depth, height = ROW_HEIGHT)
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val faded = colors.outline
        Text(
            buildAnnotatedString {
                // The open or closed mark lighter than the title
                val markColor = if (held) fore else faded
                withStyle(SpanStyle(color = markColor.copy(alpha = markColor.alpha * alpha.value))) { append(mark) }
                append(title)
            },
            style = MaterialTheme.typography.labelMedium,
            color = fore.copy(alpha = fore.alpha * alpha.value),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .background(back.copy(alpha = back.alpha * alpha.value), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** How many screens long a list must be for [FastScroller] to show. */
private const val LONG_SCREENS = 3

/** How long [FastScroller] stays once the scrolling stops. */
private const val HIDE_MS = 1500L

private val THUMB_HEIGHT = 48.dp

/** How long the table of contents takes to come in, and a title to fade in or light up. */
private const val ANIMATION_MS = 250

/** How often the next title comes, the handle held at an end of the edge. */
private const val REPEAT_MS = 160L

/** How long the handle stays on a part's title for it to open. */
private const val OPEN_MS = 500L

/** How far the finger may move and still be held still, for a part to open. */
private val STILL = 6.dp

/** How often the held handle looks whether it has stayed long enough. */
private const val POLL_MS = 40L

/** The room a title of the table of contents takes. */
private val ROW_HEIGHT = 32.dp

/** How far right a sub-note's title is from its part's. */
private val INDENT = 12.dp

private val CONTENTS_WIDTH = 200.dp

/** The room around the titles on the table of contents' sheet. */
private val SHEET_PADDING = 4.dp
