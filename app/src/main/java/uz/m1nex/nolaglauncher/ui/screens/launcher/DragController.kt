// SPDX-FileCopyrightText: 2026 A'zamxo'ja Iskandarxo'jayev <aiskandarxojayev@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only

package uz.m1nex.nolaglauncher.ui.screens.launcher

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import uz.m1nex.nolaglauncher.domain.model.GridConfig
import uz.m1nex.nolaglauncher.domain.model.HomeApp
import uz.m1nex.nolaglauncher.utils.HapticUtils

data class DraggedItem(val app: HomeApp, val fromFavourite: Boolean)

/**
 * Shared, screen-level state for a single in-progress drag. [dragged] and [position] are Compose
 * state so the floating ghost recomposes/redraws as the finger moves, while [dockBounds] is a plain
 * field read only at drop time (it never needs to trigger recomposition).
 *
 * @author A'zamxo'ja Iskandarxo'jayev
 */
@Stable
class LauncherDragState {
    var dragged by mutableStateOf<DraggedItem?>(null)
    var position by mutableStateOf(Offset.Zero)
    var dockBounds: Rect? = null

    /** Window-absolute bounds of each app page's grid content, keyed by data-page index. */
    val pageBounds = HashMap<Int, Rect>()
}

fun cellIndexIn(point: Offset, bounds: Rect, grid: GridConfig): Int {
    val column = ((point.x - bounds.left) / (bounds.width / grid.columns)).toInt().coerceIn(0, grid.columns - 1)
    val row = ((point.y - bounds.top) / (bounds.height / grid.rows)).toInt().coerceIn(0, grid.rows - 1)
    return row * grid.columns + column
}

fun hoveredCellIn(point: Offset, bounds: Rect, grid: GridConfig): Int? {
    if (!bounds.contains(point)) return null
    return cellIndexIn(point, bounds, grid)
}

/**
 * Insertion index for the dock given the pointer x. With [displayCount] icons currently shown there
 * are [displayCount] + 1 landing positions, so the dock width is divided into that many slots.
 *
 * @author A'zamxo'ja Iskandarxo'jayev
 */
fun dockInsertIndex(x: Float, dock: Rect, displayCount: Int): Int {
    if (displayCount <= 0) return 0
    val slot = dock.width / (displayCount + 1)
    return ((x - dock.left) / slot).toInt().coerceIn(0, displayCount)
}

@Composable
fun rememberLauncherDragState(): LauncherDragState = remember { LauncherDragState() }

/**
 * Owns the whole touch interaction for one app cell so the outcomes are mutually exclusive:
 *  - quick tap → [onTap] (launch),
 *  - long press then move → drag ([onDrop] fires on release),
 *  - long press then release without moving → [onShowMenu].
 *
 * A single gesture is used (rather than a separate clickable) precisely so a long press can never
 * also register as a click — that double-firing is what made the app launch alongside the menu.
 * [onPressChange] drives the press-scale, since there is no clickable interaction source to observe.
 *
 * The pointer position reported by the gesture is local to this cell, so it is added to the cell's
 * own root offset ([positionInRoot]) to produce a window-absolute coordinate that the ghost overlay
 * and the dock hit-test can both reason about. Haptics mark the long press, drop zones, and release.
 *
 * @author A'zamxo'ja Iskandarxo'jayev
 */
fun Modifier.draggableAppCell(
    app: HomeApp,
    fromFavourite: Boolean,
    dragState: LauncherDragState,
    onPressChange: (Boolean) -> Unit,
    onTap: () -> Unit,
    onShowMenu: (DraggedItem, Offset) -> Unit,
    onDrop: (DraggedItem, Offset) -> Unit
): Modifier = composed {
    val view = LocalView.current
    var cellRoot by remember { mutableStateOf(Offset.Zero) }
    var lastHoverState by remember { mutableStateOf<Any?>(null) }

    this
        .onGloballyPositioned { cellRoot = it.positionInRoot() }
        .pointerInput(app.componentKey, fromFavourite, view) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                onPressChange(true)
                lastHoverState = null
                try {
                    var longPressed = false
                    val up = try {
                        withTimeout(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation()
                        }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        longPressed = true
                        null
                    }

                    if (!longPressed) {
                        // Released (tap) or the pager consumed the move (scroll) before the timeout.
                        if (up != null) {
                            up.consume()
                            onTap()
                        }
                        return@awaitEachGesture
                    }

                    HapticUtils.performDragStart(view)
                    var dragging = false
                    val completed = drag(down.id) { change ->
                        if (!dragging) {
                            dragging = true
                            dragState.dragged = DraggedItem(app, fromFavourite)
                        }
                        dragState.position = cellRoot + change.position
                        change.consume()

                        // Check if hovering over a new drop zone and provide feedback
                        val currentPosition = dragState.position
                        val dockBounds = dragState.dockBounds
                        val currentHoverState = when {
                            dockBounds != null && dockBounds.contains(currentPosition) -> "dock"
                            else -> {
                                dragState.pageBounds.entries.firstOrNull { (_, bounds) ->
                                    bounds.contains(currentPosition)
                                }?.key
                            }
                        }
                        if (currentHoverState != null && currentHoverState != lastHoverState) {
                            HapticUtils.performHoverFeedback(view)
                            lastHoverState = currentHoverState
                        }
                    }

                    if (dragging) {
                        val item = dragState.dragged
                        val dropPosition = dragState.position
                        dragState.dragged = null
                        if (completed && item != null) {
                            onDrop(item, dropPosition)
                            HapticUtils.performDropSuccess(view)
                        } else {
                            HapticUtils.performDropCancel(view)
                        }
                    } else {
                        // Long-pressed without moving: open the context menu at the press point.
                        onShowMenu(DraggedItem(app, fromFavourite), cellRoot + down.position)
                    }
                } finally {
                    onPressChange(false)
                }
            }
        }
}

fun Modifier.dockDropTarget(dragState: LauncherDragState): Modifier =
    this.onGloballyPositioned { dragState.dockBounds = it.boundsInRoot() }

@Composable
fun DragGhost(
    dragState: LauncherDragState,
    iconSize: Dp,
    content: @Composable (HomeApp) -> Unit
) {
    val item = dragState.dragged ?: return
    val half = with(LocalDensity.current) { iconSize.toPx() / 2f }
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationX = dragState.position.x - half
                    translationY = dragState.position.y - (half * 2)
                    scaleX = 1.1f
                    scaleY = 1.1f
                    alpha = 0.95f
                }
                .size(iconSize)
        ) {
            content(item.app)
        }
    }
}
