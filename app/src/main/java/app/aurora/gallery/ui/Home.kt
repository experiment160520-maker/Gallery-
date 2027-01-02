package app.aurora.gallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aurora.gallery.AppState
import app.aurora.gallery.Screen
import app.aurora.gallery.core.*
import app.aurora.gallery.data.*
import coil3.compose.AsyncImage

private enum class Tab(val title: String, val glyph: Glyph) {
    HOME("Home", Glyph.HOME), PHOTOS("Photos", Glyph.PHOTOS), ALBUMS("Albums", Glyph.ALBUMS),
    VIDEOS("Videos", Glyph.VIDEOS), FAVORITES("Favorites", Glyph.FAVORITES), MORE("More", Glyph.MORE),
}

val Layouts = listOf(
    Triple("classic", "Classic", "Bottom bar and date timeline"),
    Triple("float", "Floating", "Large titles and a floating dock"),
    Triple("explorer", "Explorer", "Side rail and quick filters, like a file manager"),
    Triple("cinema", "Cinema", "A showcase home with big covers and rows"),
)

@Composable
fun MainScreen(session: Session) {
    val activity = LocalActivity.current
    val state = activity.state
    val actions = remember { Actions(activity, session) }
    var onboarded by remember { mutableStateOf(state.security.hasPin || !session.primary) }
    var skipped by remember { mutableStateOf(activity.getSharedPreferences("primary", 0).getBoolean("skippedPin", false)) }

    if (!onboarded && !skipped) {
        Onboarding(
            onDone = { onboarded = true },
            onSkip = {
                activity.getSharedPreferences("primary", 0).edit().putBoolean("skippedPin", true).apply()
                skipped = true
            },
        )
        return
    }
    if (session.primary && activity.permissionTick >= 0 && !activity.hasMediaAccess && !hasAllFiles) {
        PermissionScreen()
        return
    }
    // Pick up newly granted permissions.
    var hadAccess by remember { mutableStateOf(activity.hasMediaAccess to hasAllFiles) }
    LaunchedEffect(activity.permissionTick) {
        val now = activity.hasMediaAccess to hasAllFiles
        if (now != hadAccess) {
            hadAccess = now
            session.reload()
        }
    }

    val library by session.library.collectAsState()
    BackHandler(state.screens.isNotEmpty()) { state.pop() }

    Box(Modifier.fillMaxSize()) {
        val look = LocalLook.current
        // Keeps the chosen tab and scroll position while another screen is on top.
        val kept = rememberSaveableStateHolder()
        AnimatedContent(
            targetState = state.screens.lastOrNull(),
            transitionSpec = { screenTransition(look.theme, look.motion) },
            label = "screen",
        ) { screen ->
            if (screen == null) kept.SaveableStateProvider("home") { Home(actions, library) }
            else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))) {
                val key = when (screen) {
                    is Screen.AlbumView -> "album:${screen.bucketId}"
                    is Screen.Group -> "group:${screen.name}"
                    Screen.Videos, Screen.Favorites, Screen.Recent, Screen.Settings -> screen.toString()
                    is Screen.Files -> "dual"
                    else -> null
                }
                if (key == null) ScreenContent(actions, library, screen)
                else kept.SaveableStateProvider(key) { ScreenContent(actions, library, screen) }
            }
        }
        // File job progress can name files, so it is only ever shown in the main profile.
        if (session.primary) OpsBanner(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 84.dp))
        ActionDialogs(actions)
    }
}

@Composable
private fun ScreenContent(actions: Actions, library: Library, screen: Screen) {
    val state = actions.activity.state
    val primary = actions.session.primary
    val prefs = actions.session.prefs
    when (screen) {
        is Screen.Viewer -> ViewerScreen(actions, screen.items, screen.start)
        is Screen.Editor -> if (primary) EditorScreen(actions, screen.item)
        is Screen.AlbumView -> Page(screen.name, state) {
            val items = remember(library.items) { library.items.filter { it.bucketId == screen.bucketId } }
            Timeline(actions, items)
        }
        Screen.Videos -> Page("Videos", state) { Timeline(actions, remember(library.items) { library.items.filter { it.isVideo } }) }
        Screen.Favorites -> Page("Favorites", state) { FavoritesGrid(actions, library) }
        Screen.Recent -> Page("Recently viewed", state) {
            val items = remember(library.all, prefs.viewHistory.value) {
                val byId = library.all.associateBy { it.id }
                prefs.history().mapNotNull { byId[it] }
            }
            if (!prefs.keepViewHistory.value) Empty("Viewing history is off", "Turn it on in Privacy if you want this list.")
            else Timeline(actions, items, grouped = false)
        }
        Screen.Search -> SearchScreen(actions, library)
        Screen.Settings -> SettingsScreen(actions)
        Screen.Appearance -> AppearanceScreen(actions)
        // Security, vault and file tools do not exist in the decoy profile.
        Screen.Privacy -> if (primary) PrivacyScreen(actions)
        Screen.Security -> if (primary) SecurityScreen(actions)
        Screen.Decoy -> if (primary) DecoyScreen(actions)
        Screen.VaultHome -> if (primary) VaultScreen(actions)
        is Screen.Files -> if (primary) DualGalleryScreen(actions, screen.start)
        Screen.Trash -> if (primary) TrashScreen(actions)
        Screen.Duplicates -> if (primary) DuplicatesScreen(actions, library)
        Screen.Storage -> if (primary) StorageScreen(actions, library)
        Screen.Hidden -> if (primary) HiddenScreen(actions, library)
        is Screen.Group -> Page(screen.name, state) {
            val albums = library.albums.filter { prefs.groupOf(it.id) == screen.name }
            if (albums.isEmpty()) Empty("No albums in this group")
            else LazyVerticalGrid(
                GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { items(albums, key = { it.id }) { AlbumCard(actions, it) } }
        }
    }
}

/** A screen with a back button and title. */
@Composable
fun Page(title: String, state: AppState, trailing: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ state.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            trailing()
        }
        content()
    }
}

@Composable
fun Empty(title: String, detail: String = "") {
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (detail.isNotEmpty()) Text(detail, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A grid over any list of items, with its own selection bar. */
@Composable
fun Timeline(
    actions: Actions,
    items: List<MediaItem>,
    grouped: Boolean = true,
    header: (@Composable () -> Unit)? = null,
    prepared: List<app.aurora.gallery.core.Row>? = null,
) {
    val prefs = actions.session.prefs
    val rows = prepared ?: remember(items, prefs.groupBy.value, prefs.sortBy.value) {
        MediaQueries.rows(items, prefs.sortBy.value, if (grouped) prefs.groupBy.value else GroupBy.NONE)
    }
    Column {
        SelectionBar(actions, items)
        if (items.isEmpty() && header == null) Empty("Nothing here yet")
        else MediaGrid(actions, rows, { actions.activity.state.push(Screen.Viewer(items, it)) }, header = header, onRefresh = { actions.session.reload() })
    }
}

@Composable
private fun FavoritesGrid(actions: Actions, library: Library) {
    val favorites = actions.session.prefs.favorites.value
    Timeline(actions, remember(library.items, favorites) { library.items.filter { it.id.toString() in favorites } })
}

@Composable
private fun Home(actions: Actions, library: Library) {
    val state = actions.activity.state
    val session = actions.session
    val layout = session.prefs.layout.value
    val tabs = if (layout == "cinema") listOf(Tab.ALBUMS, Tab.HOME, Tab.PHOTOS, Tab.FAVORITES, Tab.MORE)
    else listOf(Tab.ALBUMS, Tab.PHOTOS, Tab.VIDEOS, Tab.FAVORITES, Tab.MORE)
    var tabName by rememberSaveable(layout) { mutableStateOf(tabs.first().name) }
    val tab = tabs.firstOrNull { it.name == tabName } ?: tabs.first()
    val select: (Tab) -> Unit = {
        session.selected = emptySet()
        tabName = it.name
    }
    BackHandler(tab != tabs.first() && session.selected.isEmpty() && state.screens.isEmpty()) { select(tabs.first()) }

    val content: @Composable () -> Unit = {
        if (library.loading) Box(Modifier.fillMaxSize(), Alignment.Center) { Loader() }
        else when (tab) {
            Tab.HOME -> CinemaHome(actions, library)
            Tab.PHOTOS -> if (layout == "float") Timeline(actions, library.items, header = { BigTitle("Photos", "${library.items.size} items") }, prepared = library.rows)
            else Timeline(actions, library.items, prepared = library.rows)
            Tab.ALBUMS -> AlbumsGrid(actions, library)
            Tab.VIDEOS -> Timeline(actions, remember(library.items) { library.items.filter { it.isVideo } })
            Tab.FAVORITES -> FavoritesGrid(actions, library)
            Tab.MORE -> MoreMenu(actions)
        }
    }

    when (layout) {
        "explorer" -> Row(Modifier.fillMaxSize().systemBarsPadding()) {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = LocalLook.current.theme.surfaceAlpha)) {
                for (t in tabs) NavigationRailItem(tab == t, { select(t) }, { NavIcon(t) }, label = { Text(t.title) })
                if (session.primary) NavigationRailItem(false, { state.push(Screen.Files()) }, { Icon(icon(Glyph.FILES, LocalLook.current.theme.icons), null) }, label = { Text("Dual") })
            }
            Column(Modifier.weight(1f)) {
                TopRow(actions, tab.title)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    QuickChips(actions, library)
                }
                content()
            }
        }
        "float" -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
            Column {
                TopRow(actions, "")
                content()
            }
            FloatingDock(tabs, tab, select, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 10.dp))
        }
        else -> Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = { Box(Modifier.statusBarsPadding()) { TopRow(actions, if (tab == Tab.HOME) "Gallery" else tab.title) } },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = LocalLook.current.theme.surfaceAlpha)) {
                    for (t in tabs) NavigationBarItem(tab == t, { select(t) }, { NavIcon(t) }, label = { Text(t.title, maxLines = 1) })
                }
            },
        ) { padding -> Box(Modifier.padding(padding)) { content() } }
    }
}

@Composable
private fun NavIcon(tab: Tab) = Icon(icon(tab.glyph, LocalLook.current.theme.icons), null)

@Composable
private fun TopRow(actions: Actions, title: String) {
    val prefs = actions.session.prefs
    val state = actions.activity.state
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        IconButton({ state.push(Screen.Search) }) { Icon(Icons.Rounded.Search, "Search") }
        IconButton({ prefs.listView.value = !prefs.listView.value }) {
            Icon(if (prefs.listView.value) Icons.Rounded.GridView else Icons.Rounded.ViewList, "Switch grid or list")
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort and view") }
            DropdownMenu(menu, { menu = false }) {
                fun apply() {
                    menu = false
                    actions.session.refreshView()
                }
                for (s in SortBy.entries) DropdownMenuItem({ Text((if (prefs.sortBy.value == s) "● " else "") + s.label) }, { prefs.sortBy.value = s; apply() })
                DropdownMenuItem({ Text(if (prefs.ascending.value) "Order: oldest / A first" else "Order: newest / Z first") }, { prefs.ascending.value = !prefs.ascending.value; apply() })
                HorizontalDivider()
                for (g in GroupBy.entries) DropdownMenuItem({ Text((if (prefs.groupBy.value == g) "● " else "") + "Group: ${g.label}") }, { prefs.groupBy.value = g; apply() })
                HorizontalDivider()
                DropdownMenuItem({ Text("Bigger thumbnails") }, { prefs.columns.value = (prefs.columns.value - 1).coerceAtLeast(2) })
                DropdownMenuItem({ Text("Smaller thumbnails") }, { prefs.columns.value = (prefs.columns.value + 1).coerceAtMost(8) })
            }
        }
        if (actions.activity.state.security.appLock) IconButton({ state.lock() }) { Icon(Icons.Rounded.Lock, "Lock now") }
    }
}

@Composable
private fun BigTitle(title: String, subtitle: String) {
    Column(Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp)) {
        Text(title, style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FloatingDock(tabs: List<Tab>, tab: Tab, select: (Tab) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Panel(modifier) {
        Row(Modifier.padding(6.dp)) {
            for (t in tabs) {
                val active = t == tab
                val width by animateDpAsState(if (active) 108.dp else 52.dp, spring(dampingRatio = 0.65f), label = "dock")
                Row(
                    Modifier.width(width).height(48.dp).clip(LocalLook.current.theme.shape)
                        .background(if (active) colors.primary else Color.Transparent)
                        .clickable(role = Role.Tab) { select(t) }
                        .semantics { contentDescription = t.title },
                    Arrangement.Center, Alignment.CenterVertically,
                ) {
                    Icon(icon(t.glyph, LocalLook.current.theme.icons), null, tint = if (active) colors.onPrimary else colors.onSurface)
                    if (active) Text(" ${t.title}", color = colors.onPrimary, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun QuickChips(actions: Actions, library: Library) {
    var filter by remember { mutableStateOf<Filter?>(null) }
    for (f in listOf(Filter.CAMERA, Filter.SCREENSHOTS, Filter.DOWNLOADS, Filter.LARGE, Filter.RECENT, Filter.GIFS)) {
        AssistChip({ filter = f }, { Text(f.label) }, Modifier.padding(end = 6.dp))
    }
    filter?.let { f ->
        LaunchedEffect(f) {
            val favorites = actions.session.prefs.favoriteIds()
            val items = library.items.filter { MediaQueries.matches(it, f, favorites, System.currentTimeMillis()) }
            if (items.isEmpty()) actions.activity.toast("No ${f.label.lowercase()} found")
            else actions.activity.state.push(Screen.Viewer(items, 0))
            filter = null
        }
    }
}

@Composable
private fun CinemaHome(actions: Actions, library: Library) {
    val state = actions.activity.state
    val prefs = actions.session.prefs
    val favorites = prefs.favorites.value
    if (library.items.isEmpty()) return Empty("No photos or videos yet")
    val recent = remember(library.items) { library.items.sortedByDescending { it.dateMs }.take(30) }
    val loved = remember(library.items, favorites) { library.items.filter { it.id.toString() in favorites }.take(30) }
    val videos = remember(library.items) { library.items.filter { it.isVideo }.take(30) }

    @Composable
    fun Strip(title: String, items: List<MediaItem>, large: Boolean = false) {
        if (items.isEmpty()) return
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp, 18.dp, 16.dp, 8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items.size, key = { items[it].id }) { i ->
                AsyncImage(
                    model = Thumb(items[i], 384), imageLoader = actions.session.imageLoader,
                    contentDescription = items[i].name, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(if (large) 160.dp else 110.dp, if (large) 220.dp else 140.dp)
                        .clip(LocalLook.current.theme.shape).clickable { state.push(Screen.Viewer(items, i)) },
                )
            }
        }
    }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            val hero = recent.first()
            Box(
                Modifier.padding(12.dp).fillMaxWidth().height(300.dp).clip(LocalLook.current.theme.shape)
                    .clickable { state.push(Screen.Viewer(recent, 0)) },
            ) {
                AsyncImage(Thumb(hero, 1024), "Latest item", actions.session.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))))
                Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                    Text("Latest", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                    Text("${library.items.size} items · ${library.albums.size} albums", color = Color.White)
                }
            }
        }
        item { Strip("Recent", recent.drop(1), large = true) }
        item { Strip("Favorites", loved) }
        item { Strip("Videos", videos) }
        item {
            Text("Albums", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp, 18.dp, 16.dp, 8.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(library.albums, key = { it.id }) { AlbumCard(actions, it, Modifier.width(150.dp)) }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AlbumCard(actions: Actions, album: Album, modifier: Modifier = Modifier) {
    val state = actions.activity.state
    val prefs = actions.session.prefs
    var menu by remember { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(false) }
    Box(modifier) {
        Panel(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = { state.push(Screen.AlbumView(album.id, album.name)) },
                onLongClick = { menu = true },
            ),
        ) {
            AsyncImage(
                Thumb(album.cover, 384), "Album ${album.name}", actions.session.imageLoader,
                Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop,
            )
            Column(Modifier.padding(10.dp)) {
                Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text("${album.count} · ${formatSize(album.size)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            val hidden = album.id in prefs.hiddenAlbums.value
            if (actions.session.primary) DropdownMenuItem({ Text(if (hidden) "Unhide album" else "Hide album") }, {
                menu = false
                prefs.hiddenAlbums.value = if (hidden) prefs.hiddenAlbums.value - album.id else prefs.hiddenAlbums.value + album.id
                actions.session.refreshView()
            })
            if (actions.session.primary) {
                DropdownMenuItem({ Text("Add to group") }, { menu = false; grouping = true })
                if (prefs.groupOf(album.id) != null) DropdownMenuItem({ Text("Remove from group") }, {
                    menu = false
                    prefs.setGroup(album.id, null)
                })
                DropdownMenuItem({ Text(if (album.id in prefs.lockedAlbums.value) "Remove album lock" else "Lock album") }, {
                    menu = false
                    if (!state.security.hasPin) actions.activity.toast("Create a PIN first, under Settings")
                    else if (album.id in prefs.lockedAlbums.value) {
                        prefs.lockedAlbums.value = prefs.lockedAlbums.value - album.id
                        actions.session.refreshView()
                    } else {
                        prefs.lockedAlbums.value = prefs.lockedAlbums.value + album.id
                        actions.session.relockAlbums()
                        actions.session.refreshView()
                        actions.activity.toast("Locked. It now needs your PIN in this app.")
                    }
                })
            }
            DropdownMenuItem({ Text("Select everything inside") }, {
                menu = false
                state.push(Screen.AlbumView(album.id, album.name))
                actions.session.selected = actions.session.library.value.items.filter { it.bucketId == album.id }.mapTo(HashSet()) { it.id }
            })
            DropdownMenuItem({ Text("Details") }, {
                menu = false
                actions.activity.toast("${album.relativePath.ifEmpty { album.name }} — ${album.count} items, ${formatSize(album.size)}")
            })
            if (actions.session.primary && hasAllFiles && album.cover.path.isNotEmpty()) DropdownMenuItem({ Text("Open in dual gallery") }, {
                menu = false
                state.push(Screen.Files(java.io.File(album.cover.path).parentFile))
            })
        }
    }
    if (grouping) GroupDialog(actions, album.id) { grouping = false }
}

/** A locked album shows its name only: no cover, no count. */
@Composable
private fun LockedCard(actions: Actions, album: Album) {
    var asking by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth().clickable { asking = true }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), Alignment.Center) {
            Icon(Icons.Rounded.Lock, "Locked album ${album.name}", Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.padding(10.dp)) {
            Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text("Locked", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (asking) PinCheck(actions, "Open ${album.name}", { asking = false }) {
        asking = false
        actions.session.unlockAlbum(album.id)
        actions.activity.state.push(Screen.AlbumView(album.id, album.name))
    }
}

@Composable
private fun GroupCard(actions: Actions, name: String, albums: List<Album>) {
    Panel(Modifier.fillMaxWidth().clickable { actions.activity.state.push(Screen.Group(name)) }) {
        AsyncImage(
            Thumb(albums.maxBy { it.newest }.cover, 384), "Group $name", actions.session.imageLoader,
            Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop,
        )
        Column(Modifier.padding(10.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text("${albums.size} albums", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AlbumsGrid(actions: Actions, library: Library) {
    val prefs = actions.session.prefs
    var query by remember { mutableStateOf("") }
    val sort = prefs.albumSort.value
    val albums = remember(library.albums, query, sort) {
        val found = library.albums.filter { it.name.contains(query, ignoreCase = true) }
        when (sort) {
            1 -> found.sortedBy { it.name.lowercase() }
            2 -> found.sortedByDescending { it.count }
            3 -> found.sortedByDescending { it.size }
            else -> found.sortedByDescending { it.newest }
        }
    }
    var creating by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, label = { Text("Search albums") })
            TextButton({ prefs.albumSort.value = (sort + 1) % 4 }) { Text(listOf("Newest", "Name", "Count", "Size")[sort.coerceIn(0, 3)]) }
            if (actions.session.primary) IconButton({ creating = true }) { Icon(Icons.Rounded.CreateNewFolder, "New album") }
        }
        // Searching looks through every album; otherwise grouped albums sit inside their group.
        val grouped = if (query.isNotEmpty()) emptyMap() else albums.filter { prefs.groupOf(it.id) != null }.groupBy { prefs.groupOf(it.id)!! }
        val loose = if (query.isNotEmpty()) albums else albums.filter { prefs.groupOf(it.id) == null }
        val locked = library.locked.filter { it.name.contains(query, ignoreCase = true) }
        if (albums.isEmpty() && locked.isEmpty()) Empty("No albums")
        else LazyVerticalGrid(
            GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(grouped.keys.sortedBy { it.lowercase() }, key = { "group $it" }) { GroupCard(actions, it, grouped.getValue(it)) }
            items(loose, key = { it.id }) { AlbumCard(actions, it) }
            items(locked, key = { "locked ${it.id}" }) { LockedCard(actions, it) }
        }
    }
    // An Android album exists once it holds a file, so creating one means choosing what goes in it.
    if (creating) AlertDialog(
        onDismissRequest = { creating = false },
        title = { Text("New album") },
        text = { Text("Select photos or videos first, then tap Copy or Move and choose “New album” or “New folder”. Android albums appear once they contain something.") },
        confirmButton = { TextButton({ creating = false }) { Text("OK") } },
    )
}

@Composable
private fun MoreMenu(actions: Actions) {
    val state = actions.activity.state
    val primary = actions.session.primary

    @Composable
    fun Entry(title: String, detail: String, glyph: androidx.compose.ui.graphics.vector.ImageVector, screen: Screen) {
        Panel(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable { state.push(screen) }) {
            ListItem(
                headlineContent = { Text(title) },
                supportingContent = { Text(detail) },
                leadingContent = { Icon(glyph, null, tint = MaterialTheme.colorScheme.primary) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
        Entry("Search", "Name, date, folder, type", Icons.Rounded.Search, Screen.Search)
        Entry("Videos", "All videos", Icons.Rounded.Movie, Screen.Videos)
        if (primary) {
            Entry("Private vault", "Encrypted photos and videos", Icons.Rounded.EnhancedEncryption, Screen.VaultHome)
            Entry("Dual gallery", "Two galleries at once: move and copy between them", Icons.Rounded.VerticalSplit, Screen.Files())
            Entry("Trash", "Restore or permanently delete", Icons.Rounded.DeleteOutline, Screen.Trash)
            Entry("Duplicate and similar photos", "Find, inspect, then decide", Icons.Rounded.FileCopy, Screen.Duplicates)
            Entry("Storage", "What is using your space", Icons.Rounded.PieChart, Screen.Storage)
            Entry("Recently viewed", "Only if you turn history on", Icons.Rounded.History, Screen.Recent)
            Entry("Hidden albums", "Albums removed from normal browsing", Icons.Rounded.VisibilityOff, Screen.Hidden)
        }
        Entry("Themes and layout", "Look, motion and navigation style", Icons.Rounded.Palette, Screen.Appearance)
        Entry("Settings", if (primary) "Privacy, security and playback" else "Viewing and playback", Icons.Rounded.Settings, Screen.Settings)
    }
}

/** Progress and result of the running file job. */
@Composable
fun OpsBanner(modifier: Modifier = Modifier) {
    val status by OpsCenter.status.collectAsState()
    val current = status ?: return
    var details by remember(current.finished) { mutableStateOf(false) }
    Panel(modifier.padding(12.dp).fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(current.finished ?: "${current.title} ${current.done} of ${current.total}", style = MaterialTheme.typography.titleSmall)
            if (current.finished == null) {
                if (current.total > 0) LinearProgressIndicator({ current.done.toFloat() / current.total }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Text(current.current, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodySmall)
                TextButton({ OpsCenter.cancel() }) { Text("Stop") }
            } else {
                if (details) current.problems.take(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row {
                    if (current.problems.isNotEmpty()) TextButton({ details = !details }) { Text("Details (${current.problems.size})") }
                    TextButton({ OpsCenter.dismiss() }) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun PermissionScreen() {
    val activity = LocalActivity.current
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("Allow access to your photos", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text("The gallery reads photos and videos on this phone. It has no internet permission, so it cannot upload them.", textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        ActionButton("Allow", { activity.requestMediaAccess() })
        TextButton({ activity.openAppSettings() }) { Text("Already refused? Open app settings") }
    }
}

@Composable
private fun Onboarding(onDone: () -> Unit, onSkip: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        if (creating) CreatePinFlow(onDone)
        else Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Welcome to Aurora Gallery", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text("Everything stays on your phone. A PIN locks the app and turns on the private vault and decoy gallery.", textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            ActionButton("Create a PIN", { creating = true })
            TextButton(onSkip) { Text("Use without a PIN for now") }
        }
    }
}
