package app.aurora.gallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.aurora.gallery.core.*
import app.aurora.gallery.data.Thumb
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt

private fun LazyGridState.indexAt(position: Offset): Int? = layoutInfo.visibleItemsInfo.firstOrNull { info ->
    position.x >= info.offset.x && position.x < info.offset.x + info.size.width &&
        position.y >= info.offset.y && position.y < info.offset.y + info.size.height
}?.index

/**
 * The timeline grid. Long-press starts selecting; keep your finger down and drag to select a range.
 * Pinch to change the number of columns. Works the same for 100 or 100,000 items.
 */
@Composable
fun MediaGrid(
    actions: Actions,
    rows: List<Row>,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    header: (@Composable () -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
) {
    val session = actions.session
    val prefs = session.prefs
    val theme = LocalLook.current.theme
    val haptics = LocalHapticFeedback.current
    val scrolling = LocalScrolling.current
    val list = prefs.listView.value
    val columns = if (list) 1 else prefs.columns.value.coerceIn(2, 8)
    val favorites = remember(prefs.favorites.value) { prefs.favoriteIds() }
    val order = remember(rows) { rows.mapNotNull { (it as? Row.Cell)?.item?.id } }
    val latestRows by rememberUpdatedState(rows)
    val latestOrder by rememberUpdatedState(order)
    val headerCount = if (header != null) 1 else 0
    var autoScroll by remember { mutableFloatStateOf(0f) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(state.isScrollInProgress) { scrolling.value = state.isScrollInProgress }
    DisposableEffect(Unit) { onDispose { scrolling.value = false } }
    LaunchedEffect(autoScroll) {
        while (autoScroll != 0f) {
            state.scrollBy(autoScroll)
            delay(16)
        }
    }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            onRefresh?.invoke()
            delay(700)
            refreshing = false
        }
    }
    BackHandler(session.selected.isNotEmpty()) { session.selected = emptySet() }

    val grid: @Composable () -> Unit = {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            horizontalArrangement = Arrangement.spacedBy(theme.thumbGap),
            verticalArrangement = Arrangement.spacedBy(theme.thumbGap),
            contentPadding = PaddingValues(start = theme.thumbGap, end = theme.thumbGap, bottom = 96.dp),
            modifier = Modifier.fillMaxSize().testTag("grid")
                .pointerInput(Unit) {
                    // Two-finger pinch changes the grid size.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var zoom = 1f
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                zoom *= event.calculateZoom()
                                if (zoom > 1.25f || zoom < 0.8f) {
                                    prefs.columns.value = (prefs.columns.value + if (zoom > 1f) -1 else 1).coerceIn(2, 8)
                                    zoom = 1f
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(Unit) {
                    var anchor = -1
                    var last = -1
                    var base = emptySet<Long>()
                    fun cellAt(position: Offset): Row.Cell? =
                        state.indexAt(position)?.let { latestRows.getOrNull(it - headerCount) as? Row.Cell }
                    detectDragGesturesAfterLongPress(
                        onDragStart = { position ->
                            cellAt(position)?.let { cell ->
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                anchor = cell.index
                                last = cell.index
                                base = session.selected
                                session.selected = base + cell.item.id
                            }
                        },
                        onDrag = { change, _ ->
                            if (anchor >= 0) {
                                val edge = 120.dp.toPx()
                                autoScroll = when {
                                    change.position.y < edge -> -28f
                                    change.position.y > size.height - edge -> 28f
                                    else -> 0f
                                }
                                cellAt(change.position)?.takeIf { it.index != last }?.let {
                                    last = it.index
                                    session.selected = Selection.range(latestOrder, base, anchor, it.index, true)
                                }
                            }
                        },
                        onDragEnd = { anchor = -1; autoScroll = 0f },
                        onDragCancel = { anchor = -1; autoScroll = 0f },
                    )
                },
        ) {
            if (header != null) item(key = "top", span = { GridItemSpan(maxLineSpan) }) { header() }
            items(
                count = rows.size,
                key = { i -> when (val row = rows[i]) { is Row.Header -> "h${row.title}$i"; is Row.Cell -> row.item.id } },
                span = { i -> GridItemSpan(if (rows[i] is Row.Header) maxLineSpan else 1) },
                contentType = { i -> rows[i] is Row.Header },
            ) { i ->
                when (val row = rows[i]) {
                    is Row.Header -> Row(
                        Modifier.fillMaxWidth().clickable(enabled = session.selected.isNotEmpty()) {
                            session.selected = Selection.toggleGroup(session.selected, row.ids)
                        }.padding(start = 12.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton({ session.selected = Selection.toggleGroup(session.selected, row.ids) }, Modifier.size(40.dp)) {
                            Icon(
                                if (session.selected.isNotEmpty() && row.ids.all { it in session.selected }) Icons.Rounded.CheckCircle
                                else Icons.Rounded.RadioButtonUnchecked,
                                "Select this date", tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            )
                        }
                    }
                    is Row.Cell -> MediaCell(
                        actions, row.item,
                        favorite = row.item.id in favorites,
                        list = list,
                        px = if (columns <= 2) 720 else if (columns <= 3) 512 else if (columns <= 5) 384 else 256,
                        onClick = {
                            if (session.selected.isNotEmpty()) session.selected = Selection.toggle(session.selected, row.item.id)
                            else onOpen(row.index)
                        },
                    )
                }
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        if (onRefresh != null) PullToRefreshBox(refreshing, { refreshing = true }) { grid() } else grid()
        FastScroller(state, rows, headerCount, Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun MediaCell(actions: Actions, item: MediaItem, favorite: Boolean, list: Boolean, px: Int, onClick: () -> Unit) {
    val session = actions.session
    val theme = LocalLook.current.theme
    val selecting by remember { derivedStateOf { session.selected.isNotEmpty() } }
    val selected by remember(item.id) { derivedStateOf { item.id in session.selected } }
    val locale = LocalConfiguration.current.locales[0]
    val scale by animateFloatAsState(if (selected) 0.84f else 1f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "select")
    val colors = MaterialTheme.colorScheme
    val description = "${if (item.isVideo) "Video" else "Photo"} ${item.name}"

    @Composable
    fun Picture(modifier: Modifier) {
        Box(
            modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            }.clip(theme.thumbShape).background(colors.surfaceVariant.copy(alpha = 0.6f))
                .then(if (selected) Modifier.border(3.dp, Brush.sweepGradient(listOf(colors.primary, colors.secondary, colors.primary)), theme.thumbShape) else Modifier),
        ) {
            if (item.isVideo) Icon(Icons.Rounded.Movie, null, Modifier.align(Alignment.Center).size(32.dp), tint = colors.onSurfaceVariant)
            AsyncImage(
                model = Thumb(item, px),
                imageLoader = session.imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (item.isVideo || item.isGif) Text(
                if (item.isGif) "GIF" else "▶ ${if (item.durationMs > 0) formatDuration(item.durationMs) else ""}",
                color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                    .background(Color.Black.copy(alpha = 0.55f), theme.thumbShape).padding(horizontal = 5.dp, vertical = 2.dp),
            )
            if (favorite) Icon(Icons.Rounded.Favorite, "Favorite", Modifier.align(Alignment.BottomEnd).padding(5.dp).size(16.dp), tint = Color.White)
            if (selecting) Icon(
                if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                null, Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp),
                tint = if (selected) colors.primary else Color.White.copy(alpha = 0.85f),
            )
        }
    }

    val touch = Modifier.clickable(onClick = onClick).semantics {
        contentDescription = description
        this.selected = selected
    }
    if (list) Row(touch.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(Modifier.size(68.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                "${formatSize(item.size)} · ${item.bucketName} · " + SimpleDateFormat("d MMM yyyy", locale).format(Date(item.dateMs)),
                style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
    } else Picture(touch.fillMaxWidth().aspectRatio(1f))
}

/** A draggable handle that jumps through very large libraries, showing the date you are at. */
@Composable
private fun FastScroller(state: LazyGridState, rows: List<Row>, headerCount: Int, modifier: Modifier) {
    if (rows.size < 80) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    val position by remember(rows.size) {
        derivedStateOf { state.firstVisibleItemIndex.toFloat() / (rows.size + headerCount).coerceAtLeast(1) }
    }
    val latest by rememberUpdatedState(rows)
    val locale = LocalConfiguration.current.locales[0]
    BoxWithConstraints(modifier.fillMaxHeight().padding(vertical = 8.dp).width(if (dragging) 200.dp else 28.dp)) {
        val track = constraints.maxHeight.toFloat()
        val thumb = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
        val shown = if (dragging) fraction else position
        if (dragging) {
            val row = rows.getOrNull((fraction * rows.size).toInt().coerceIn(0, rows.lastIndex))
            val item = (row as? Row.Cell)?.item
            val label = if (row is Row.Header) row.title
            else item?.let { SimpleDateFormat("MMM yyyy", locale).format(Date(it.dateMs)) }.orEmpty()
            Text(
                label, color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.offset { IntOffset(0, (shown * (track - thumb)).roundToInt()) }
                    .background(MaterialTheme.colorScheme.primary, LocalLook.current.theme.shape).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (shown * (track - thumb)).roundToInt()) }
                .size(28.dp, 52.dp)
                .semantics { contentDescription = "Fast scroll" }
                .pointerInput(track) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true; fraction = position },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        fraction = (fraction + amount / (track - thumb)).coerceIn(0f, 1f)
                        val target = (fraction * latest.size).toInt().coerceIn(0, latest.lastIndex)
                        scope.launch { state.scrollToItem(target) }
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(Modifier.size(if (dragging) 10.dp else 6.dp, 52.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), LocalLook.current.theme.shape))
        }
    }
}

/** Top bar shown while selecting: many ways to select, and every batch action. */
@Composable
fun SelectionBar(actions: Actions, visible: List<MediaItem>) {
    val session = actions.session
    val scope = rememberCoroutineScope()
    AnimatedVisibility(session.selected.isNotEmpty(), enter = slideInVertically { -it }, exit = slideOutVertically { -it }) {
        val selected = session.selected
        val items = remember(selected, visible) { visible.filter { it.id in selected } }
        var menu by remember { mutableStateOf(false) }
        var more by remember { mutableStateOf(false) }
        Panel(Modifier.fillMaxWidth().padding(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ session.selected = emptySet() }) { Icon(Icons.Rounded.Close, "Stop selecting") }
                Column(Modifier.weight(1f)) {
                    Text("${items.size} selected", style = MaterialTheme.typography.titleMedium)
                    Text(formatSize(items.sumOf { it.size }), style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ session.selected = selected + visible.map { it.id } }) { Icon(Icons.Rounded.SelectAll, "Select all") }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Rounded.Checklist, "More ways to select") }
                    DropdownMenu(menu, { menu = false }) {
                        fun choose(label: String, pick: () -> Set<Long>) = @Composable {
                            DropdownMenuItem({ Text(label) }, { menu = false; session.selected = pick() })
                        }
                        choose("Invert selection") { Selection.invert(visible.map { it.id }, selected) }()
                        choose("Fill between first and last") { Selection.fillRange(visible.map { it.id }, selected) }()
                        choose("All photos") { visible.filter { !it.isVideo }.mapTo(HashSet()) { it.id } }()
                        choose("All videos") { visible.filter { it.isVideo }.mapTo(HashSet()) { it.id } }()
                        choose("All large files") { visible.filter { it.size >= MediaQueries.LARGE_BYTES }.mapTo(HashSet()) { it.id } }()
                        choose("Same albums as selected") {
                            val buckets = items.mapTo(HashSet()) { it.bucketId }
                            visible.filter { it.bucketId in buckets }.mapTo(HashSet()) { it.id }
                        }()
                        choose("Everything older than selected") {
                            val oldest = items.minOfOrNull { it.dateMs } ?: 0
                            selected + visible.filter { it.dateMs <= oldest }.map { it.id }
                        }()
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton({ scope.launch { actions.share(items) } }) { Icon(Icons.Rounded.Share, "Share") }
                IconButton({ actions.favorite(items) }) { Icon(Icons.Rounded.Favorite, "Favorite or unfavorite") }
                if (session.primary) {
                    IconButton({ actions.ask = Ask.Transfer(items, true) }) { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, "Move") }
                    IconButton({ actions.ask = Ask.Transfer(items, false) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                    IconButton({ actions.ask = Ask.Delete(items) }) { Icon(Icons.Rounded.Delete, "Move to Trash") }
                    Box {
                        IconButton({ more = true }) { Icon(Icons.Rounded.MoreVert, "More actions") }
                        DropdownMenu(more, { more = false }) {
                            if (actions.activity.state.security.hasPin) DropdownMenuItem({ Text("Add to private vault") }, { more = false; actions.ask = Ask.ToVault(items) })
                            if (items.size == 1) DropdownMenuItem({ Text("Rename") }, { more = false; actions.ask = Ask.Rename(items[0]) })
                            if (items.size == 1) DropdownMenuItem({ Text("Use as album cover") }, {
                                more = false
                                session.prefs.setCover(items[0].bucketId, items[0].id)
                                session.refreshView()
                                session.selected = emptySet()
                            })
                            DropdownMenuItem({ Text("Share without location") }, { more = false; scope.launch { actions.share(items, true) } })
                            DropdownMenuItem({ Text("Tags") }, { more = false; actions.ask = Ask.Tag(items) })
                            if (items.size > 1) DropdownMenuItem({ Text("Rename all") }, { more = false; actions.ask = Ask.RenameMany(items) })
                            if (items.size in 2..MAX_COLLAGE && items.none { it.isVideo }) {
                                DropdownMenuItem({ Text("Make collage") }, { more = false; actions.ask = Ask.Collage(items) })
                            }
                            if (items.size in 2..MAX_GIF_PHOTOS && items.none { it.isVideo }) {
                                DropdownMenuItem({ Text("Make GIF") }, { more = false; actions.ask = Ask.Gif(items) })
                            }
                        }
                    }
                }
            }
        }
    }
}
