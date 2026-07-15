// SPDX-FileCopyrightText: 2026 A'zamxo'ja Iskandarxo'jayev <aiskandarxojayev@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only

package uz.m1nex.nolaglauncher.ui.screens.launcher

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uz.m1nex.nolaglauncher.domain.model.GridConfig
import uz.m1nex.nolaglauncher.domain.model.HomeApp
import uz.m1nex.nolaglauncher.domain.model.HomeGrid
import uz.m1nex.nolaglauncher.ui.theme.LauncherTokens
import uz.m1nex.nolaglauncher.utils.openAppSettings
import uz.m1nex.nolaglauncher.utils.uninstallApp

private val GhostIconSize = 64.dp
private val DockSlotWidth = 72.dp

private data class AppMenuTarget(val item: DraggedItem, val anchor: Offset)

@Composable
fun LauncherScreen(viewModel: LauncherViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(modifier = Modifier.fillMaxSize(), containerColor = Color.Transparent) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center
        ) {
            when (val current = state) {
                is LauncherContract.State.Loading -> CircularProgressIndicator()
                is LauncherContract.State.Ready -> ReadyContent(
                    state = current,
                    loadIcon = viewModel::loadIcon,
                    onIntent = viewModel::onIntent
                )
            }
        }
    }
}

@Composable
private fun ReadyContent(
    state: LauncherContract.State.Ready,
    loadIcon: suspend (HomeApp) -> ImageBitmap?,
    onIntent: (LauncherContract.Intent) -> Unit
) {
    val dragState = rememberLauncherDragState()
    val pageCount = 1 + state.pages.size
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var menuTarget by remember { mutableStateOf<AppMenuTarget?>(null) }
    val onRequestMenu: (DraggedItem, Offset) -> Unit = { item, anchor ->
        menuTarget = AppMenuTarget(item, anchor)
    }
    BackHandler(enabled = menuTarget != null) { menuTarget = null }

    val onLaunch: (ComponentName) -> Unit = { onIntent(LauncherContract.Intent.LaunchApp(it)) }
    val onDrop: (DraggedItem, Offset) -> Unit = { item, position ->
        val dock = dragState.dockBounds
        when {
            dock != null && dock.contains(position) -> {
                val displayCount = state.favourites.size - if (item.fromFavourite) 1 else 0
                val index = dockInsertIndex(position.x, dock, displayCount)
                onIntent(LauncherContract.Intent.AddToFavouriteAt(item.app.componentKey, index))
            }
            else -> {
                val dataPage = pagerState.currentPage - 1
                if (dataPage >= 0) {
                    val pageRect = dragState.pageBounds[dataPage]
                    when {
                        pageRect != null && pageRect.contains(position) -> {
                            val cell = cellIndexIn(position, pageRect, state.grid)
                            onIntent(LauncherContract.Intent.MoveAppToCell(item.app.componentKey, dataPage, cell))
                        }
                        item.fromFavourite ->
                            onIntent(LauncherContract.Intent.RemoveFromFavourite(item.app.componentKey))
                    }
                }
            }
        }
    }

    // While an icon is held near the left/right edge, flip one page at a time so it can be
    // dropped onto another screen. The widget page (pager index 0) is skipped as a drop target.
    val edgeThresholdPx = with(LocalDensity.current) { 40.dp.toPx() }
    var contentBounds by remember { mutableStateOf<Rect?>(null) }
    val isDragging = dragState.dragged != null
    LaunchedEffect(isDragging) {
        if (!isDragging) return@LaunchedEffect
        while (true) {
            contentBounds?.let { bounds ->
                val x = dragState.position.x
                val page = pagerState.currentPage
                when {
                    x > bounds.right - edgeThresholdPx && page < pageCount - 1 ->
                        pagerState.animateScrollToPage(page + 1)

                    x < bounds.left + edgeThresholdPx && page > 1 ->
                        pagerState.animateScrollToPage(page - 1)
                }
            }
            delay(600)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { contentBounds = it.boundsInRoot() }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .systemGestureExclusion(),
                // Keep every page composed during a drag so the origin cell (which owns the drag
                // gesture) is never disposed when the pager flips across several screens.
                beyondViewportPageCount = if (isDragging) pageCount else 1
            ) { pagerIndex ->
                if (pagerIndex == 0) {
                    WidgetPage(modifier = Modifier.fillMaxSize())
                } else {
                    val dataPage = pagerIndex - 1
                    AppPage(
                        dataPage = dataPage,
                        apps = state.pages[dataPage],
                        grid = state.grid,
                        iconScale = state.iconScale,
                        loadIcon = loadIcon,
                        onLaunch = onLaunch,
                        dragState = dragState,
                        onRequestMenu = onRequestMenu,
                        onDrop = onDrop
                    )
                }
            }

            PagerDots(
                pageCount = pageCount,
                currentPage = pagerState.currentPage,
                onDotClick = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
            )

            FavouriteDock(
                favourites = state.favourites,
                iconScale = state.iconScale,
                loadIcon = loadIcon,
                onLaunch = onLaunch,
                dragState = dragState,
                onRequestMenu = onRequestMenu,
                onDrop = onDrop
            )
        }

        DragGhost(dragState = dragState, iconSize = GhostIconSize) { app ->
            AppIcon(app = app, loadIcon = loadIcon, modifier = Modifier.fillMaxSize())
        }

        menuTarget?.let { target ->
            AppContextMenu(
                target = target,
                bounds = contentBounds,
                canAddFavourite = state.favourites.size < HomeGrid.MAX_FAVOURITES,
                onAppInfo = {
                    context.openAppSettings(target.item.app.packageName)
                    menuTarget = null
                },
                onToggleFavourite = {
                    val app = target.item.app
                    if (target.item.fromFavourite) {
                        onIntent(LauncherContract.Intent.RemoveFromFavourite(app.componentKey))
                    } else {
                        onIntent(LauncherContract.Intent.AddToFavouriteAt(app.componentKey, state.favourites.size))
                    }
                    menuTarget = null
                },
                onUninstall = {
                    context.uninstallApp(target.item.app.packageName)
                    menuTarget = null
                },
                onDismiss = { menuTarget = null }
            )
        }
    }
}

@Composable
private fun AppPage(
    dataPage: Int,
    apps: List<HomeApp>,
    grid: GridConfig,
    iconScale: Float,
    loadIcon: suspend (HomeApp) -> ImageBitmap?,
    onLaunch: (ComponentName) -> Unit,
    dragState: LauncherDragState,
    onRequestMenu: (DraggedItem, Offset) -> Unit,
    onDrop: (DraggedItem, Offset) -> Unit
) {
    val byPosition = remember(apps) { apps.associateBy { it.position } }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val hoveredCell: State<Int?> = remember(grid) {
        derivedStateOf {
            if (dragState.dragged == null) null
            else bounds?.let { hoveredCellIn(dragState.position, it, grid) }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(8.dp)
            .onGloballyPositioned {
                val rect = it.boundsInRoot()
                bounds = rect
                dragState.pageBounds[dataPage] = rect
            }
    ) {
        val cellWidth = maxWidth / grid.columns
        val cellHeight = maxHeight / grid.rows
        val totalCells = grid.rows * grid.columns

        HoverHighlight(hoveredCell = hoveredCell, grid = grid, cellWidth = cellWidth, cellHeight = cellHeight)

        LazyVerticalGrid(
            columns = GridCells.Fixed(grid.columns),
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = false
        ) {
            items(totalCells, key = { index -> byPosition[index]?.componentKey ?: "empty_$index" }) { index ->
                Box(
                    modifier = Modifier
                        .aspectRatio(cellWidth / cellHeight)
                        .fillMaxWidth()
                        .animateItem(),
                    contentAlignment = Alignment.Center
                ) {
                    byPosition[index]?.let { app ->
                        AppCell(
                            app = app,
                            fromFavourite = false,
                            iconScale = iconScale,
                            loadIcon = loadIcon,
                            onLaunch = onLaunch,
                            dragState = dragState,
                            onRequestMenu = onRequestMenu,
                            onDrop = onDrop
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HoverHighlight(
    hoveredCell: State<Int?>,
    grid: GridConfig,
    cellWidth: Dp,
    cellHeight: Dp
) {
    val index = hoveredCell.value
    var lastCell by remember { mutableStateOf(0) }
    if (index != null && index != lastCell) lastCell = index

    val alpha by animateFloatAsState(
        targetValue = if (index != null) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "hoverAlpha"
    )
    if (alpha == 0f) return

    val row = lastCell / grid.columns
    val column = lastCell % grid.columns
    val x by animateDpAsState(targetValue = cellWidth * column, label = "hoverX")
    val y by animateDpAsState(targetValue = cellHeight * row, label = "hoverY")
    Box(
        modifier = Modifier
            .offset(x = x, y = y)
            .size(width = cellWidth, height = cellHeight)
            .alpha(alpha)
            .padding(6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(LauncherTokens.CellHighlight)
    )
}

private sealed interface DockEntry {
    val key: Any
}

private data class DockApp(val app: HomeApp) : DockEntry {
    override val key: Any get() = app.componentKey
}

private data object DockGap : DockEntry {
    override val key: Any get() = "::dock-gap::"
}

@Composable
private fun FavouriteDock(
    favourites: List<HomeApp>,
    iconScale: Float,
    loadIcon: suspend (HomeApp) -> ImageBitmap?,
    onLaunch: (ComponentName) -> Unit,
    dragState: LauncherDragState,
    onRequestMenu: (DraggedItem, Offset) -> Unit,
    onDrop: (DraggedItem, Offset) -> Unit
) {
    val dragged = dragState.dragged
    val draggedFavouriteKey = if (dragged?.fromFavourite == true) dragged.app.componentKey else null
    val draggingFavourite = draggedFavouriteKey != null
    // Excludes the dragged favourite for placement math, but the dragged cell is never removed from
    // composition below (doing so would kill the gesture that owns the drag).
    val others = remember(favourites, draggedFavouriteKey) {
        if (draggingFavourite) favourites.filter { it.componentKey != draggedFavouriteKey } else favourites
    }
    val dockFull = !draggingFavourite && favourites.size >= HomeGrid.MAX_FAVOURITES
    val insertIndex = remember(others, dockFull) {
        derivedStateOf {
            if (dragState.dragged == null || dockFull) return@derivedStateOf null
            val dock = dragState.dockBounds ?: return@derivedStateOf null
            if (!dock.contains(dragState.position)) null
            else dockInsertIndex(dragState.position.x, dock, others.size)
        }
    }

    val dockHovered = dragged != null &&
        dragState.dockBounds?.contains(dragState.position) == true
    val dockBgAlpha by animateFloatAsState(
        targetValue = if (dockHovered) 0.26f else 0.14f,
        label = "dockBg"
    )
    val dockBorder by animateColorAsState(
        targetValue = if (dockHovered) LauncherTokens.OnWallpaper.copy(alpha = 0.5f) else Color.Transparent,
        label = "dockBorder"
    )

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(MaterialTheme.shapes.large)
            .background(Color.White.copy(alpha = dockBgAlpha))
            .border(1.dp, dockBorder, MaterialTheme.shapes.large)
            .dockDropTarget(dragState)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val gap = insertIndex.value
        val entries = buildList<DockEntry> {
            if (draggingFavourite) {
                val draggedApp = dragged!!.app
                val originalIndex = favourites.indexOfFirst { it.componentKey == draggedFavouriteKey }
                val insertAt = (gap ?: originalIndex).coerceIn(0, others.size)
                others.forEachIndexed { index, app ->
                    if (index == insertAt) add(DockApp(draggedApp))
                    add(DockApp(app))
                }
                if (insertAt >= others.size) add(DockApp(draggedApp))
            } else {
                others.forEachIndexed { index, app ->
                    if (gap == index) add(DockGap)
                    add(DockApp(app))
                }
                if (gap != null && gap >= others.size) add(DockGap)
            }
        }
        items(entries, key = { it.key }) { entry ->
            when (entry) {
                is DockGap -> Box(
                    modifier = Modifier
                        .width(DockSlotWidth)
                        .fillMaxHeight()
                        .animateItem()
                )

                is DockApp -> Box(
                    modifier = Modifier
                        .width(DockSlotWidth)
                        .fillMaxHeight()
                        .animateItem()
                ) {
                    AppCell(
                        app = entry.app,
                        fromFavourite = true,
                        iconScale = iconScale,
                        loadIcon = loadIcon,
                        onLaunch = onLaunch,
                        dragState = dragState,
                        onRequestMenu = onRequestMenu,
                        onDrop = onDrop
                    )
                }
            }
        }
    }
}

@Composable
private fun AppCell(
    app: HomeApp,
    fromFavourite: Boolean,
    iconScale: Float,
    loadIcon: suspend (HomeApp) -> ImageBitmap?,
    onLaunch: (ComponentName) -> Unit,
    dragState: LauncherDragState,
    onRequestMenu: (DraggedItem, Offset) -> Unit,
    onDrop: (DraggedItem, Offset) -> Unit
) {
    val isDragged = dragState.dragged?.app?.componentKey == app.componentKey
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "appCellPress"
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .draggableAppCell(
                app = app,
                fromFavourite = fromFavourite,
                dragState = dragState,
                onPressChange = { pressed = it },
                onTap = { onLaunch(app.componentName) },
                onShowMenu = onRequestMenu,
                onDrop = onDrop
            )
            .padding(4.dp)
            .alpha(if (isDragged) 0.3f else 1f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            AppIcon(
                app = app,
                loadIcon = loadIcon,
                modifier = Modifier
                    .fillMaxHeight(iconScale.coerceIn(0.2f, 1f))
                    .aspectRatio(1f)
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = app.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall.copy(
                color = LauncherTokens.OnWallpaper,
                shadow = LauncherTokens.LabelShadow
            )
        )
    }
}

@Composable
private fun AppIcon(
    app: HomeApp,
    loadIcon: suspend (HomeApp) -> ImageBitmap?,
    modifier: Modifier = Modifier
) {
    val icon by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = app.componentKey,
        key2 = app.lastUpdateTime
    ) {
        value = loadIcon(app)
    }
    val current = icon
    if (current != null) {
        Image(bitmap = current, contentDescription = app.label, modifier = modifier)
    } else {
        Box(modifier)
    }
}

@Composable
private fun PagerDots(
    pageCount: Int,
    currentPage: Int,
    onDotClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(pageCount) { index ->
            val selected = index == currentPage
            val dotWidth by animateDpAsState(
                targetValue = if (selected) 22.dp else 7.dp,
                label = "dotWidth"
            )
            val dotColor by animateColorAsState(
                targetValue = if (selected) LauncherTokens.DotSelected else LauncherTokens.DotUnselected,
                label = "dotColor"
            )
            Box(
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDotClick(index) }
                    .padding(horizontal = 5.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .height(7.dp)
                        .width(dotWidth)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
    }
}

@Composable
private fun AppContextMenu(
    target: AppMenuTarget,
    bounds: Rect?,
    canAddFavourite: Boolean,
    onAppInfo: () -> Unit,
    onToggleFavourite: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val menuWidth = 224.dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() }
    ) {
        Card(
            modifier = Modifier
                .width(menuWidth)
                .offset {
                    val b = bounds ?: return@offset IntOffset.Zero
                    val wPx = menuWidth.toPx()
                    val hPx = 220.dp.toPx()
                    val x = (target.anchor.x - b.left).coerceIn(0f, (b.width - wPx).coerceAtLeast(0f))
                    val y = (target.anchor.y - b.top).coerceIn(0f, (b.height - hPx).coerceAtLeast(0f))
                    IntOffset(x.toInt(), y.toInt())
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {},
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(
                    text = target.item.app.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                MenuRow(text = "App info", onClick = onAppInfo)
                MenuRow(
                    text = if (target.item.fromFavourite) "Remove from dock" else "Add to dock",
                    onClick = onToggleFavourite,
                    enabled = target.item.fromFavourite || canAddFavourite
                )
                MenuRow(text = "Uninstall", onClick = onUninstall)
            }
        }
    }
}

@Composable
private fun MenuRow(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        },
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    )
}
