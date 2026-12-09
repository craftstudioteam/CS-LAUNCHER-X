package pro.cslauncher.app.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.*
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

enum class ContentSection(val title: String) {
    MODS("Mods"),
    RESOURCE_PACKS("Resource packs"),
    SHADERS("Shader packs"),
    WORLDS("Worlds"),
    SCREENSHOTS("Screenshots"),
    RECORDINGS("Recordings")
}

private enum class ContentFilter(val label: String) { ALL("All"), ENABLED("On"), DISABLED("Off") }

private data class Entry(
    val key: String,
    val title: String,
    val subtitle: String,
    val path: Path,
    val enabled: Boolean? = null,
    val warning: String? = null,
    val archiveIcon: String? = null
)

@Composable
fun ContentScreen(vm: LauncherViewModel, section: ContentSection, onBack: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val profile = ui.selected
    if (profile != null && profile.isNativeEngine && !profile.isCsEngine && section in setOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS, ContentSection.SHADERS)) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text("This native engine's content is not available yet", color = p.text, fontWeight = FontWeight.Bold)
            Text("This profile is isolated; Java and Horizon mods are not installed into it.", color = p.textSecondary)
        }
        return
    }
    if (profile != null && profile.isCsEngine && section == ContentSection.SHADERS) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Shader packs · ${profile.name}", onBack)
            Text("Java shader packs are not supported by CS Engine. Choose a Java instance with Iris or OptiFine.",
                color = p.textSecondary, modifier = Modifier.padding(16.dp))
        }
        return
    }
    if (profile != null && profile.isCsEngine && section in listOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS)) {
        CsEngineContentScreen(vm, profile, packs = section != ContentSection.MODS, onBack = onBack)
        return
    }
    val scope = rememberCoroutineScope()
    val gameDir = profile?.gameDir(Services.dirs)
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<Entry?>(null) }
    var indexedPacks by remember(gameDir, section) { mutableStateOf<List<IndexedContent>>(emptyList()) }
    var updatingPack by remember(gameDir, section) { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<Int?>(null) }
    var searchQuery by rememberSaveable(section) { mutableStateOf("") }
    var filter by rememberSaveable(section) { mutableStateOf(ContentFilter.ALL) }
    val trash = Services.dirs.backups.resolve("trash")
    val modUpdatesAll by vm.modUpdates.collectAsStateWithLifecycle()
    val modUpdates = modUpdatesAll?.takeIf { section == ContentSection.MODS && it.profileId == profile?.id }
    val canUpdate = section == ContentSection.MODS && LoaderTypeId.of(profile?.loader?.type) != null
    fun baseName(path: Path) = path.fileName.toString().removeSuffix(".disabled")

    LaunchedEffect(section, refresh, gameDir) {
        entries = withContext(Dispatchers.IO) {
            runCatching {
                when (section) {
                    ContentSection.MODS -> gameDir?.let { gd ->
                        val mm = ModManager(gd)
                        val findings = profile.let { pr -> runCatching { mm.checkCompatibility(pr.versionId, pr.loader?.type, vm.javaMajorFor(pr)) }.getOrDefault(emptyList()) }
                        mm.list().map { m ->
                            Entry(
                                m.file.toString(),
                                m.name,
                                listOfNotNull(m.version, m.loaders.joinToString { it.name.lowercase() }, formatBytes(m.sizeBytes)).joinToString(" · "),
                                m.file,
                                m.enabled,
                                findings.filter { it.file == m.file && it.severity != "info" }.joinToString("; ") { it.message }.ifBlank { m.metadataError },
                                m.iconPath
                            )
                        }
                    }
                    ContentSection.RESOURCE_PACKS -> gameDir?.let { gd ->
                        val rp = ResourcePackManager(gd); val enabled = rp.enabled().toSet(); val expected = profile.let { PackFormats.expectedFor(it.versionId) }
                        rp.list().map { pk ->
                            Entry(
                                pk.path.toString(),
                                pk.name,
                                "${PackFormats.describe(pk.packFormat)} · ${formatBytes(pk.sizeBytes)}",
                                pk.path,
                                pk.path.fileName.toString() in enabled,
                                pk.problem ?: if (expected != null && pk.packFormat != null && pk.packFormat != expected) "Made for a different version (expected format $expected)" else null,
                                "pack.png"
                            )
                        }
                    }
                    ContentSection.SHADERS -> gameDir?.let { gd ->
                        val sp = ShaderPackManager(gd); val loaderKind = sp.detectLoader(ModManager(gd).list()); val active = sp.active(loaderKind)
                        val warn = sp.warnings(profile.rendererId, loaderKind).joinToString("; ").ifBlank { null }
                        sp.list().map { pk -> Entry(pk.path.toString(), pk.name, formatBytes(pk.sizeBytes), pk.path, pk.path.fileName.toString() == active, warn) }
                    }
                    ContentSection.WORLDS -> gameDir?.let { gd ->
                        WorldManager(gd, Services.dirs.backups.resolve("worlds")).list(computeSize = true).map { w ->
                            Entry(w.dir.toString(), w.levelName ?: w.folderName, listOfNotNull(w.versionName, w.sizeBytes?.let(::formatBytes), w.lastPlayedMs?.let(::relativeTime)).joinToString(" · "), w.dir, warning = w.readError)
                        }
                    }
                    ContentSection.SCREENSHOTS -> gameDir?.resolve("screenshots")?.toFile()?.listFiles { f -> f.extension == "png" }?.sortedByDescending { it.lastModified() }
                        ?.map { Entry(it.path, it.name, formatBytes(it.length()), it.toPath()) }
                    ContentSection.RECORDINGS -> Services.dirs.recordings.toFile().listFiles { f -> f.extension == "mp4" && !f.name.startsWith(".") }?.sortedByDescending { it.lastModified() }
                        ?.map { Entry(it.path, it.name, "${formatBytes(it.length())} · ${relativeTime(it.lastModified())}", it.toPath()) }
                }.orEmpty()
            }.getOrElse { vm.toast(it.message); emptyList() }
        }
        indexedPacks = if (gameDir != null && section in setOf(ContentSection.RESOURCE_PACKS, ContentSection.SHADERS))
            withContext(Dispatchers.IO) { runCatching { ContentIndex(gameDir).load() }.getOrDefault(emptyList()) }
        else emptyList()
    }

    fun updatePack(e: Entry) {
        if (gameDir == null || profile == null || updatingPack != null) return
        if (vm.ui.value.gameRunning || vm.ui.value.engineRunning || vm.ui.value.launching) {
            vm.toast("Close the game before updating content"); return
        }
        updatingPack = e.key
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val kind = if (section == ContentSection.RESOURCE_PACKS) ProjectKind.RESOURCE_PACK else ProjectKind.SHADER
                        val localName = e.path.fileName.toString()
                        val indexed = indexedPacks.firstOrNull { it.kind == kind.name && it.fileName == localName }
                        val found = indexed ?: run {
                            require(Files.isRegularFile(e.path)) { "Folder packs cannot be automatically updated" }
                            val ref = ModrinthCatalog(Services.http).projectForFile(pro.cslauncher.core.util.Hashing.sha1(e.path))
                                ?: error("No catalog match. Update manually using Browse or Import.")
                            IndexedContent("modrinth", ref.id, e.title, localName, kind.name, "")
                        }
                        val catalog: ContentCatalog = when (found.source.lowercase()) {
                            "modrinth" -> ModrinthCatalog(Services.http)
                            "curseforge" -> CurseForgeCatalog(Services.http, pro.cslauncher.app.content.CurseForgeKey.effective())
                            else -> error("This pack has no supported catalog source")
                        }
                        require(catalog.available) { "This catalog is unavailable; check its API key" }
                        val latest = catalog.files(found.projectId, vm.catalogGameVersion(profile), vm.profileLoaderId(profile, kind)).firstOrNull()
                            ?: error("No compatible update is available for this Minecraft version")
                        check(vm.ui.value.selected?.id == profile.id && !vm.ui.value.gameRunning && !vm.ui.value.engineRunning && !vm.ui.value.launching) {
                            "Instance changed or game started; update cancelled"
                        }
                        CatalogPackUpdater(Services.downloads).update(gameDir, found, latest)
                    }
                }
                result.onSuccess { vm.toast(if (it) "Updated ${e.title}" else "${e.title} is up to date"); refresh++ }
                    .onFailure { vm.toast(it.message ?: "Could not update pack") }
            } finally { updatingPack = null }
        }
    }

    fun act(block: () -> Unit) = scope.launch {
        if (section in setOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS, ContentSection.SHADERS) &&
            (vm.ui.value.gameRunning || vm.ui.value.engineRunning || vm.ui.value.launching)) {
            vm.toast("Close the game before changing this instance's content")
            return@launch
        }
        withContext(Dispatchers.IO) { runCatching(block).onFailure { vm.toast(it.message) } }
        refresh++
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || gameDir == null) return@rememberLauncherForActivityResult
        act {
            val f = copyToCache(ctx, uri).toPath()
            try {
                when (section) {
                    ContentSection.MODS -> ModManager(gameDir).import(f)
                    ContentSection.RESOURCE_PACKS -> ResourcePackManager(gameDir).import(f)
                    ContentSection.SHADERS -> ShaderPackManager(gameDir).import(f)
                    ContentSection.WORLDS -> WorldManager(gameDir, Services.dirs.backups.resolve("worlds")).import(f)
                    else -> {}
                }
            } finally {
                Files.deleteIfExists(f)
            }
            vm.toast("Imported ${f.fileName}")
        }
    }

    fun share(path: Path, mime: String, view: Boolean = false) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", path.toFile())
        val i = if (view) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime) else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        ctx.startActivity(Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val supportsToggleFilter = section in setOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS, ContentSection.SHADERS)
    val enabledCount = remember(entries) { entries.count { it.enabled == true } }
    val disabledCount = remember(entries) { entries.count { it.enabled == false } }
    val filteredEntries = remember(entries, searchQuery, filter, supportsToggleFilter) {
        entries.filter { e ->
            val matchQuery = searchQuery.isBlank() ||
                e.title.contains(searchQuery, ignoreCase = true) ||
                e.subtitle.contains(searchQuery, ignoreCase = true)
            val matchState = !supportsToggleFilter || when (filter) {
                ContentFilter.ALL -> true
                ContentFilter.ENABLED -> e.enabled == true
                ContentFilter.DISABLED -> e.enabled == false
            }
            matchQuery && matchState
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(section.title + (profile?.let { " · ${it.name}" } ?: ""), onBack) {
            if (section in setOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS, ContentSection.SHADERS, ContentSection.WORLDS)) {
                HeaderAction("Import", "folder", { importer.launch(arrayOf("application/zip", "application/java-archive", "application/octet-stream", "*/*")) })
            }
            if (canUpdate && profile != null) {
                HeaderAction(
                    if (modUpdates?.checking == true) "Checking…" else "Updates",
                    "refresh",
                    { vm.checkModUpdates(profile) },
                    style = if (modUpdates?.result?.updates?.isNotEmpty() == true) GlassStyle.PRIMARY else GlassStyle.GLASS,
                    enabled = modUpdates?.checking != true && modUpdates?.updating.isNullOrEmpty() && entries.isNotEmpty() &&
                        !ui.gameRunning && !ui.engineRunning && !ui.launching
                )
            }
        }

        if (profile == null && section != ContentSection.RECORDINGS) {
            Text("Select a profile first.", color = p.textMuted, modifier = Modifier.padding(16.dp))
            return@Column
        }

        // Sleek Filter & Search Toolbar
        if (entries.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .glass(RoundedCornerShape(14.dp), fill = Color(0x30090D16))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    GlassTextField(searchQuery, { searchQuery = it }, placeholder = "Search ${section.title.lowercase()}…", leadingIcon = "search")
                }
                if (supportsToggleFilter) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        ContentFilter.entries.forEach { cf ->
                            val count = when (cf) {
                                ContentFilter.ALL -> entries.size
                                ContentFilter.ENABLED -> enabledCount
                                ContentFilter.DISABLED -> disabledCount
                            }
                            val sel = filter == cf
                            GlassButton(
                                "${cf.label} ($count)",
                                { filter = cf },
                                style = if (sel) GlassStyle.SELECTED else GlassStyle.GLASS,
                                height = 30.dp,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }

        if (canUpdate && profile != null && modUpdates != null) {
            ModUpdateBanner(modUpdates, onUpdateAll = { list -> vm.updateMods(profile, list) { refresh++ } })
        }

        if (filteredEntries.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                EmptyState(
                    when (section) {
                        ContentSection.MODS -> "pickaxe"
                        ContentSection.WORLDS -> "world"
                        ContentSection.SCREENSHOTS -> "image"
                        ContentSection.RECORDINGS -> "record"
                        else -> "painting"
                    },
                    if (entries.isEmpty()) "Nothing here yet" else "No matching ${section.title.lowercase()}",
                    if (entries.isEmpty() && section !in setOf(ContentSection.SCREENSHOTS, ContentSection.RECORDINGS, ContentSection.WORLDS)) {
                        "Use Discover to install ${section.title.lowercase()}, or tap Import above."
                    } else null
                )
            }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(if (section == ContentSection.SCREENSHOTS || section == ContentSection.RECORDINGS) 220.dp else 310.dp),
                Modifier.fillMaxSize().padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 14.dp)
            ) {
                itemsIndexed(filteredEntries, key = { _, it -> it.key }) { i, e ->
                    val inline = section == ContentSection.MODS || section == ContentSection.RESOURCE_PACKS
                    val media = section == ContentSection.SCREENSHOTS || section == ContentSection.RECORDINGS
                    val isActive = e.enabled == true
                    val borderCol = when (e.enabled) {
                        true -> p.accent.copy(alpha = 0.5f)
                        false -> Color(0x18FFFFFF)
                        null -> Color(0x22FFFFFF)
                    }

                    if (section in setOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS, ContentSection.SHADERS)) {
                        val upd = if (section == ContentSection.MODS) modUpdates?.result?.updates?.firstOrNull { baseName(it.file) == baseName(e.path) } else null
                        val packIndex = indexedPacks.firstOrNull { it.fileName == e.path.fileName.toString() }
                        ManagedContentCard(
                            entry = e, section = section, indexed = packIndex, revision = refresh, index = i,
                            update = upd, updateBusy = updatingPack == e.key || (upd != null && upd.file.toString() in modUpdates?.updating.orEmpty()),
                            updateAllowed = updatingPack == null,
                            changesAllowed = !ui.gameRunning && !ui.engineRunning && !ui.launching,
                            onToggle = { on -> act {
                                when (section) {
                                    ContentSection.MODS -> ModManager(gameDir!!).list().firstOrNull { it.file == e.path }?.let { ModManager(gameDir).setEnabled(it, on) }
                                    ContentSection.RESOURCE_PACKS -> { val rp = ResourcePackManager(gameDir!!); val name = e.path.fileName.toString(); rp.setEnabledOrder(if (on) rp.enabled() + name else rp.enabled() - name) }
                                    ContentSection.SHADERS -> { val sp = ShaderPackManager(gameDir!!); sp.setActive(sp.detectLoader(ModManager(gameDir).list()), if (on) e.path.fileName.toString() else null) }
                                    else -> {}
                                }
                            } },
                            onUpdate = { if (section == ContentSection.MODS && upd != null && profile != null) vm.updateMods(profile, listOf(upd)) { refresh++ } else updatePack(e) },
                            onDelete = { confirm = e }
                        )
                    } else {
                    GlassCard(
                        Modifier.animateItem(fadeInSpec = tween(200), placementSpec = spring(0.8f, 440f))
                            .staggerIn(i)
                            .fillMaxWidth()
                            .animateContentSize(spring(0.82f, 440f))
                            .border(1.dp, borderCol, CardShape),
                        selected = isActive,
                        padding = 10.dp
                    ) {
                        if (media) {
                            MediaThumb(
                                e.path.toFile(),
                                video = section == ContentSection.RECORDINGS,
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).padding(bottom = 6.dp)
                                    .pressable(scaleTo = 0.97f) { viewer = i }
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val dimmed = if (e.enabled == false) 0.72f else 1f
                            if (section in setOf(ContentSection.MODS, ContentSection.RESOURCE_PACKS, ContentSection.SHADERS, ContentSection.WORLDS)) {
                                ArtSlot(size = 44.dp, modifier = Modifier.alpha(dimmed)) {
                                    val fallback = when (section) {
                                        ContentSection.MODS -> "pickaxe"
                                        ContentSection.WORLDS -> "world"
                                        ContentSection.SHADERS -> "sun"
                                        else -> "painting"
                                    }
                                    BytesImage("icon:" + e.key + ":" + (e.archiveIcon ?: ""), {
                                        if (section == ContentSection.WORLDS) e.path.resolve("icon.png").toFile().takeIf { it.isFile && it.length() < (1 shl 20) }?.readBytes()
                                        else ModInspector.readIcon(e.path, e.archiveIcon)
                                    }, 32.dp, fallbackIcon = fallback)
                                }
                                Spacer(Modifier.width(10.dp))
                            }

                            Column(Modifier.weight(1f).alpha(dimmed)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(e.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (e.enabled != null) {
                                        Badge(
                                            if (e.enabled) "ON" else "OFF",
                                            if (e.enabled) p.success else p.textMuted
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(e.subtitle, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }

                            if (e.enabled != null && section != ContentSection.SHADERS) {
                                Spacer(Modifier.width(8.dp))
                                GlassSwitch(e.enabled, { on ->
                                    act {
                                        when (section) {
                                            ContentSection.MODS -> {
                                                val gd = gameDir!!
                                                ModManager(gd).list().firstOrNull { it.file == e.path }?.let { ModManager(gd).setEnabled(it, on) }
                                            }
                                            ContentSection.RESOURCE_PACKS -> {
                                                val rp = ResourcePackManager(gameDir!!)
                                                val name = e.path.fileName.toString()
                                                rp.setEnabledOrder(if (on) rp.enabled() + name else rp.enabled() - name)
                                            }
                                            else -> {}
                                        }
                                    }
                                })
                            }
                            if (inline) {
                                Spacer(Modifier.width(6.dp))
                                GlassIconButton("trash", if (section == ContentSection.MODS) "Remove" else "Delete", { confirm = e }, style = GlassStyle.DANGER, size = 30.dp)
                            }
                        }

                        e.warning?.let { warn ->
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(p.warning.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppIcon("warning", size = 12.dp, tint = p.warning)
                                Spacer(Modifier.width(5.dp))
                                Text(warn, color = p.warning, fontSize = 9.5.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        if (section == ContentSection.RESOURCE_PACKS || section == ContentSection.SHADERS) {
                            Spacer(Modifier.height(6.dp))
                            GlassButton(if (updatingPack == e.key) "Checking…" else "Check update", { updatePack(e) },
                                icon = "refresh", height = 28.dp, fontSize = 10.sp,
                                enabled = updatingPack == null && !ui.gameRunning && !ui.engineRunning && !ui.launching)
                        }

                        val upd = if (section == ContentSection.MODS) modUpdates?.result?.updates?.firstOrNull { baseName(it.file) == baseName(e.path) } else null
                        if (upd != null && profile != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(p.accent.copy(alpha = 0.14f))
                                    .border(1.dp, p.accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Update: ${upd.currentVersion} → ${upd.latest.versionName}", color = p.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(6.dp))
                                val busy = upd.file.toString() in modUpdates!!.updating
                                GlassButton(if (busy) "Updating…" else "Update", { vm.updateMods(profile, listOf(upd)) { refresh++ } }, style = GlassStyle.PRIMARY,
                                    enabled = !busy, icon = "download", height = 28.dp, fontSize = 10.sp)
                            }
                        }

                        if (!inline) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                when (section) {
                                    ContentSection.SHADERS -> GlassButton(
                                        if (e.enabled == true) "Deactivate" else "Activate",
                                        {
                                            act {
                                                val sp = ShaderPackManager(gameDir!!)
                                                val l = sp.detectLoader(ModManager(gameDir).list())
                                                sp.setActive(l, if (e.enabled == true) null else e.path.fileName.toString())
                                            }
                                        },
                                        style = if (e.enabled == true) GlassStyle.SELECTED else GlassStyle.GLASS,
                                        height = 30.dp,
                                        fontSize = 10.5.sp
                                    )
                                    ContentSection.WORLDS -> {
                                        GlassButton("Back up", { act { val b = WorldManager(gameDir!!, Services.dirs.backups.resolve("worlds")).backup(e.path); vm.toast("Backup saved: ${b.fileName}") } }, icon = "shield", height = 30.dp, fontSize = 10.5.sp)
                                        GlassButton("Export", {
                                            scope.launch {
                                                val out = File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve("${e.path.fileName}.zip").toPath()
                                                val ok = withContext(Dispatchers.IO) { runCatching { Files.deleteIfExists(out); WorldManager(gameDir!!, Services.dirs.backups.resolve("worlds")).export(e.path, out) } }
                                                ok.exceptionOrNull()?.let { vm.toast(it.message) } ?: shareCache(ctx, out.toFile())
                                            }
                                        }, icon = "upload", height = 30.dp, fontSize = 10.5.sp)
                                    }
                                    ContentSection.SCREENSHOTS -> {
                                        GlassButton("View", { viewer = i }, icon = "eye", style = GlassStyle.PRIMARY, height = 30.dp, fontSize = 10.5.sp)
                                        GlassButton("Share", { share(e.path, "image/png") }, icon = "upload", height = 30.dp, fontSize = 10.5.sp)
                                    }
                                    ContentSection.RECORDINGS -> {
                                        GlassButton("Play", { viewer = i }, icon = "play", style = GlassStyle.PRIMARY, height = 30.dp, fontSize = 10.5.sp)
                                        GlassButton("Share", { share(e.path, "video/mp4") }, icon = "upload", height = 30.dp, fontSize = 10.5.sp)
                                    }
                                    else -> {}
                                }
                                Spacer(Modifier.weight(1f))
                                GlassIconButton("trash", if (section == ContentSection.MODS) "Remove" else "Delete", { confirm = e }, style = GlassStyle.DANGER, size = 30.dp)
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    viewer?.let { start ->
        val video = section == ContentSection.RECORDINGS
        MediaViewer(filteredEntries.map { it.path.toFile() }, start.coerceIn(0, (filteredEntries.size - 1).coerceAtLeast(0)), video, onDismiss = { viewer = null; refresh++ },
            onShare = { f -> share(f.toPath(), if (video) "video/mp4" else "image/png") },
            onDelete = { f ->
                runCatching { pro.cslauncher.core.util.FsUtil.deleteTreeWithin(f.toPath().parent, f.toPath()) }
                    .onFailure { vm.toast(it.message) }.isSuccess
            })
    }

    confirm?.let { e ->
        val text = when (section) {
            ContentSection.WORLDS -> "\"${e.title}\" will be permanently deleted. Make a backup first if you may want it back."
            ContentSection.MODS -> "${e.title} is moved to the launcher trash (backups/trash) and can be restored from there."
            else -> "${e.title} will be deleted."
        }
        ConfirmDialog("Delete?", text, "Delete", destructive = true, onConfirm = {
            act {
                when (section) {
                    ContentSection.MODS -> { val gd = gameDir!!; ModManager(gd).list().firstOrNull { it.file == e.path }?.let { ModManager(gd).remove(it, trash) } }
                    ContentSection.WORLDS -> WorldManager(gameDir!!, Services.dirs.backups.resolve("worlds")).delete(e.path)
                    ContentSection.RESOURCE_PACKS -> {
                        val rp = ResourcePackManager(gameDir!!)
                        pro.cslauncher.core.util.FsUtil.deleteTreeWithin(rp.dir, e.path)
                        rp.setEnabledOrder(rp.enabled() - e.path.fileName.toString())
                    }
                    ContentSection.SHADERS -> {
                        val sp = ShaderPackManager(gameDir!!)
                        val loader = sp.detectLoader(ModManager(gameDir).list())
                        if (sp.active(loader) == e.path.fileName.toString()) sp.setActive(loader, null)
                        pro.cslauncher.core.util.FsUtil.deleteTreeWithin(sp.dir, e.path)
                    }
                    else -> pro.cslauncher.core.util.FsUtil.deleteTreeWithin(e.path.parent, e.path)
                }
            }
        }, onDismiss = { confirm = null })
    }
}

/** Identical footprint whether a warning/update is present or not; no shifting grid when checks finish. */
@Composable
private fun ManagedContentCard(
    entry: Entry, section: ContentSection, indexed: IndexedContent?, revision: Int, index: Int,
    update: ModUpdate?, updateBusy: Boolean, updateAllowed: Boolean, changesAllowed: Boolean,
    onToggle: (Boolean) -> Unit, onUpdate: () -> Unit, onDelete: () -> Unit
) {
    val p = LocalPalette.current
    val active = entry.enabled == true
    val fallback = when (section) { ContentSection.MODS -> "pickaxe"; ContentSection.SHADERS -> "sun"; else -> "painting" }
    val accent = when (section) { ContentSection.MODS -> Color(0xFF75DCAB); ContentSection.SHADERS -> Color(0xFFF4C17B); else -> Color(0xFF79BEFF) }
    GlassCard(Modifier.fillMaxWidth().height(172.dp).staggerIn(index), selected = active, padding = 0.dp) {
        Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
            listOf(accent.copy(alpha = if (active) .13f else .07f), Color.Transparent))).padding(11.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ArtSlot(size = 50.dp) {
                    if (section == ContentSection.MODS) BytesImage("icon:${entry.key}:${entry.archiveIcon}:$revision", {
                        ModInspector.readIcon(entry.path, entry.archiveIcon)
                    }, 40.dp, fallbackIcon = fallback)
                    else PackArtwork(entry.path, indexed, revision, 40.dp, shader = section == ContentSection.SHADERS)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(entry.title, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    Text(entry.subtitle, color = p.textSecondary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    Text(if (active) "●  ENABLED" else "○  DISABLED", color = if (active) p.success else p.textMuted, fontWeight = FontWeight.Bold, fontSize = 8.sp)
                }
                if (update != null) Badge("UPDATE", p.warning, icon = "refresh")
            }
            Spacer(Modifier.height(7.dp))
            Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp))
                .background(if (update != null) p.accent.copy(alpha = .12f) else Color(0x18000000)).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
                val label = when {
                    update != null -> "Update: ${update.currentVersion} → ${update.latest.versionName}"
                    entry.warning != null -> entry.warning
                    section == ContentSection.MODS -> "Manage your installed mod"
                    else -> "Local file · check for updates"
                }
                Text(label, color = if (update != null) p.accent else if (entry.warning != null) p.warning else p.textMuted,
                    fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassSwitch(active, { onToggle(it) }, enabled = changesAllowed)
                Text(if (active) "On" else "Off", color = p.textSecondary, fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                if (section != ContentSection.MODS || update != null) {
                    GlassButton(if (updateBusy) "Checking…" else if (update != null) "Update" else "Update", onUpdate,
                        style = if (update != null) GlassStyle.PRIMARY else GlassStyle.GLASS, icon = "refresh", height = 30.dp, fontSize = 9.sp,
                        enabled = changesAllowed && updateAllowed && !updateBusy)
                }
                GlassIconButton("trash", "Delete ${entry.title}", onDelete, style = GlassStyle.DANGER, size = 30.dp, enabled = changesAllowed)
            }
        }
    }
}

fun shareCache(ctx: android.content.Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Mods screen: result of "Check updates" with Update all. */
@Composable
private fun ModUpdateBanner(st: pro.cslauncher.app.ui.ModUpdatesUi, onUpdateAll: (List<ModUpdate>) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
            .glass(RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val r = st.result
        if (st.checking) {
            CircularProgressIndicator(Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        } else {
            AppIcon(
                if (st.error != null) "warning" else if (r?.updates?.isNotEmpty() == true) "download" else "check",
                size = 16.dp,
                tint = if (st.error != null) p.warning else p.accent,
                modifier = Modifier.padding(end = 10.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    st.checking -> "Checking every mod on Modrinth and CurseForge…"
                    st.error != null -> "Couldn't check for updates"
                    r == null -> ""
                    r.updates.isEmpty() -> "All mods are up to date"
                    else -> "${r.updates.size} update${if (r.updates.size == 1) "" else "s"} available"
                },
                color = p.text,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                lineHeight = 15.sp
            )
            val sub = when {
                st.error != null -> st.error
                r != null -> listOfNotNull(
                    "${r.upToDate} up to date".takeIf { r.upToDate > 0 },
                    "${r.unknown.size} not on Modrinth/CurseForge (can't be checked)".takeIf { r.unknown.isNotEmpty() }
                ).joinToString(" · ").ifBlank { null }
                else -> null
            }
            sub?.let { Text(it, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        val pending = r?.updates.orEmpty().filter { it.file.toString() !in st.updating }
        if (!st.checking && pending.size > 1) {
            GlassButton("Update all (${pending.size})", { onUpdateAll(pending) }, style = GlassStyle.PRIMARY, icon = "download", height = 32.dp, fontSize = 11.sp)
        } else if (st.updating.isNotEmpty()) {
            Text("Updating ${st.updating.size}…", color = p.accent, fontSize = 11.sp)
        }
    }
}
