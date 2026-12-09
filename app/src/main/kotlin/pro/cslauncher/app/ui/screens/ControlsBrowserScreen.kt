package pro.cslauncher.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.app.controls.ControlItem
import pro.cslauncher.app.controls.ControlsApiException
import pro.cslauncher.app.controls.ControlsApiKey
import pro.cslauncher.app.controls.ControlsBrowser
import pro.cslauncher.app.controls.ControlsBrowserClient
import pro.cslauncher.app.controls.ControlsCatalogCache
import pro.cslauncher.app.controls.ControlsPackImporter
import pro.cslauncher.app.controls.CreatorProfile
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface BrowserRoute {
    data object Browse : BrowserRoute
    data class Detail(val control: ControlItem) : BrowserRoute
    data class Profile(val username: String) : BrowserRoute
}

private enum class SortMode(val label: String) {
    TRENDING("Trending"), DOWNLOADS("Most downloaded"), RATING("Highest rated"), NEWEST("Newest")
}

/** Which body the browse screen shows; switching between them is cross-faded. */
private enum class BrowseBody { LOADING, EMPTY, GRID }

private const val PAGE_SIZE = 20

/**
 * CS Controls Browser: browse, search and download the control packs published on
 * https://control.craftstudios.site, then import them into the launcher's own `controlmap` folder.
 *
 * The creator name and profile link are shown on every card and on every detail page, as the API terms require.
 */
@Composable
fun ControlsBrowserScreen(vm: LauncherViewModel, onBack: () -> Unit, onOpenControls: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    var route by remember { mutableStateOf<BrowserRoute>(BrowserRoute.Browse) }
    var keyStamp by remember { mutableIntStateOf(0) }
    var keyDialog by remember { mutableStateOf(false) }
    val client = remember(keyStamp) { ControlsBrowserClient(Services.http, ControlsApiKey.effective()) }
    val hasKey = remember(keyStamp) { ControlsApiKey.effective() != null }

    when (val r = route) {
        BrowserRoute.Browse -> BrowsePane(
            vm = vm,
            client = client,
            hasKey = hasKey,
            keyStamp = keyStamp,
            onBack = onBack,
            onOpenKey = { keyDialog = true },
            onOpen = { route = BrowserRoute.Detail(it) },
            onProfile = { route = BrowserRoute.Profile(it) },
        )
        is BrowserRoute.Detail -> DetailPane(
            vm = vm,
            client = client,
            initial = r.control,
            onBack = { route = BrowserRoute.Browse },
            onProfile = { route = BrowserRoute.Profile(it) },
            onOpenKey = { keyDialog = true },
            onOpenControls = onOpenControls,
            browse = { openBrowser(ctx, vm, it) },
        )
        is BrowserRoute.Profile -> ProfilePane(
            vm = vm,
            client = client,
            username = r.username,
            onBack = { route = BrowserRoute.Browse },
            onOpen = { route = BrowserRoute.Detail(it) },
            onOpenKey = { keyDialog = true },
        )
    }

    if (keyDialog) {
        KeyDialog(vm, onDismiss = { keyDialog = false }, onSaved = { keyDialog = false; keyStamp++ })
    }
}

// ====================================================================== browse

@Composable
private fun BrowsePane(
    vm: LauncherViewModel,
    client: ControlsBrowserClient,
    hasKey: Boolean,
    keyStamp: Int,
    onBack: () -> Unit,
    onOpenKey: () -> Unit,
    onOpen: (ControlItem) -> Unit,
    onProfile: (String) -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var device by rememberSaveable { mutableStateOf<String?>(null) }
    var featured by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(SortMode.TRENDING) }
    var items by remember { mutableStateOf<List<ControlItem>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<ControlsApiException?>(null) }
    var endReached by remember { mutableStateOf(false) }
    var gen by remember { mutableIntStateOf(0) }
    var showingCache by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()

    BackHandler { onBack() }

    fun load(reset: Boolean) {
        if (loading && !reset) return
        val g = if (reset) ++gen else gen
        val offset = if (reset) 0 else items.size
        loading = true
        if (reset) { error = null; endReached = false }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { client.list(limit = PAGE_SIZE, offset = offset, category = category, featured = featured) }
            }
            if (g != gen) return@launch
            result.onSuccess { page ->
                val merged = if (reset) page.items else (items + page.items).distinctBy { it.id }
                items = merged
                total = page.total
                endReached = page.items.isEmpty() || merged.size >= page.total
                error = null
                showingCache = false
                // Only the unfiltered list is a full catalog; saving a filtered page would hide packs when offline.
                if (reset && category == null && !featured) {
                    withContext(Dispatchers.IO) { ControlsCatalogCache.save(ctx, page.raw, page.total) }
                }
            }.onFailure { e ->
                error = e as? ControlsApiException ?: ControlsApiException(0, e.message)
                if (reset) endReached = true
                showingCache = items.isNotEmpty()
            }
            loading = false
        }
    }

    LaunchedEffect(keyStamp, category, featured) {
        val unfiltered = category == null && !featured
        if (unfiltered) {
            val cached = withContext(Dispatchers.IO) { ControlsCatalogCache.load(ctx) }
            if (cached != null && items.isEmpty()) {
                items = cached.items
                total = cached.total
                showingCache = true
                if (cached.fresh) return@LaunchedEffect
            }
        } else {
            items = emptyList()
            total = 0
        }
        load(reset = true)
    }

    val filtered = remember(items, query, device, sort) {
        val q = query.trim()
        val base = items.filter { item ->
            (q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.shortDescription.contains(q, ignoreCase = true) ||
                item.author?.displayName?.contains(q, ignoreCase = true) == true ||
                item.author?.username?.contains(q, ignoreCase = true) == true) &&
                (device == null || item.deviceType.equals(device, ignoreCase = true))
        }
        when (sort) {
            SortMode.TRENDING -> base
            SortMode.DOWNLOADS -> base.sortedByDescending { it.downloads }
            SortMode.RATING -> base.sortedWith(compareByDescending<ControlItem> { it.ratingAvg }.thenByDescending { it.ratingCount })
            SortMode.NEWEST -> base.sortedByDescending { it.createdAt ?: "" }
        }
    }

    LaunchedEffect(grid, filtered.size, loading, endReached, error) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last ->
                if (filtered.isNotEmpty() && last >= filtered.size - 4 && !loading && !endReached && error == null) load(false)
            }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        ScreenHeader("Controls Browser", onBack) {
            HeaderAction("Key", "key", onOpenKey)
            Spacer(Modifier.width(6.dp))
            HeaderAction("Refresh", "refresh", { load(true) }, style = GlassStyle.PRIMARY)
        }
        // Scrolling the catalog asks for more room: the filters fold away and the search field becomes a compact
        // left-aligned Search button. Everything is animated; scrolling back to the top brings the full header back.
        val headerCollapsed by remember {
            derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 180 }
        }
        AnimatedContent(
            targetState = headerCollapsed,
            label = "browserSearch",
            transitionSpec = {
                if (targetState) {
                    (fadeIn(tween(150)) + slideInHorizontally(tween(190)) { -it / 5 }) togetherWith
                        (fadeOut(tween(110)) + slideOutVertically(tween(150)) { it / 5 })
                } else {
                    (fadeIn(tween(150)) + slideInVertically(tween(170)) { -it / 5 }) togetherWith
                        (fadeOut(tween(110)) + slideOutHorizontally(tween(140)) { -it / 5 })
                }
            },
        ) { collapsed ->
            if (collapsed) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton("search", "Search", { load(true) }, style = GlassStyle.PRIMARY, size = 40.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (query.isNotBlank()) "\"$query\"" else "Search controls",
                        color = if (query.isNotBlank()) p.text else p.textMuted,
                        fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassTextField(query, { query = it }, Modifier.weight(1f), placeholder = "Search controls, creators…", leadingIcon = "search")
                    GlassIconButton("search", "Search", { load(true) }, style = GlassStyle.PRIMARY, size = 40.dp)
                }
            }
        }
        AnimatedVisibility(
            visible = !headerCollapsed,
            enter = expandVertically(tween(190)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(110)),
        ) {
            Column {
                if (!hasKey) KeyCard(onOpenKey, Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(7.dp))
                GlassSegmented(
                    listOf<String?>(null) + ControlsBrowser.CATEGORIES, category,
                    { it ?: "All" }, { category = it },
                    height = 32.dp,
                )
                Spacer(Modifier.height(5.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        GlassSegmented(
                            listOf<String?>(null) + ControlsBrowser.DEVICES, device,
                            { it ?: "All devices" }, { device = it }, height = 30.dp,
                        )
                    }
                    GlassButton(
                        if (featured) "Featured ✓" else "Featured", { featured = !featured },
                        style = if (featured) GlassStyle.SELECTED else GlassStyle.GLASS,
                        icon = "star", height = 30.dp, fontSize = 10.sp,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("SORT", color = p.textMuted, fontWeight = FontWeight.Bold, fontSize = 8.5.sp, letterSpacing = 0.8.sp)
                    Spacer(Modifier.width(7.dp))
                    Box(Modifier.weight(1f)) {
                        GlassSegmented(SortMode.entries, sort, { it.label }, { sort = it }, height = 30.dp)
                    }
                }
                Spacer(Modifier.height(7.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (total > 0) "${filtered.size} of $total controls" else "Controls",
                        color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp,
                    )
                    if (showingCache) {
                        Spacer(Modifier.width(6.dp))
                        Badge("CACHED", p.warning, icon = "info")
                    }
                    Spacer(Modifier.weight(1f))
                    if (query.isNotBlank() || category != null || device != null || featured) {
                        Text(
                            "Clear filters", color = p.accent, fontWeight = FontWeight.SemiBold, fontSize = 9.sp,
                            modifier = Modifier.pressable(scaleTo = 0.97f) {
                                query = ""; category = null; device = null; featured = false
                            }.padding(4.dp),
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = error != null,
            enter = fadeIn(tween(160)) + expandVertically(tween(180)),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(140)),
        ) {
            error?.let { e ->
                Column {
                    ErrorCard(
                        message = errorText(e),
                        canRetry = true,
                        onRetry = { load(true) },
                        onKey = if (e.code == 401 || e.code == 403) onOpenKey else null,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (showingCache) Text("Showing the last saved catalog.", color = p.textMuted, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
                }
            }
        }

        val body = when {
            loading && items.isEmpty() -> BrowseBody.LOADING
            filtered.isEmpty() -> BrowseBody.EMPTY
            else -> BrowseBody.GRID
        }
        AnimatedContent(
            targetState = body,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "browseBody",
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(110)) },
        ) { b ->
            when (b) {
                BrowseBody.LOADING -> SkeletonGrid(Modifier.fillMaxSize())
                BrowseBody.EMPTY -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (items.isEmpty()) {
                        EmptyState("gamepad", "No controls yet", "New packs appear here within a minute.")
                    } else {
                        EmptyState("search", "No controls match", "Try another search, category or device.")
                    }
                }
                BrowseBody.GRID -> LazyVerticalGrid(
                    GridCells.Adaptive(250.dp), Modifier.fillMaxSize(), grid,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    itemsIndexed(filtered, key = { _, item -> item.id }) { i, item ->
                        ControlCard(item, i, client, vm, onClick = { onOpen(item) }, onProfile = { item.author?.let { onProfile(it.username) } })
                    }
                    if (loading && filtered.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        GlassProgress(null, Modifier.padding(horizontal = 40.dp, vertical = 8.dp))
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (total > 0) Text("${filtered.size} of $total controls", color = p.textMuted, fontSize = 9.sp)
                            AttributionFooter()
                        }
                    }
                }
            }
        }
    }
}

// ====================================================================== detail

private sealed interface DownloadUi {
    data object Idle : DownloadUi
    data object Working : DownloadUi
    data class Done(val result: ControlsPackImporter.Result) : DownloadUi
    data class Failed(val message: String) : DownloadUi
}

@Composable
private fun DetailPane(
    vm: LauncherViewModel,
    client: ControlsBrowserClient,
    initial: ControlItem,
    onBack: () -> Unit,
    onProfile: (String) -> Unit,
    onOpenKey: () -> Unit,
    onOpenControls: (() -> Unit)?,
    browse: (String) -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var item by remember(initial.id) { mutableStateOf(initial) }
    var download by remember(initial.id) { mutableStateOf<DownloadUi>(DownloadUi.Idle) }
    var shot by remember { mutableStateOf<String?>(null) }

    BackHandler { onBack() }

    fun refresh() {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { client.control(item.id) } }
            r.onSuccess { item = it }
        }
    }
    LaunchedEffect(initial.id) {
        val r = withContext(Dispatchers.IO) { runCatching { client.control(initial.id) } }
        r.onSuccess { item = it }
    }

    fun startDownload() {
        if (download is DownloadUi.Working) return
        download = DownloadUi.Working
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { ControlsPackImporter.downloadAndImport(item, client) } }
            r.onSuccess { result ->
                download = DownloadUi.Done(result)
                result.countedDownloads?.let { item = item.copy(downloads = it) }
                vm.toast("Saved '${result.layoutName}' to controlmap")
            }.onFailure { e ->
                download = DownloadUi.Failed(e.message ?: "Download failed")
                vm.toast("Download failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Control details", onBack) {
            HeaderAction("Key", "key", onOpenKey)
            Spacer(Modifier.width(6.dp))
            HeaderAction("Refresh", "refresh", { refresh() }, style = GlassStyle.PRIMARY)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(172.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x33000000))) {
                RemoteImageFill(item.heroUrl, Modifier.fillMaxSize(), fallback = "gamepad")
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22000000), Color.Transparent, Color(0xC0000000)))))
                if (item.featured) {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(10.dp)
                            .background(p.accent.copy(alpha = 0.94f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text("★ FEATURED", color = Color(0xFF1A1A1A), fontWeight = FontWeight.Bold, fontSize = 8.5.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtSlot(62.dp) {
                    RemoteImage(item.iconUrl ?: item.previewUrl, 54.dp, Modifier.clip(RoundedCornerShape(12.dp)), fallbackIcon = "gamepad")
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    // Full title, wrapped over as many lines as it needs.
                    Text(item.title, color = p.text, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp)
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        item.category?.let { Chip(it) }
                        item.deviceType?.let { Chip(it.replaceFirstChar { c -> c.uppercase() }) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (item.ratingCount > 0) {
                    repeat(5) { i ->
                        val filled = i < item.ratingAvg.roundToInt().coerceIn(0, 5)
                        Text(if (filled) "★" else "☆", color = if (filled) p.accent else p.textMuted.copy(alpha = 0.6f), fontSize = 15.sp, lineHeight = 16.sp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(String.format(Locale.US, "%.1f", item.ratingAvg), color = p.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(" · ${item.ratingCount} rating${if (item.ratingCount == 1) "" else "s"}", color = p.textMuted, fontSize = 10.5.sp)
                } else {
                    Text("New", color = p.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text(" · no ratings yet", color = p.textMuted, fontSize = 10.5.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "Rate on website ›", color = p.accent, fontWeight = FontWeight.SemiBold, fontSize = 10.sp,
                    modifier = Modifier.pressable(scaleTo = 0.97f) { browse(item.webUrl) }.padding(4.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            StatStrip {
                StatCell("download", compactCount(item.downloads), if (item.downloads == 1L) "download" else "downloads")
                StatDivider()
                StatCell("history", formatUploadDate(item.createdAt) ?: "—", "uploaded")
                StatDivider()
                StatCell("info", item.id.take(13) + "…", "control id")
            }
            Spacer(Modifier.height(12.dp))
            val working = download is DownloadUi.Working
            GlassButton(
                text = when (download) {
                    DownloadUi.Working -> "Downloading…"
                    is DownloadUi.Done -> "Download again"
                    else -> "Download .json"
                },
                onClick = { startDownload() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !working,
                style = if (download is DownloadUi.Done) GlassStyle.SUCCESS else GlassStyle.PRIMARY,
                icon = if (download is DownloadUi.Done) "check" else "download",
                height = 44.dp,
                fontSize = 12.5.sp,
                animateLabel = true,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Rate on website", { browse(item.webUrl) }, Modifier.weight(1f), icon = "star", height = 36.dp, fontSize = 10.sp)
                GlassButton("Copy control ID", {
                    runCatching {
                        ctx.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Control ID", item.id))
                        vm.toast("Control ID copied")
                    }.onFailure { vm.toast("Could not copy the control ID") }
                }, Modifier.weight(1f), icon = "copy", height = 36.dp, fontSize = 10.sp)
            }
            AnimatedVisibility(
                visible = download !is DownloadUi.Idle,
                enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
            ) {
                when (val d = download) {
                    is DownloadUi.Done -> {
                        Column(Modifier.padding(top = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Badge("SAVED", p.success, icon = "check")
                                Text("Imported as '${d.result.layoutName}' into controlmap" +
                                    (d.result.warnings.size.takeIf { it > 0 }?.let { " · $it note${if (it == 1) "" else "s"}" } ?: ""),
                                    color = p.textSecondary, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f))
                                if (onOpenControls != null) GlassButton("Open Controls", onOpenControls, icon = "gamepad", height = 30.dp, fontSize = 10.sp)
                            }
                            if (d.result.countedDownloads == null) Text("The pack is saved, but the website counter could not be updated.",
                                color = p.warning, fontSize = 9.sp, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    is DownloadUi.Failed -> {
                        Text("Download failed: ${d.message}", color = p.danger, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    else -> Unit
                }
            }
            Spacer(Modifier.height(12.dp))
            SectionTitle("About", Modifier.padding(top = 0.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                Text(
                    item.description.ifBlank { item.shortDescription.ifBlank { "No description provided." } },
                    color = p.textSecondary, fontSize = 12.sp, lineHeight = 17.sp,
                )
            }
            val author = item.author
            if (author != null) {
                SectionTitle("Creator")
                GlassCard(Modifier.fillMaxWidth(), padding = 10.dp, onClick = { onProfile(author.username) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RemoteImage(author.avatarUrl, 38.dp, Modifier.clip(CircleShape), fallbackIcon = "head")
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(author.displayName, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("@${author.username}", color = p.textMuted, fontSize = 10.sp, maxLines = 1)
                        }
                        Text("View profile ›", color = p.accent, fontWeight = FontWeight.SemiBold, fontSize = 10.sp)
                    }
                }
            }
            if (item.screenshots.isNotEmpty()) {
                SectionTitle("Screenshots")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(item.screenshots) { url ->
                        Box(
                            Modifier.width(210.dp).height(118.dp).clip(RoundedCornerShape(11.dp)).background(Color(0x33000000))
                                .pressable { shot = url },
                        ) { RemoteImageFill(url, Modifier.fillMaxSize()) }
                    }
                }
            }
            AttributionFooter(Modifier.padding(top = 14.dp))
        }
    }

    shot?.let { url ->
        GlassDialog(onDismiss = { shot = null }, title = "Screenshot", widthFraction = 0.8f, buttons = {
            GlassButton("Close", { shot = null })
        }) {
            RemoteImageFill(url, Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(10.dp)))
        }
    }
}

// ====================================================================== creator profile

@Composable
private fun ProfilePane(
    vm: LauncherViewModel,
    client: ControlsBrowserClient,
    username: String,
    onBack: () -> Unit,
    onOpen: (ControlItem) -> Unit,
    onOpenKey: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var profile by remember(username) { mutableStateOf<CreatorProfile?>(null) }
    var controls by remember(username) { mutableStateOf<List<ControlItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<ControlsApiException?>(null) }

    BackHandler { onBack() }

    fun load() {
        loading = true
        error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { client.profile(username) to controlsByAuthor(client, username) }
            }
            r.onSuccess { (pr, list) -> profile = pr; controls = list }
                .onFailure { error = it as? ControlsApiException ?: ControlsApiException(0, it.message) }
            loading = false
        }
    }
    LaunchedEffect(username, client) { load() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Creator profile", onBack) {
            HeaderAction("Key", "key", onOpenKey)
            Spacer(Modifier.width(6.dp))
            HeaderAction("Refresh", "refresh", { load() }, style = GlassStyle.PRIMARY)
        }
        if (loading && profile == null) {
            GlassProgress(null, Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        }
        error?.let {
            ErrorCard(errorText(it), canRetry = true, onRetry = { load() },
                onKey = if (it.code == 401 || it.code == 403) onOpenKey else null,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
        val pr = profile
        if (pr != null) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                GlassCard(Modifier.fillMaxWidth().staggerIn(0), padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RemoteImage(
                            pr.avatarUrl, 72.dp,
                            Modifier.clip(CircleShape).border(2.dp, p.accent.copy(alpha = 0.35f), CircleShape),
                            fallbackIcon = "head",
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pr.displayName, color = p.text, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 23.sp)
                            Spacer(Modifier.height(3.dp))
                            Text("@${pr.username}", color = p.textMuted, fontSize = 11.sp, maxLines = 1)
                            pr.role?.let {
                                Spacer(Modifier.height(6.dp))
                                Badge(it.uppercase(), p.accent, icon = "person_check")
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    StatStrip {
                        StatCell("gamepad", pr.stats.publishedControls.toString(), "published")
                        StatDivider()
                        StatCell("download", compactCount(pr.stats.totalDownloads), "downloads")
                        formatUploadDate(pr.createdAt)?.let {
                            StatDivider()
                            StatCell("history", it, "joined")
                        }
                    }
                }
                if (pr.bio.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                        Text(pr.bio, color = p.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                SectionTitle("Controls by ${pr.displayName}")
                if (controls.isEmpty()) {
                    Text(if (loading) "Loading…" else "No published controls yet.", color = p.textMuted, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
                } else {
                    controls.forEachIndexed { i, c ->
                        ControlCard(c, i, client, vm, onClick = { onOpen(c) }, onProfile = {})
                        Spacer(Modifier.height(8.dp))
                    }
                }
                AttributionFooter(Modifier.padding(top = 12.dp))
            }
        }
    }
}

// ====================================================================== shared pieces

private sealed interface CardDownload {
    data object Idle : CardDownload
    data object Working : CardDownload
    data object Done : CardDownload
}

@Composable
private fun ControlCard(item: ControlItem, index: Int, client: ControlsBrowserClient, vm: LauncherViewModel, onClick: () -> Unit, onProfile: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var state by remember(item.id) { mutableStateOf<CardDownload>(CardDownload.Idle) }
    var downloads by remember(item.id) { mutableLongStateOf(item.downloads) }
    val featured = item.featured
    val working = state is CardDownload.Working

    GlassCard(
        Modifier.fillMaxWidth().staggerIn(index)
            .then(if (featured) Modifier.border(1.dp, p.accent.copy(alpha = 0.5f), CardShape) else Modifier),
        padding = 12.dp, onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x33000000))) {
                RemoteImage(item.iconUrl ?: item.previewUrl, 60.dp, Modifier.fillMaxSize(), fallbackIcon = "gamepad")
                if (featured) {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(4.dp)
                            .background(p.accent.copy(alpha = 0.94f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text("★", color = Color(0xFF1A1A1A), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                // Full pack name: wraps instead of cutting the title off.
                Text(
                    item.title, color = p.text, fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp, lineHeight = 17.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    item.category?.let { Chip(it) }
                    item.deviceType?.let { Chip(it.replaceFirstChar { c -> c.uppercase() }) }
                    if (featured) Badge("FEATURED", p.accent, icon = "star")
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x22000000))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.ratingCount <= 0) {
                Text("New", color = p.accent, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                Text(" · no ratings yet", color = p.textMuted, fontSize = 9.sp, maxLines = 1)
            } else {
                repeat(5) { i ->
                    val filled = i < item.ratingAvg.roundToInt().coerceIn(0, 5)
                    Text(if (filled) "★" else "☆", color = if (filled) p.accent else p.textMuted.copy(alpha = 0.6f), fontSize = 11.sp, lineHeight = 12.sp)
                }
                Spacer(Modifier.width(5.dp))
                Text(String.format(Locale.US, "%.1f", item.ratingAvg), color = p.text, fontWeight = FontWeight.Bold, fontSize = 10.5.sp)
                Text(" (${item.ratingCount})", color = p.textMuted, fontSize = 9.sp)
            }
            Spacer(Modifier.weight(1f))
            ArtIcon("download", size = 11.dp, modifier = Modifier, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text(compactCount(downloads), color = p.textSecondary, fontWeight = FontWeight.SemiBold, fontSize = 10.sp)
            Text(" downloads", color = p.textMuted, fontSize = 9.sp, maxLines = 1)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            item.shortDescription.ifBlank { item.description },
            color = p.textSecondary, fontSize = 10.5.sp, lineHeight = 14.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().pressable(scaleTo = 0.99f, onClick = onProfile),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val author = item.author
            if (author != null) {
                RemoteImage(author.avatarUrl, 20.dp, Modifier.clip(CircleShape), fallbackIcon = "head")
                Spacer(Modifier.width(7.dp))
                Text(
                    author.displayName, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 10.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text("View profile ›", color = p.accent, fontWeight = FontWeight.SemiBold, fontSize = 9.sp)
            } else {
                Text("Unknown creator", color = p.textMuted, fontSize = 9.sp)
            }
        }

        Spacer(Modifier.height(9.dp))
        // Download straight from the card: the whole flow runs here, no need to open the detail page.
        GlassButton(
            text = when (state) {
                CardDownload.Working -> "Saving…"
                CardDownload.Done -> "Saved to controlmap"
                else -> "Download .json"
            },
            onClick = {
                if (working) return@GlassButton
                state = CardDownload.Working
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { ControlsPackImporter.downloadAndImport(item, client) } }
                    r.onSuccess { res ->
                        state = CardDownload.Done
                        res.countedDownloads?.let { downloads = it }
                        vm.toast("Saved '${res.layoutName}' to controlmap")
                    }.onFailure { e ->
                        state = CardDownload.Idle
                        vm.toast("Download failed: ${e.message ?: "unknown error"}")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !working,
            style = if (state is CardDownload.Done) GlassStyle.SUCCESS else GlassStyle.PRIMARY,
            icon = when (state) { CardDownload.Done -> "check"; else -> "download" },
            height = 38.dp,
            fontSize = 10.5.sp,
            animateLabel = true,
        )
    }
}

/** Pulsing placeholder cards while the first page loads, so the grid never flashes empty. */
@Composable
private fun SkeletonGrid(modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0.35f, targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(950), RepeatMode.Reverse), label = "skeletonAlpha",
    )
    LazyVerticalGrid(
        GridCells.Adaptive(250.dp), modifier,
        contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
        userScrollEnabled = false,
    ) {
        gridItems(List(6) { it }) {
            GlassCard(Modifier.fillMaxWidth().graphicsLayer { alpha = pulse }, padding = 12.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x26FFFFFF)))
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        SkeletonBar(1f, 13.dp)
                        Spacer(Modifier.height(7.dp))
                        SkeletonBar(0.62f, 13.dp)
                        Spacer(Modifier.height(9.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            SkeletonBar(0.28f, 16.dp, Modifier.weight(1f))
                            SkeletonBar(0.22f, 16.dp, Modifier.weight(1f))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SkeletonBar(1f, 20.dp)
                Spacer(Modifier.height(9.dp))
                SkeletonBar(0.94f, 10.dp)
                Spacer(Modifier.height(6.dp))
                SkeletonBar(0.7f, 10.dp)
                Spacer(Modifier.height(12.dp))
                SkeletonBar(1f, 36.dp)
            }
        }
    }
}

@Composable
private fun SkeletonBar(widthFraction: Float, height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth(widthFraction).height(height).clip(RoundedCornerShape(7.dp))
            .background(Color(0x26FFFFFF))
    )
}

@Composable
private fun StatStrip(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().glass(RoundedCornerShape(14.dp), fill = Color(0x22000000)).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowScope.StatCell(icon: String, value: String, label: String) {
    val p = LocalPalette.current
    Row(Modifier.weight(1f).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(Color(0x24FFFFFF)),
            contentAlignment = Alignment.Center,
        ) { AppIcon(icon, size = 14.dp, tint = p.textSecondary) }
        Spacer(Modifier.width(7.dp))
        Column {
            Text(value, color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, lineHeight = 13.sp, maxLines = 1)
            Text(label, color = p.textMuted, fontSize = 8.5.sp, lineHeight = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun StatDivider() {
    Box(Modifier.width(1.dp).height(24.dp).background(Color(0x1FFFFFFF)))
}

@Composable
private fun KeyCard(onOpenKey: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    GlassCard(modifier.fillMaxWidth(), padding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip("key", Tint.INDIGO, 32.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text("Add your launcher API key", color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Apply at control.craftstudios.site/api-access, then paste the csk_… key. It stays encrypted on this phone.",
                    color = p.textSecondary, fontSize = 9.5.sp, lineHeight = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            GlassButton("Add key", onOpenKey, style = GlassStyle.PRIMARY, icon = "key", height = 32.dp, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ErrorCard(message: String, canRetry: Boolean, onRetry: () -> Unit, onKey: (() -> Unit)?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    GlassCard(modifier.fillMaxWidth(), padding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip("warning", Tint.RED, 30.dp)
            Spacer(Modifier.width(9.dp))
            Text(message, color = p.danger, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f))
            if (onKey != null) {
                GlassButton("Key", onKey, icon = "key", height = 30.dp, fontSize = 10.sp)
                Spacer(Modifier.width(5.dp))
            }
            if (canRetry) GlassButton("Retry", onRetry, icon = "refresh", height = 30.dp, fontSize = 10.sp)
        }
    }
}

@Composable
private fun AttributionFooter(modifier: Modifier = Modifier) {
    Text(
        ControlsBrowser.FOOTER,
        color = LocalPalette.current.textMuted, fontSize = 9.sp, lineHeight = 12.sp, textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
    )
}

@Composable
private fun KeyDialog(vm: LauncherViewModel, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val p = LocalPalette.current
    var draft by remember { mutableStateOf("") }
    val hasSaved = remember { ControlsApiKey.saved() != null }
    GlassDialog(
        onDismiss = onDismiss,
        title = "Controls Browser API key",
        icon = "key",
        tint = Tint.INDIGO,
        widthFraction = 0.55f,
        buttons = {
            if (hasSaved) {
                GlassButton("Clear saved key", { ControlsApiKey.save(null); vm.toast("Saved key removed"); onSaved() }, style = GlassStyle.DANGER)
            }
            GlassButton("Cancel", onDismiss)
            GlassButton("Save", {
                ControlsApiKey.save(draft)
                vm.toast(if (draft.isBlank()) "Saved key removed" else "Controls Browser key saved")
                onSaved()
            }, style = GlassStyle.PRIMARY, enabled = draft.isNotBlank())
        },
    ) {
        Text("Apply for launcher access at control.craftstudios.site/api-access. Paste the csk_… key below; it is stored " +
            "encrypted on this phone and never written to the log.", color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
        Spacer(Modifier.height(10.dp))
        GlassTextField(draft, { draft = it }, placeholder = "csk_…", secret = true, label = "API key")
        Spacer(Modifier.height(6.dp))
        Text("A key compiled into the app is used until one is saved here.", color = p.textMuted, fontSize = 9.sp)
    }
}

// ====================================================================== helpers

@Composable
private fun RemoteImageFill(url: String?, modifier: Modifier = Modifier, fallback: String = "image") {
    val ctx = LocalContext.current
    val file by produceState<File?>(null, url) {
        value = url?.let { withContext(Dispatchers.IO) { ImageCache.loadEncodedFile(ctx.applicationContext, it) } }
    }
    val f = file
    if (f == null) {
        Box(modifier, contentAlignment = Alignment.Center) { ArtIcon(fallback, size = 26.dp) }
    } else {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(ctx).data(f).build(),
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
            loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ArtIcon(fallback, size = 20.dp) } },
            error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ArtIcon(fallback, size = 20.dp) } },
        )
    }
}

private fun controlsByAuthor(client: ControlsBrowserClient, username: String): List<ControlItem> {
    val out = mutableListOf<ControlItem>()
    var offset = 0
    repeat(6) {
        val page = client.list(limit = 50, offset = offset)
        out += page.items.filter { it.author?.username.equals(username, ignoreCase = true) }
        offset += page.items.size
        if (page.items.isEmpty() || offset >= page.total) return out
    }
    return out
}

private fun errorText(e: ControlsApiException): String = when (e.code) {
    401 -> "Controls Browser is not configured. Add the launcher API key to continue."
    403 -> "Controls Browser unavailable (app not approved)."
    404 -> "Not found."
    429 -> "Too many requests, try again shortly."
    else -> if (e.code == 0 || e.code >= 500) "Couldn't reach Controls Browser — retry." else e.serverMessage ?: "Request failed (${e.code})."
}

private fun formatUploadDate(iso: String?): String? = iso?.let {
    runCatching {
        val instant = OffsetDateTime.parse(it).toInstant()
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US).withZone(ZoneId.systemDefault()).format(instant)
    }.getOrNull()
}

private fun openBrowser(ctx: Context, vm: LauncherViewModel, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { vm.toast("Could not open the browser") }
}
