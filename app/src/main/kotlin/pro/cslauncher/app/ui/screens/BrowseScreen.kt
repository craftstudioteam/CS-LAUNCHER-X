package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.Overlay
import pro.cslauncher.app.ui.isOptiFine
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.*
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.util.FsUtil

private val KINDS = listOf(ProjectKind.MOD, ProjectKind.MODPACK, ProjectKind.RESOURCE_PACK, ProjectKind.SHADER)
private fun kindLabel(k: ProjectKind) = when (k) { ProjectKind.MOD -> "Mods"; ProjectKind.MODPACK -> "Modpacks"; ProjectKind.RESOURCE_PACK -> "Resource packs"; ProjectKind.SHADER -> "Shaders"; else -> k.name }
private fun kindShort(k: ProjectKind) = when (k) { ProjectKind.RESOURCE_PACK -> "Textures"; else -> kindLabel(k) }
private fun kindIcon(k: ProjectKind) = when (k) { ProjectKind.MOD -> "pickaxe"; ProjectKind.MODPACK -> "chest"; ProjectKind.RESOURCE_PACK -> "painting"; ProjectKind.SHADER -> "sun"; else -> "folder" }
private enum class PackLoader(val id: String?, val label: String) { FABRIC("fabric", "Fabric"), QUILT("quilt", "Quilt"), ANY(null, "Any") }

fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.1fK".format(n / 1_000.0)
    else -> n.toString()
}

@Composable
fun BrowseScreen(vm: LauncherViewModel, onOpen: (Overlay) -> Unit, openSkins: Boolean = false, onSkinsOpened: () -> Unit = {}) {
    val p = LocalPalette.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val profile = ui.selected
    if (profile != null && profile.isNativeEngine && !profile.isCsEngine) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text("This native engine's content is not available yet", color = p.text, fontWeight = FontWeight.Bold)
            Text("This profile is isolated; Java and Horizon mods are not installed into it.", color = p.textSecondary)
        }
        return
    }
    val scope = rememberCoroutineScope()
    val cfKey = remember { pro.cslauncher.app.content.CurseForgeKey.effective() }
    val catalogs = remember(cfKey) { listOf<ContentCatalog>(ModrinthCatalog(Services.http), CurseForgeCatalog(Services.http, cfKey)) }
    var catalog by remember { mutableStateOf(catalogs.first()) }
    var kind by rememberSaveable { mutableStateOf(ProjectKind.MOD) }
    var query by rememberSaveable { mutableStateOf("") }
    var packLoader by remember { mutableStateOf(PackLoader.FABRIC) }
    var packMatchVersion by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<CatalogProject>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var endReached by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<CatalogProject?>(null) }
    var pickProfile by remember { mutableStateOf(false) }
    var installedTick by remember { mutableIntStateOf(0) }
    var searchGen by remember { mutableIntStateOf(0) }
    val grid = rememberLazyGridState()
    var skinMode by rememberSaveable { mutableStateOf(false) }
    val skinState = rememberSkinBrowserState()
    LaunchedEffect(openSkins) { if (openSkins) { skinMode = true; onSkinsOpened() } }

    val vanillaForMods = kind == ProjectKind.MOD && profile != null && !profile.isCsEngine && (profile.loader?.type ?: LoaderType.VANILLA) == LoaderType.VANILLA
    // CS Engine (Rust edition) profile: only the Mods list changes to the engine's own mods; packs and shaders stay the normal catalogs.
    val engineProfile = profile?.isCsEngine == true
    val engineMods = engineProfile && kind == ProjectKind.MOD
    val gameVersion = when { kind == ProjectKind.MODPACK && !packMatchVersion -> null; profile != null -> vm.catalogGameVersion(profile); else -> null }
    val loader = when {
        kind == ProjectKind.MODPACK -> packLoader.id
        vanillaForMods -> "fabric"   // show what would work after switching to a Fabric profile
        profile == null -> null
        else -> vm.profileLoaderId(profile, kind)
    }
    val modUpdates by vm.modUpdates.collectAsStateWithLifecycle()
    val installed by produceState(emptyMap<String, IndexedContent>(), profile?.id, kind, installedTick) {
        if (profile == null) {
            value = emptyMap()
        } else {
            value = withContext(Dispatchers.IO) { vm.installedContent(profile, kind) }
            if (kind == ProjectKind.MOD && !engineMods) {
                value = vm.identifyProfileMods(profile)
            }
        }
    }
    LaunchedEffect(profile?.id, kind, engineMods, vanillaForMods) {
        if (profile != null && kind == ProjectKind.MOD && !engineMods && !vanillaForMods && modUpdates?.profileId != profile.id && modUpdates?.checking != true) {
            vm.checkModUpdates(profile, quiet = true)
        }
    }
    val updatesByKey = remember(modUpdates, profile?.id, kind) {
        if (profile == null || kind != ProjectKind.MOD) emptyMap()
        else modUpdates?.takeIf { it.profileId == profile.id }?.result?.updates
            ?.associateBy { ContentIndex.key(it.remote.source, it.remote.projectId) }
            .orEmpty()
    }

    fun load(reset: Boolean) {
        if (loading && !reset) return
        val gen = if (reset) ++searchGen else searchGen
        val offset = if (reset) 0 else results.size
        loading = true; error = null
        if (reset) { endReached = false }
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { catalog.search(query.trim(), kind, gameVersion, loader, offset) } }
            if (gen != searchGen) return@launch   // a newer search replaced this one
            r.onSuccess { page ->
                val merged = if (reset) page else (results + page).distinctBy { it.source + it.id }
                endReached = page.isEmpty() || merged.size == results.size && !reset
                results = merged
                if (reset) grid.scrollToItem(0)
            }.onFailure { error = it.message }
            loading = false
        }
    }
    LaunchedEffect(kind, catalog, profile?.id, profile?.versionId, loader, gameVersion, engineMods) { if (catalog.available && !engineMods) load(true) }
    LaunchedEffect(grid, results.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.distinctUntilChanged().collect { last ->
            if (results.isNotEmpty() && last >= results.size - 4 && !loading && !endReached && error == null) load(false)
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth().background(Color(0x35000000), RoundedCornerShape(14.dp)).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp)).horizontalScroll(rememberScrollState()).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            KINDS.forEach { k ->
                GlassButton(kindLabel(k), { kind = k; skinMode = false }, icon = kindIcon(k),
                    style = if (k == kind && !skinMode) GlassStyle.SELECTED else GlassStyle.GLASS, height = 36.dp, fontSize = 10.sp)
            }
            GlassButton("Worlds", { onOpen(Overlay.Worlds) }, icon = "world", height = 36.dp, fontSize = 10.sp)
            GlassButton("Controls", { onOpen(Overlay.ControlsBrowser) }, icon = "download", height = 36.dp, fontSize = 10.sp)
        }
        Spacer(Modifier.height(6.dp))
        if (false) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.width(145.dp).fillMaxHeight().verticalScroll(rememberScrollState())) { SkinBrowserSidebar(skinState) }
                SkinBrowserResults(vm, skinState, Modifier.weight(1f).fillMaxHeight())
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassButton(profile?.name ?: "Choose profile", { pickProfile = true }, Modifier.widthIn(max = 150.dp), icon = "list", height = 40.dp, fontSize = 10.sp)
            GlassTextField(query, { query = it }, Modifier.weight(1f), placeholder = if (engineMods) "Search CS Engine mods" else "Search ${kindLabel(kind).lowercase()}",
                onDone = { if (!engineMods) load(true) }, leadingIcon = "search")
            GlassIconButton("search", "Search", { if (!engineMods) load(true) }, style = GlassStyle.PRIMARY, size = 40.dp)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (engineMods) Text("CS Engine mods", color = p.textSecondary, fontSize = 10.sp)
            else catalogs.forEach { c ->
                GlassButton(c.name, { catalog = c }, style = if (c == catalog) GlassStyle.SELECTED else GlassStyle.GLASS,
                    enabled = c.available, height = 32.dp, fontSize = 10.sp)
            }
            if (kind == ProjectKind.MODPACK) {
                PackLoader.entries.forEach { l ->
                    GlassButton(l.label, { packLoader = l }, style = if (l == packLoader) GlassStyle.SELECTED else GlassStyle.GLASS, height = 32.dp, fontSize = 10.sp)
                }
                if (profile != null) {
                    Text("Only ${profile.versionId}", color = p.textSecondary, fontSize = 10.sp)
                    GlassSwitch(packMatchVersion, { packMatchVersion = it })
                }
            }
        }
        if (engineMods) { CsEngineModResults(vm, profile!!, query, Modifier.weight(1f).fillMaxWidth()); return@Column }
        // ---------------------------------------------- results
        Column(Modifier.weight(1f).fillMaxWidth()) {
            if (engineProfile && kind == ProjectKind.SHADER) GlassCard(Modifier.fillMaxWidth().padding(top = 8.dp), padding = 8.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconChip("info", Tint.SLATE, 24.dp); Spacer(Modifier.width(8.dp))
                    Text("The CS Engine loads shader packs in the shaders/ format (Iris/OptiFine style) as an experiment: some packs may not work or may be slow. Pick one in game on the Shader Packs page.",
                        color = p.textSecondary, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.weight(1f))
                }
            }
            if (vanillaForMods && profile?.isCsEngine != true) GlassCard(Modifier.fillMaxWidth().padding(top = 8.dp), padding = 8.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconChip("info", Tint.SLATE, 24.dp); Spacer(Modifier.width(8.dp))
                    Text("“${profile!!.name}” is vanilla. Mods need a Fabric/Quilt profile; showing Fabric mods for ${profile.versionId}.", color = p.textSecondary, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.weight(1f))
                    GlassButton("Create Fabric", { vm.createProfile("${profile.versionId} Fabric", profile.versionId, LoaderType.FABRIC) }, style = GlassStyle.PRIMARY, height = 32.dp, fontSize = 11.sp)
                }
            }
            if (kind == ProjectKind.SHADER && profile != null && !engineProfile && !profile.isOptiFine && profile.loader == null) GlassCard(Modifier.fillMaxWidth().padding(top = 8.dp), padding = 8.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconChip("info", Tint.SLATE, 24.dp); Spacer(Modifier.width(8.dp))
                    Text("Shaders need OptiFine, or Iris on a Fabric profile.", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    GlassButton("Get OptiFine", { onOpen(Overlay.OptiFine(profile.id)) }, icon = "bolt", height = 32.dp, fontSize = 11.sp)
                }
            }
            if (loading && results.isEmpty()) GlassProgress(null, Modifier.padding(top = 12.dp))
            error?.let {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Could not load results: $it", color = p.danger, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    GlassButton("Retry", { load(results.isEmpty()) }, icon = "refresh", height = 32.dp, fontSize = 11.sp)
                }
            }
            if (!loading && error == null && results.isEmpty() && catalog.available)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { EmptyState(kindIcon(kind), "Nothing found", "No ${kindLabel(kind).lowercase()}${gameVersion?.let { " for $it" } ?: ""} match. Try another search or source.") }
            LazyVerticalGrid(GridCells.Adaptive(240.dp), Modifier.fillMaxSize(), grid, PaddingValues(top = 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(results, key = { _, r -> r.source + r.id }) { i, r ->
                    val key = ContentIndex.key(r.source, r.id)
                    val haveItem = installed[key]
                    val cardUpdate = updatesByKey[key]
                    val cardUpdating = cardUpdate != null && cardUpdate.file.toString() in modUpdates?.updating.orEmpty()
                    GlassCard(Modifier.fillMaxWidth().animateItem().staggerIn(i), padding = 10.dp, onClick = { opened = r }) {
                        Row(verticalAlignment = Alignment.Top) {
                            ArtSlot(size = 48.dp) { RemoteImage(r.iconUrl, 38.dp, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), fallbackIcon = kindIcon(kind)) }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(r.title, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    when {
                                        cardUpdate != null -> { Spacer(Modifier.width(4.dp)); Badge("UPDATE", p.warning, icon = "refresh") }
                                        haveItem != null -> { Spacer(Modifier.width(4.dp)); Badge("INSTALLED", icon = "check") }
                                    }
                                }
                                Text("${r.author?.let { "by $it · " } ?: ""}${compactCount(r.downloads)} downloads", color = p.textMuted, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(r.description.ifBlank { "No description provided." }, color = p.textSecondary, fontSize = 10.5.sp, lineHeight = 13.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        // Uniform fixed-height footer so cards with/without Update align cleanly in the 2-column grid
                        Row(
                            Modifier.fillMaxWidth().height(30.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when {
                                cardUpdate != null && profile != null -> {
                                    Text(
                                        "${cardUpdate.currentVersion} → ${cardUpdate.latest.versionName}",
                                        color = p.accent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    GlassButton(
                                        if (cardUpdating) "Updating…" else "Update",
                                        { vm.updateMods(profile, listOf(cardUpdate)) { installedTick++ } },
                                        style = GlassStyle.SUCCESS,
                                        enabled = !cardUpdating,
                                        icon = "refresh",
                                        height = 28.dp,
                                        fontSize = 10.sp
                                    )
                                }
                                haveItem != null -> {
                                    Text(
                                        haveItem.versionName.ifBlank { haveItem.fileName },
                                        color = p.textMuted,
                                        fontSize = 9.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("Versions ›", color = p.textSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                                else -> {
                                    Text(
                                        r.categories.take(2).joinToString(" · ").ifBlank { r.source },
                                        color = p.textMuted,
                                        fontSize = 9.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("Install ›", color = p.accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                if (loading && results.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { GlassProgress(null, Modifier.padding(horizontal = 40.dp, vertical = 10.dp)) }
            }
        }
    }

    if (pickProfile) ProfilePickerDialog(vm, ui.profiles.profiles, profile?.id, "Browse for…") { pickProfile = false }

    opened?.let { proj ->
        val cat = catalog
        var files by remember(proj) { mutableStateOf<List<CatalogFile>?>(null) }
        var filesError by remember(proj) { mutableStateOf<String?>(null) }
        var busy by remember(proj) { mutableStateOf<String?>(null) }
        LaunchedEffect(proj) {
            val r = withContext(Dispatchers.IO) { runCatching { cat.files(proj.id, gameVersion, loader) } }
            files = r.getOrDefault(emptyList()); filesError = r.exceptionOrNull()?.message
        }
        val key = ContentIndex.key(proj.source, proj.id)
        val have = installed[key]
        val knownUpdate = updatesByKey[key]
        val latestFile = knownUpdate?.let { u ->
            files?.firstOrNull { FsUtil.safeFileName(it.fileName).equals(FsUtil.safeFileName(u.latest.fileName), ignoreCase = true) } ?: u.latest
        } ?: files?.firstOrNull()
        val cleanHaveName = have?.fileName?.removeSuffix(".disabled")
        val haveIdx = if (have == null || files == null) -1 else files!!.indexOfFirst {
            cleanHaveName.equals(FsUtil.safeFileName(it.fileName), ignoreCase = true) ||
                (have.versionName.isNotBlank() && have.versionName == it.versionName)
        }
        val isLatestInstalled = have != null && latestFile != null && (
            cleanHaveName.equals(FsUtil.safeFileName(latestFile.fileName), ignoreCase = true) ||
                (have.versionName.isNotBlank() && have.versionName == latestFile.versionName)
            )
        val updateAvailable = knownUpdate != null || (have != null && latestFile != null && !isLatestInstalled && (haveIdx > 0 || (haveIdx == -1 && !files.isNullOrEmpty())))
        fun installOrUpdate(f: CatalogFile, isUpdateAction: Boolean) {
            if (kind == ProjectKind.MODPACK) {
                if (vm.installModpackFromCatalog(f, proj.title, proj.iconUrl)) {
                    vm.toast("Installing ${proj.title}. Tap the download bubble for progress.")
                    opened = null
                }
                return
            }
            if (profile == null) { vm.toast("Select a profile first"); return }
            val verb = if (isUpdateAction) "Updating" else "Installing"
            busy = if (f.requiredDependencies.isNotEmpty()) "$verb with required dependencies…" else "$verb…"
            scope.launch {
                val r = vm.installCatalogFile(cat, proj.title, f, kind, profile, proj.iconUrl)
                busy = null; installedTick++
                r.onSuccess {
                    vm.toast(if (isUpdateAction) "Updated ${proj.title} to ${f.versionName}!" else it.summary(proj.title))
                    opened = null
                }.onFailure { vm.toast("${if (isUpdateAction) "Update" else "Install"} failed: ${it.message}") }
            }
        }

        GlassDialog({ if (busy == null) opened = null }, proj.title, widthFraction = 0.82f, icon = kindIcon(kind), tint = tintFor(kindIcon(kind)), buttons = {
            if (updateAvailable && latestFile != null && busy == null && profile != null) {
                GlassButton("Update to ${latestFile.versionName}", { installOrUpdate(latestFile, true) },
                    style = GlassStyle.SUCCESS, icon = "refresh", height = 34.dp, fontSize = 10.sp)
                Spacer(Modifier.width(8.dp))
            }
            if (busy != null) { GlassProgress(null, Modifier.width(120.dp)); Spacer(Modifier.width(8.dp)) }
            GlassButton("Close", { opened = null }, enabled = busy == null)
        }) {
            Row {
                ArtSlot(size = 60.dp) { RemoteImage(proj.iconUrl, 48.dp, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)), fallbackIcon = kindIcon(kind)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${proj.author?.let { "by $it · " } ?: ""}${compactCount(proj.downloads)} downloads · ${proj.source}", color = p.textMuted, fontSize = 11.sp)
                    Text(proj.description, color = p.textSecondary, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (proj.categories.isNotEmpty()) Box(Modifier.padding(top = 6.dp)) { FlowRowCompat { proj.categories.take(6).forEach { Chip(it) } } }
                    if (have != null) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Badge("INSTALLED · ${have.versionName.ifBlank { have.fileName }}", icon = "check")
                        if (updateAvailable && latestFile != null) {
                            Badge("UPDATE AVAILABLE", p.warning, icon = "refresh")
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            busy?.let { Text(it, color = p.text, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)) }
            when {
                files == null -> GlassProgress(null)
                files!!.isEmpty() -> Text(filesError?.let { "Could not load files: $it" } ?: "No file is compatible with ${gameVersion ?: "this"}${loader?.let { " · $it" } ?: ""}.", color = p.warning, fontSize = 12.sp)
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    files!!.take(15).forEachIndexed { fi, f ->
                        val thisInstalled = cleanHaveName != null && (
                            cleanHaveName.equals(FsUtil.safeFileName(f.fileName), ignoreCase = true) ||
                                (have?.versionName?.isNotBlank() == true && have.versionName == f.versionName)
                            )
                        val isLatest = latestFile != null && FsUtil.safeFileName(f.fileName).equals(FsUtil.safeFileName(latestFile.fileName), ignoreCase = true)
                        val isUpdate = updateAvailable && !thisInstalled && isLatest
                        Row(Modifier.fillMaxWidth().staggerIn(fi).glass(androidx.compose.foundation.shape.RoundedCornerShape(14.dp), elevation = 0.dp, fill = Color(0x0FFFFFFF)).padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(f.versionName, color = p.text, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (thisInstalled) {
                                        Spacer(Modifier.width(6.dp))
                                        Badge("CURRENT", icon = "check")
                                    } else if (isUpdate) {
                                        Spacer(Modifier.width(6.dp))
                                        Badge("NEWEST", p.accent, icon = "bolt")
                                    }
                                }
                                Text(listOfNotNull(f.fileName, f.size?.let(::formatBytes), f.gameVersions.take(3).joinToString().ifBlank { null },
                                    if (f.requiredDependencies.isNotEmpty()) "+${f.requiredDependencies.size} required" else null).joinToString(" · "),
                                    color = p.textMuted, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            when {
                                thisInstalled -> Badge("INSTALLED", icon = "check")
                                kind == ProjectKind.MOD && vanillaForMods -> Badge("NEEDS FABRIC", p.warning)
                                isUpdate -> GlassButton("Update", { installOrUpdate(f, true) },
                                    style = GlassStyle.SUCCESS, enabled = busy == null, icon = "refresh", height = 32.dp, fontSize = 11.sp)
                                else -> GlassButton(if (kind == ProjectKind.MODPACK) "Install pack" else if (have != null) "Switch" else "Install",
                                    { installOrUpdate(f, false) },
                                    style = if (have != null) GlassStyle.GLASS else GlassStyle.PRIMARY, enabled = busy == null, icon = "download", height = 32.dp, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The Mods results of the browser for a CS Engine (Rust edition) profile: the engine's own list (built-in mods and
 * sandboxed .hmod downloads, SHA-256 checked) in the same grid as Modrinth/CurseForge results. Java mods are not shown
 * because they cannot run on the engine. Install / turn on / remove act on the profile right away; the in-game Mods
 * screen reads the same files.
 */
@Composable
private fun CsEngineModResults(vm: LauncherViewModel, profile: pro.cslauncher.core.profile.Profile, query: String, modifier: Modifier) {
    val p = LocalPalette.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val gameDir = remember(profile.id, profile.gameDirMode) { profile.gameDir(Services.dirs).toFile() }
    var reload by remember { mutableIntStateOf(0) }
    var index by remember { mutableStateOf<pro.cslauncher.app.engine.CsEngineMods.Index?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var states by remember(profile.id) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var stamp by remember { mutableIntStateOf(0) }
    val busy = remember { mutableStateMapOf<String, Long>() }
    var removing by remember { mutableStateOf<pro.cslauncher.core.engine.CsEngineModEntry?>(null) }
    LaunchedEffect(reload) {
        loading = true; error = null
        pro.cslauncher.app.engine.CsEngineMods.loadIndex(ctx).onSuccess { index = it }.onFailure { error = it.message ?: "Offline" }
        loading = false
    }
    LaunchedEffect(stamp, profile.id) { states = withContext(Dispatchers.IO) { pro.cslauncher.app.engine.CsEngineMods.modStates(gameDir) } }
    val shown = remember(index, query) {
        val q = query.trim().lowercase()
        index?.entries.orEmpty().filter { e ->
            e.kind != pro.cslauncher.core.engine.CsEngineModEntry.Kind.RESOURCE_PACK &&
                (q.isEmpty() || "${e.name} ${e.id} ${e.summary} ${e.authors}".lowercase().contains(q))
        }.sortedWith(compareByDescending<pro.cslauncher.core.engine.CsEngineModEntry> { it.available }.thenBy { it.name.lowercase() })
    }
    fun install(e: pro.cslauncher.core.engine.CsEngineModEntry) {
        if (!e.available) { vm.toast("${e.name} is not available in this engine build" + (e.unavailableReason?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")); return }
        busy[e.id] = 0
        scope.launch {
            pro.cslauncher.app.engine.CsEngineMods.install(gameDir, e) { d -> busy[e.id] = (busy[e.id] ?: 0) + d }
                .onSuccess { vm.toast("${e.name} is on for ${profile.name}. Toggle it in game under Options › Mods.") }
                .onFailure { vm.toast("${e.name}: ${it.message ?: "download failed"}") }
            busy.remove(e.id); stamp++
        }
    }
    Column(modifier) {
        if (index?.cached == true) Text("Offline: showing the last saved CS Engine mod list.", color = p.warning, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
        when {
            loading && index == null -> GlassProgress(null, Modifier.padding(top = 12.dp))
            index == null -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Could not load the CS Engine mod list: ${error ?: "offline"}", color = p.danger, fontSize = 12.sp, modifier = Modifier.weight(1f))
                GlassButton("Retry", { reload++ }, icon = "refresh", height = 32.dp, fontSize = 11.sp)
            }
            shown.isEmpty() -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState("pickaxe", "Nothing found", if (query.isBlank()) "The CS Engine mod list is empty right now." else "No CS Engine mod matches “${query.trim()}”.")
            }
            else -> LazyVerticalGrid(GridCells.Adaptive(290.dp), Modifier.fillMaxSize(), rememberLazyGridState(), PaddingValues(top = 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(shown, key = { _, e -> e.id }) { i, e ->
                    val installed = pro.cslauncher.app.engine.CsEngineMods.isInstalled(gameDir, e, states)
                    val native = e.kind == pro.cslauncher.core.engine.CsEngineModEntry.Kind.NATIVE
                    GlassCard(Modifier.fillMaxWidth().staggerIn(i), padding = 9.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ArtSlot(size = 50.dp) { RemoteImage(e.icon, 40.dp, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), fallbackIcon = "pickaxe") }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(e.name, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    Spacer(Modifier.width(4.dp))
                                    if (installed) Badge("INSTALLED", icon = "check") else Badge(if (native) "BUILT-IN" else ".HMOD", p.textSecondary)
                                }
                                Text(listOf(e.version, e.authors.takeIf { it.isNotBlank() }?.let { "by $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                                    color = p.textMuted, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (e.summary.isNotBlank()) Text(e.summary, color = p.textSecondary, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                                if (!e.available) Text("Not available in this engine build" + (e.unavailableReason?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""),
                                    color = p.warning, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            val b = busy[e.id]
                            when {
                                b != null -> GlassButton(if (b > 0) formatBytes(b) else "…", {}, enabled = false, height = 32.dp, fontSize = 10.sp)
                                installed -> GlassButton("Remove", { removing = e }, style = GlassStyle.DANGER, icon = "trash", height = 32.dp, fontSize = 10.sp)
                                else -> GlassButton(if (native) "Turn on" else "Install", { install(e) }, style = GlassStyle.PRIMARY,
                                    icon = if (native) "check" else "download", height = 32.dp, fontSize = 10.sp, enabled = e.available)
                            }
                        }
                    }
                }
            }
        }
    }
    removing?.let { e ->
        ConfirmDialog("Remove ${e.name}?", if (e.kind == pro.cslauncher.core.engine.CsEngineModEntry.Kind.NATIVE) "It is turned off and leaves the in-game Mods list. It stays built into the engine." else "The file is deleted from this profile. Worlds are not touched.",
            "Remove", destructive = true, onConfirm = {
                removing = null
                scope.launch { withContext(Dispatchers.IO) { runCatching { pro.cslauncher.app.engine.CsEngineMods.remove(gameDir, e) } }; stamp++ }
            }, onDismiss = { removing = null })
    }
}
