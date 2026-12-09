package pro.cslauncher.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.account.Account
import pro.cslauncher.core.account.AccountType
import pro.cslauncher.core.content.SkinFilter
import pro.cslauncher.core.content.SkinLibraryItem
import pro.cslauncher.core.content.SkinSort
import kotlin.math.roundToInt

/** Search state of the skin & cape library, shared by the Browse sidebar and the result grid. */
@Stable
class SkinBrowserState {
    var filter by mutableStateOf(SkinFilter.SKINS)
    var sort by mutableStateOf(SkinSort.POPULAR)
    var query by mutableStateOf("")
    var items by mutableStateOf<List<SkinLibraryItem>>(emptyList())
    var page by mutableIntStateOf(0)
    var hasMore by mutableStateOf(true)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var generation by mutableIntStateOf(0)
    var opened by mutableStateOf<SkinLibraryItem?>(null)
}

@Composable fun rememberSkinBrowserState() = remember { SkinBrowserState() }

/** Sidebar part: what to show and how to sort it. */
@Composable
fun SkinBrowserSidebar(state: SkinBrowserState) {
    val p = LocalPalette.current
    SectionTitle("Show")
    GlassCard(Modifier.fillMaxWidth(), padding = 5.dp) {
        SkinFilter.entries.forEach { f ->
            val sel = f == state.filter
            val k by animateFloatAsState(if (sel) 1f else 0f, label = "skinFilter")
            Row(Modifier.fillMaxWidth().height(34.dp).pressable(scaleTo = 0.97f) { state.filter = f }
                .background(Color(0x1FFFFFFF).copy(alpha = 0.12f * k), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(if (f == SkinFilter.CAPES) "layers" else "head", size = 14.dp, tint = if (sel) p.accent else p.textSecondary)
                Spacer(Modifier.width(10.dp))
                Text(f.label, color = if (sel) p.text else p.textSecondary, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, fontSize = 11.sp, lineHeight = 13.sp)
            }
        }
    }
    SectionTitle("Sort")
    GlassSegmented(SkinSort.entries, state.sort, { it.label }, { state.sort = it }, height = 32.dp)
    SectionTitle("Source")
    GlassCard(Modifier.fillMaxWidth(), padding = 8.dp) {
        Column {
            Text("LittleSkin skin library", color = p.text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Public skins and capes shared by players. Only sizes Minecraft accepts are listed.", color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp)
        }
    }
}

/** Result grid with search, endless paging, previews rendered from the real texture, and the detail popup. */
@Composable
fun SkinBrowserResults(vm: LauncherViewModel, state: SkinBrowserState, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    fun load(reset: Boolean) {
        if (state.loading && !reset) return
        if (!reset && !state.hasMore) return
        val gen = if (reset) ++state.generation else state.generation
        val next = if (reset) 1 else state.page + 1
        state.loading = true; state.error = null
        scope.launch {
            val r = vm.skinLibraryPage(state.filter, state.query, state.sort, next)
            if (gen != state.generation) return@launch
            r.onSuccess { pg ->
                state.items = if (reset) pg.items else (state.items + pg.items).distinctBy { it.id }
                state.page = pg.page; state.hasMore = pg.hasMore
                if (reset) grid.scrollToItem(0)
            }.onFailure { state.error = it.message ?: "Network error" }
            state.loading = false
        }
    }
    LaunchedEffect(state.filter, state.sort) { load(true) }
    LaunchedEffect(grid, state.items.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.distinctUntilChanged().collect { last ->
            if (state.items.isNotEmpty() && last >= state.items.size - 6 && !state.loading && state.hasMore && state.error == null) load(false)
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassTextField(state.query, { state.query = it }, Modifier.weight(1f), placeholder = "Search ${state.filter.label.lowercase()}", onDone = { load(true) }, leadingIcon = "search")
            GlassIconButton("search", "Search", { load(true) }, style = GlassStyle.PRIMARY, size = 40.dp)
        }
        if (state.loading && state.items.isEmpty()) GlassProgress(null, Modifier.padding(top = 12.dp))
        state.error?.let {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Could not load the skin library: $it", color = p.danger, fontSize = 12.sp, modifier = Modifier.weight(1f))
                GlassButton("Retry", { load(state.items.isEmpty()) }, icon = "refresh", height = 32.dp, fontSize = 11.sp)
            }
        }
        if (!state.loading && state.error == null && state.items.isEmpty())
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { EmptyState("head", "Nothing found", "No ${state.filter.label.lowercase()} match. Try another word.") }
        LazyVerticalGrid(GridCells.Adaptive(118.dp), Modifier.fillMaxSize(), grid, PaddingValues(top = 8.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(state.items, key = { _, it -> it.id }) { i, item ->
                SkinCard(vm, item, Modifier.animateItem().staggerIn(i % 12)) { state.opened = item }
            }
        }
    }
    state.opened?.let { SkinDetailDialog(vm, it) { state.opened = null } }
}

/** Decoded texture of a library item (null while loading or when it cannot be used). */
@Composable
private fun rememberTexture(vm: LauncherViewModel, item: SkinLibraryItem): State<Pair<ImageBitmap?, String?>> =
    produceState<Pair<ImageBitmap?, String?>>(null to null, item.id) {
        vm.skinLibraryTexture(item)
            .onSuccess { b -> value = BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() to null }
            .onFailure { value = null to (it.message ?: "Unavailable") }
    }

@Composable
private fun SkinCard(vm: LauncherViewModel, item: SkinLibraryItem, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val tex by rememberTexture(vm, item)
    GlassCard(modifier.fillMaxWidth(), padding = 7.dp, onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x12FFFFFF)), contentAlignment = Alignment.Center) {
                val img = tex.first
                val appear by animateFloatAsState(if (img != null) 1f else 0f, tween(260), label = "texIn")
                when {
                    img != null -> TexturePreview(img, item, back = item.isCape, Modifier.fillMaxSize().padding(8.dp).graphicsLayer { alpha = appear; val s = 0.9f + 0.1f * appear; scaleX = s; scaleY = s })
                    tex.second != null -> AppIcon("warning", size = 20.dp, tint = p.textMuted)
                    else -> GlassProgress(null, Modifier.width(48.dp))
                }
                if (item.slim) Text("SLIM", color = Color.White, fontSize = 7.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).padding(5.dp).background(Color(0x99000000), PillShape).padding(horizontal = 5.dp, vertical = 1.dp))
            }
            Spacer(Modifier.height(5.dp))
            Text(item.name, color = p.text, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("♥ ${compactCount(item.likes)}" + (item.uploader?.let { " · $it" } ?: ""), color = p.textMuted, fontSize = 8.sp, lineHeight = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Skin: the 2D figure; cape: the cape's outside, scaled like the game draws it. */
@Composable
private fun TexturePreview(img: ImageBitmap, item: SkinLibraryItem, back: Boolean, modifier: Modifier) {
    if (!item.isCape) { SkinBody2D(img, item.slim, null, back, modifier); return }
    Canvas(modifier) {
        val k = (img.width / 64).coerceAtLeast(1)
        // Outside of the cape: u=1..11, v=1..17 on a 64×32 texture (scaled for HD capes); back side when [back] is false.
        val u = if (back) 1 else 12
        val px = minOf(size.width / 10f, size.height / 16f)
        val w = 10 * px; val h = 16 * px
        drawImage(img, IntOffset(u * k, 1 * k), IntSize(10 * k, 16 * k),
            dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()), dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            filterQuality = FilterQuality.None)
    }
}

private fun compactCount(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000f)
    n >= 1_000 -> "%.1fk".format(n / 1_000f)
    else -> n.toString()
}

@Composable
private fun SkinDetailDialog(vm: LauncherViewModel, item: SkinLibraryItem, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val tex by rememberTexture(vm, item)
    var back by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val flip by animateFloatAsState(if (back) 180f else 0f, tween(420), label = "flip")
    val accounts = ui.accounts.accounts.filter { it.type == AccountType.OFFLINE || (it.type == AccountType.MICROSOFT && !item.isCape) }
    fun withTexture(label: String, block: suspend (ByteArray) -> Result<String>) {
        busy = label; note = null
        scope.launch {
            vm.skinLibraryTexture(item).fold({ b -> block(b) }, { Result.failure(it) })
                .onSuccess { note = it }.onFailure { note = it.message ?: "Failed" }
            busy = null
        }
    }
    GlassDialog(onDismiss, item.name, widthFraction = 0.78f, icon = if (item.isCape) "layers" else "head", buttons = {
        GlassButton(if (busy == "save") "Saving…" else "Save PNG", { withTexture("save") { vm.saveTexture(item, it) } }, icon = "download", enabled = busy == null && tex.first != null)
        GlassButton("Close", onDismiss)
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.width(170.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x14FFFFFF))
                    .pressable(scaleTo = 0.98f) { back = !back }, contentAlignment = Alignment.Center) {
                    val img = tex.first
                    if (img != null) {
                        // Card flip: the figure turns around its vertical axis; the side switches at 90°.
                        val showBack = flip > 90f
                        TexturePreview(img, item, back = if (item.isCape) !showBack else showBack, Modifier.fillMaxSize().padding(14.dp)
                            .graphicsLayer { rotationY = if (showBack) flip - 180f else flip; cameraDistance = 14f * density })
                    } else if (tex.second != null) Text(tex.second!!, color = p.danger, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(10.dp))
                    else GlassProgress(null, Modifier.width(70.dp))
                }
                Spacer(Modifier.height(6.dp))
                GlassButton(if (back) "Show front" else "Show back", { back = !back }, icon = "refresh", height = 30.dp, fontSize = 10.sp)
            }
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Badge(if (item.isCape) "CAPE" else if (item.slim) "SLIM ARMS" else "CLASSIC ARMS", p.accent)
                    Badge("♥ ${compactCount(item.likes)}", p.textSecondary)
                }
                item.uploader?.let { Text("Shared by $it on LittleSkin", color = p.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
                SectionTitle("Use on an account")
                if (accounts.isEmpty()) Text(if (item.isCape) "Capes can be used on offline accounts. Add one in Accounts." else "Add an offline or Microsoft account in Accounts to use this skin.",
                    color = p.textMuted, fontSize = 11.sp, lineHeight = 14.sp)
                accounts.forEachIndexed { i, acc -> AccountUseRow(vm, acc, item, busy, Modifier.staggerIn(i)) { withTexture(acc.id) { b -> vm.applyLibraryTexture(acc.id, item, b) } } }
                AnimatedContent(note, label = "skinNote") { n ->
                    if (n != null) Text(n, color = p.text, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Text(if (item.isCape) "Offline accounts show the cape in single-player and LAN through the launcher's local skin server."
                    else "Offline: shown through the local skin server. Microsoft: uploaded to your official Minecraft profile, so everyone sees it.",
                    color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun AccountUseRow(vm: LauncherViewModel, acc: Account, item: SkinLibraryItem, busy: String?, modifier: Modifier, onUse: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp).glass(RoundedCornerShape(14.dp), fill = p.text.copy(alpha = 0.05f)).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AccountFace(vm, acc, 26.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(acc.username, color = p.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (acc.type == AccountType.MICROSOFT) "Microsoft · uploads to your profile" else "Offline", color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp)
        }
        GlassButton(if (busy == acc.id) "Applying…" else if (item.isCape) "Wear" else "Use", onUse, style = GlassStyle.PRIMARY, icon = "check", height = 30.dp, fontSize = 10.sp, enabled = busy == null)
    }
}
