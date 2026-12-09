package pro.cslauncher.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.app.content.CurseForgeKey
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.*
import pro.cslauncher.core.download.DownloadFailedException
import pro.cslauncher.core.profile.Profile
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

private enum class WorldsTab(val label: String, val icon: String) {
    MINE("My worlds", "world"), WORLDS("Download worlds", "download"), DATAPACKS("Download datapacks", "cube")
}

private val GAME_MODES = listOf("Survival", "Creative", "Adventure", "Spectator")
private val DIFFICULTY_NAMES = listOf("Peaceful", "Easy", "Normal", "Hard")

/** World downloads and datapacks go through the shared download engine (retries, checksum, resume) into the cache first. */
private suspend fun downloadToCache(f: CatalogFile, onProgress: (Float?) -> Unit): Path {
    val dir = Services.dirs.cache.resolve("world-downloads"); Files.createDirectories(dir)
    val task = f.task(dir)
    val r = Services.downloads.downloadAll("World content: ${f.fileName}", listOf(task)) { bp ->
        onProgress(if (bp.totalBytes > 0) (bp.downloadedBytes.toFloat() / bp.totalBytes).coerceIn(0f, 1f) else null)
    }
    if (!r.ok) throw DownloadFailedException(r)
    return task.destination
}

/** Any picked image → centre-cropped 64×64 PNG (what Minecraft shows in the world list). */
private fun worldIconPng(bytes: ByteArray): ByteArray {
    val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("That file is not an image")
    val side = minOf(src.width, src.height)
    val out = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(src, Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2), Rect(0, 0, 64, 64), Paint(Paint.FILTER_BITMAP_FLAG))
    return ByteArrayOutputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
}

/**
 * World management: every world feature of the launcher in one place: list and search, play straight into a world,
 * rename (name and folder), icon, duplicate, game mode / difficulty / cheats / hardcore, game rules, datapacks (on/off,
 * add, remove), backups (make, restore, share, delete), import, export, delete, plus a browser for worlds (CurseForge)
 * and datapacks (Modrinth + CurseForge).
 */
@Composable
fun WorldsScreen(vm: LauncherViewModel, onBack: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val javaProfiles = ui.profiles.profiles.filter { !it.isNativeEngine }
    var profileId by rememberSaveable { mutableStateOf(ui.selected?.takeIf { !it.isNativeEngine }?.id ?: javaProfiles.firstOrNull()?.id) }
    val profile = javaProfiles.firstOrNull { it.id == profileId } ?: javaProfiles.firstOrNull()
    var tab by rememberSaveable { mutableStateOf(WorldsTab.MINE) }
    var pickProfile by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var selectedFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }

    val manager = remember(profile?.id, profile?.folder) { profile?.let { WorldManager(it.gameDir(Services.dirs), Services.dirs.backups.resolve("worlds")) } }
    val worlds by produceState(emptyList<WorldInfo>(), manager, refresh) {
        value = withContext(Dispatchers.IO) { runCatching { manager?.list(computeSize = true).orEmpty() }.getOrElse { vm.toast(it.message); emptyList() } }
    }
    val world = worlds.firstOrNull { it.folderName == selectedFolder } ?: worlds.firstOrNull()

    fun act(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { block() }.onFailure { vm.toast(it.message ?: it.javaClass.simpleName) } }
            busy = null; refresh++
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val m = manager ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        act("Importing world…") {
            val f = copyToCache(ctx, uri).toPath()
            try { val w = m.import(f); selectedFolder = w.folderName; vm.toast("Imported “${w.levelName ?: w.folderName}”") } finally { Files.deleteIfExists(f) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("World management", onBack) {
            HeaderAction(profile?.let { "${it.name} · ${it.versionId}" } ?: "Choose instance", "list", { pickProfile = true }, compact = true)
            HeaderAction("Import world", "folder", { importer.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) }, enabled = manager != null)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassSegmented(WorldsTab.entries, tab, { it.label }, { tab = it }, Modifier.weight(1f), icon = { it.icon }, height = 34.dp, scrollable = false)
            busy?.let { Spacer(Modifier.width(10.dp)); GlassProgress(null, Modifier.width(80.dp)); Spacer(Modifier.width(6.dp)); Text(it, color = p.textSecondary, fontSize = 10.sp, maxLines = 1) }
        }
        Spacer(Modifier.height(8.dp))
        if (profile == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState("world", "No Java instance yet", "Create an instance first. CS Engine instances keep their worlds inside the engine (manage them in game).")
            }
            return@Column
        }
        when (tab) {
            WorldsTab.MINE -> MyWorlds(vm, profile, manager!!, worlds, world, query, { query = it }, { selectedFolder = it }, busy != null, ::act,
                onImport = { importer.launch(arrayOf("application/zip", "*/*")) }, onBrowse = { tab = it })
            WorldsTab.WORLDS, WorldsTab.DATAPACKS -> WorldBrowser(vm, profile, manager!!, worlds, world, datapacks = tab == WorldsTab.DATAPACKS,
                busy = busy != null, act = ::act, onInstalledWorld = { folder -> selectedFolder = folder; tab = WorldsTab.MINE })
        }
    }

    if (pickProfile) GlassDialog({ pickProfile = false }, "Worlds of…", icon = "world", buttons = { GlassButton("Close", { pickProfile = false }) }) {
        if (javaProfiles.isEmpty()) Text("No Java instances.", color = p.textMuted, fontSize = 12.sp)
        javaProfiles.forEach { pr ->
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 6.dp), selected = pr.id == profile?.id, padding = 9.dp, onClick = { profileId = pr.id; selectedFolder = null; pickProfile = false }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ArtSlot(30.dp) { ArtIcon(profileIcon(pr), size = 18.dp) }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(pr.name, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${pr.versionId}${pr.loader?.type?.let { " · ${it.name.lowercase()}" } ?: ""}", color = p.textMuted, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

// =====================================================================================================================
// My worlds: list + everything about the selected world
// =====================================================================================================================

@Composable
private fun MyWorlds(vm: LauncherViewModel, profile: Profile, m: WorldManager, worlds: List<WorldInfo>, world: WorldInfo?, query: String, onQuery: (String) -> Unit,
                     onSelect: (String) -> Unit, busy: Boolean, act: (String, suspend () -> Unit) -> Unit, onImport: () -> Unit, onBrowse: (WorldsTab) -> Unit) {
    val p = LocalPalette.current
    val shown = remember(worlds, query) { val q = query.trim().lowercase(); if (q.isEmpty()) worlds else worlds.filter { (it.levelName ?: "").lowercase().contains(q) || it.folderName.lowercase().contains(q) } }
    Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(290.dp).fillMaxHeight()) {
            GlassTextField(query, onQuery, Modifier.fillMaxWidth(), placeholder = "Search ${worlds.size} worlds", leadingIcon = "search")
            Spacer(Modifier.height(6.dp))
            if (worlds.isEmpty()) {
                EmptyState("world", "No worlds yet", "Play the game, import a world zip, or download one.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassButton("Import", onImport, icon = "folder", height = 32.dp, fontSize = 11.sp)
                        GlassButton("Download", { onBrowse(WorldsTab.WORLDS) }, icon = "download", style = GlassStyle.PRIMARY, height = 32.dp, fontSize = 11.sp)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(shown, key = { _, w -> w.folderName }) { i, w ->
                    val isSelected = w.folderName == world?.folderName
                    val cardScale by animateFloatAsState(
                        if (isSelected) 1.02f else 1.0f,
                        spring(0.75f, 400f),
                        label = "worldScale"
                    )
                    GlassCard(
                        Modifier.fillMaxWidth()
                            .graphicsLayer {
                                scaleX = cardScale
                                scaleY = cardScale
                            }
                            .then(if (isSelected) Modifier.border(1.5.dp, p.accent.copy(alpha = 0.8f), RoundedCornerShape(12.dp)) else Modifier)
                            .staggerIn(i),
                        selected = isSelected,
                        padding = 8.dp,
                        onClick = { onSelect(w.folderName) }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WorldIcon(w, 42.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(w.levelName ?: w.folderName, color = if (isSelected) Color.White else p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(w.gameMode?.let { GAME_MODES.getOrNull(it) }, w.versionName, w.lastPlayedMs?.let(::relativeTime)).joinToString(" · "),
                                    color = p.textMuted, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                w.readError?.let { Text(it, color = p.warning, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            w.sizeBytes?.let { Text(formatBytes(it), color = if (isSelected) p.accent else p.textMuted, fontSize = 9.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal) }
                        }
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (world == null) EmptyState("world", "Pick a world", "Its settings, datapacks and backups show here.", Modifier.align(Alignment.Center))
            else WorldDetail(vm, profile, m, world, busy, act, onBrowse)
        }
    }
}

@Composable
private fun WorldIcon(w: WorldInfo, size: androidx.compose.ui.unit.Dp) {
    val stamp = remember(w) { runCatching { Files.getLastModifiedTime(w.dir.resolve("icon.png")).toMillis() }.getOrDefault(0L) }
    ArtSlot(size) {
        BytesImage("world:${w.dir}:$stamp", { w.dir.resolve("icon.png").toFile().takeIf { it.isFile && it.length() < (1 shl 20) }?.readBytes() }, size * 0.78f,
            Modifier.clip(RoundedCornerShape(8.dp)), fallbackIcon = "world")
    }
}

@Composable
private fun WorldDetail(vm: LauncherViewModel, profile: Profile, m: WorldManager, w: WorldInfo, busy: Boolean, act: (String, suspend () -> Unit) -> Unit, onBrowse: (WorldsTab) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = w.levelName ?: w.folderName
    var tick by remember(w.dir) { mutableIntStateOf(0) }
    val inUse by produceState(false, w.dir, tick) { value = withContext(Dispatchers.IO) { m.isInUse(w.dir) } }
    val rules by produceState(emptyList<GameRule>(), w.dir, tick, w.lastPlayedMs) { value = withContext(Dispatchers.IO) { m.gameRules(w.dir) } }
    val packs by produceState(emptyList<WorldDatapack>(), w.dir, tick) { value = withContext(Dispatchers.IO) { runCatching { m.datapackStates(w.dir) }.getOrDefault(emptyList()) } }
    val backups by produceState(emptyList<WorldBackup>(), w.dir, tick) { value = withContext(Dispatchers.IO) { m.backups(w.folderName) } }
    var renaming by remember(w.dir) { mutableStateOf(false) }
    var renamingFolder by remember(w.dir) { mutableStateOf(false) }
    var confirmDelete by remember(w.dir) { mutableStateOf(false) }
    var deleteBackup by remember(w.dir) { mutableStateOf<WorldBackup?>(null) }
    var allRules by remember(w.dir) { mutableStateOf(false) }
    // Editable settings (saved together)
    var mode by remember(w.dir, w.gameMode) { mutableStateOf(w.gameMode) }
    var diff by remember(w.dir, w.difficulty) { mutableStateOf(w.difficulty) }
    var cheats by remember(w.dir, w.allowCommands) { mutableStateOf(w.allowCommands) }
    var hard by remember(w.dir, w.hardcore) { mutableStateOf(w.hardcore) }
    val settingsDirty = mode != w.gameMode || diff != w.difficulty || cheats != w.allowCommands || hard != w.hardcore
    fun run(label: String, block: suspend () -> Unit) = act(label) { block(); tick++ }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        run("Setting icon…") { val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot open the picked image"); m.setIcon(w.dir, worldIconPng(bytes)) }
    }
    val packPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        run("Adding datapack…") { val f = copyToCache(ctx, uri).toPath(); try { val info = m.addDatapack(w.dir, f); vm.toast("Added ${info.name}") } finally { Files.deleteIfExists(f) } }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // ------------------------------------------------ header
        GlassCard(
            Modifier.fillMaxWidth()
                .border(1.dp, Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.5f), Color(0x20FFFFFF))), RoundedCornerShape(16.dp)),
            padding = 12.dp,
            strong = true
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.pressable(!busy && !inUse) { iconPicker.launch(arrayOf("image/*")) }
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.5.dp, p.accent.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                ) {
                    WorldIcon(w, 62.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassTitle(name, fontSize = 16.sp)
                        if (inUse) {
                            Spacer(Modifier.width(6.dp))
                            Chip("IN GAME", p.warning)
                        }
                    }
                    Text("Folder: saves/${w.folderName}", color = p.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        w.gameMode?.let { Chip(GAME_MODES.getOrElse(it) { "Mode $it" }) }
                        w.difficulty?.let { Chip(DIFFICULTY_NAMES.getOrElse(it) { "?" }) }
                        if (w.hardcore == true) Chip("Hardcore", p.danger)
                        if (w.allowCommands == true) Chip("Cheats", p.warning)
                        w.versionName?.let { Chip(it) }
                    }
                }
                GlassButton("Play", { vm.playWorld(profile.id, w.folderName) }, icon = "play", style = GlassStyle.PRIMARY, enabled = !busy && !inUse, height = 40.dp)
            }
            if (inUse) Text("This world is open in the game right now. Close it to change it.", color = p.warning, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    InfoRow("Last played", w.lastPlayedMs?.let(::relativeTime) ?: "—")
                    InfoRow("Size", w.sizeBytes?.let(::formatBytes) ?: "—")
                }
                Column(Modifier.weight(1f)) {
                    InfoRow("Seed", w.seed?.toString() ?: "—")
                    InfoRow("Instance", profile.name)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRowCompat {
                val en = !busy && !inUse
                GlassButton("Rename", { renaming = true }, icon = "edit", enabled = en, height = 32.dp, fontSize = 11.sp)
                GlassButton("Folder name", { renamingFolder = true }, icon = "folder", enabled = en, height = 32.dp, fontSize = 11.sp)
                GlassButton("Icon", { iconPicker.launch(arrayOf("image/*")) }, icon = "image", enabled = en, height = 32.dp, fontSize = 11.sp)
                GlassButton("Duplicate", { run("Duplicating…") { val c = m.duplicate(w.dir); vm.toast("Copied as “${c.levelName ?: c.folderName}”") } }, icon = "copy", enabled = en, height = 32.dp, fontSize = 11.sp)
                GlassButton("Back up", { run("Backing up…") { val b = m.backup(w.dir); vm.toast("Backup saved: ${b.fileName}") } }, icon = "shield", enabled = en, height = 32.dp, fontSize = 11.sp)
                GlassButton("Export / share", {
                    scope.launch {
                        val out = File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve("${pro.cslauncher.core.util.FsUtil.safeFileName(name)}.zip").toPath()
                        val ok = withContext(Dispatchers.IO) { runCatching { Files.deleteIfExists(out); m.export(w.dir, out) } }
                        ok.exceptionOrNull()?.let { vm.toast(it.message) } ?: shareCache(ctx, out.toFile())
                    }
                }, icon = "upload", enabled = en, height = 32.dp, fontSize = 11.sp)
                GlassButton("Delete", { confirmDelete = true }, icon = "trash", style = GlassStyle.DANGER, enabled = en, height = 32.dp, fontSize = 11.sp)
            }
        }

        // ------------------------------------------------ settings
        PanelSection("World settings", "settings", Modifier.padding(top = 10.dp), trailing = {
            if (settingsDirty) GlassButton("Save", { run("Saving settings…") { m.editSettings(w.dir, mode.takeIf { it != w.gameMode }, diff.takeIf { it != w.difficulty }, cheats.takeIf { it != w.allowCommands }, hard.takeIf { it != w.hardcore }); vm.toast("World settings saved") } },
                icon = "check", style = GlassStyle.PRIMARY, enabled = !busy && !inUse, height = 30.dp, fontSize = 11.sp)
        }) {
            if (w.readError != null) Text(w.readError!!, color = p.warning, fontSize = 11.sp)
            else {
                ChoiceRow("Game mode", GAME_MODES.indices.toList(), mode ?: 0, label = { GAME_MODES[it] }) { mode = it }
                if (w.difficulty != null) ChoiceRow("Difficulty", DIFFICULTY_NAMES.indices.toList(), diff ?: 2, label = { DIFFICULTY_NAMES[it] }) { diff = it }
                SwitchRow("Allow cheats (commands)", "Lets you use /gamemode, /tp, /give… in this world", cheats == true, enabled = !inUse) { cheats = it }
                SwitchRow("Hardcore", "One life; the world is locked to Hard", hard == true, enabled = !inUse) { hard = it }
                Text("level.dat is backed up (level.dat_cs_backup) before every change.", color = p.textMuted, fontSize = 10.sp)
            }
        }

        // ------------------------------------------------ game rules
        PanelSection("Game rules", "book", Modifier.padding(top = 10.dp)) {
            if (rules.isEmpty()) Text("This world's game rules are not stored in level.dat (newer versions keep them elsewhere, or the world was never opened). Change them in game with /gamerule.",
                color = p.textMuted, fontSize = 11.sp, lineHeight = 14.sp)
            val popular = setOf("keepInventory", "doDaylightCycle", "doWeatherCycle", "doMobSpawning", "mobGriefing", "doFireTick", "doInsomnia", "showCoordinates", "pvp", "doImmediateRespawn")
            val visible = if (allRules) rules else rules.filter { r -> popular.any { r.key.equals(it, true) || r.key.endsWith(":$it", true) || r.key.replace("_", "").equals(it, true) || r.key.substringAfter(':').replace("_", "").equals(it, true) } }.ifEmpty { rules.take(8) }
            visible.forEach { r -> SwitchRow(r.key, null, r.value, enabled = !busy && !inUse) { v -> run("Saving…") { m.setGameRule(w.dir, r.key, v) } } }
            if (rules.size > visible.size || allRules) LinkButton(if (allRules) "Show fewer" else "Show all ${rules.size} rules", { allRules = !allRules }, icon = "list")
        }

        // ------------------------------------------------ datapacks
        PanelSection("Datapacks (${packs.size})", "cube", Modifier.padding(top = 10.dp), trailing = {
            GlassButton("Add file", { packPicker.launch(arrayOf("application/zip", "*/*")) }, icon = "folder", enabled = !busy && !inUse, height = 30.dp, fontSize = 11.sp)
            Spacer(Modifier.width(6.dp))
            GlassButton("Download", { onBrowse(WorldsTab.DATAPACKS) }, icon = "download", style = GlassStyle.PRIMARY, height = 30.dp, fontSize = 11.sp)
        }) {
            if (packs.isEmpty()) Text("No datapacks in this world.", color = p.textMuted, fontSize = 11.sp)
            packs.forEach { dp ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(dp.info.name, color = p.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(dp.info.description?.take(80), formatBytes(dp.info.sizeBytes)).joinToString(" · "), color = p.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        dp.info.problem?.let { Text(it, color = p.warning, fontSize = 10.sp, maxLines = 1) }
                    }
                    GlassSwitch(dp.enabled, { on -> run("Saving…") { m.setDatapackEnabled(w.dir, dp.info.path, on) } }, enabled = !busy && !inUse)
                    Spacer(Modifier.width(6.dp))
                    GlassIconButton("trash", "Remove ${dp.info.name}", { run("Removing…") { m.removeDatapack(w.dir, dp.info.path) } }, style = GlassStyle.DANGER, size = 30.dp, enabled = !busy && !inUse)
                }
            }
            if (packs.isNotEmpty()) Text("On/off takes effect the next time the world loads.", color = p.textMuted, fontSize = 10.sp)
        }

        // ------------------------------------------------ backups
        PanelSection("Backups (${backups.size})", "shield", Modifier.padding(top = 10.dp, bottom = 12.dp), trailing = {
            GlassButton("Back up now", { run("Backing up…") { val b = m.backup(w.dir); vm.toast("Backup saved: ${b.fileName}") } }, icon = "shield", enabled = !busy && !inUse, height = 30.dp, fontSize = 11.sp)
        }) {
            if (backups.isEmpty()) Text("No backups of this world yet.", color = p.textMuted, fontSize = 11.sp)
            backups.forEach { b ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(b.createdMs)), color = p.text, fontSize = 12.sp)
                        Text(formatBytes(b.sizeBytes), color = p.textMuted, fontSize = 10.sp)
                    }
                    GlassButton("Restore as copy", { run("Restoring…") { val r = m.restore(b.file); vm.toast("Restored as “${r.folderName}” (your current world is untouched)") } }, icon = "refresh", enabled = !busy, height = 30.dp, fontSize = 10.sp)
                    Spacer(Modifier.width(6.dp))
                    GlassIconButton("upload", "Share backup", { shareCache(ctx, b.file.toFile()) }, size = 30.dp)
                    Spacer(Modifier.width(6.dp))
                    GlassIconButton("trash", "Delete backup", { deleteBackup = b }, style = GlassStyle.DANGER, size = 30.dp)
                }
            }
        }
    }

    if (renaming) TextPromptDialog("Rename world", "The name shown in Singleplayer", name, "Rename") { v ->
        renaming = false; v?.let { run("Renaming…") { m.rename(w.dir, it.trim()) } }
    }
    if (renamingFolder) TextPromptDialog("Folder name", "The world's folder in saves/ (Quick Play and servers use it)", w.folderName, "Rename folder") { v ->
        renamingFolder = false; v?.let { run("Renaming folder…") { m.renameFolder(w.dir, it) } }
    }
    if (confirmDelete) ConfirmDialog("Delete “$name”?", "The world is deleted permanently. Back it up first if you might want it back${if (backups.isNotEmpty()) " (it has ${backups.size} backups, which are kept)" else ""}.", "Delete", destructive = true,
        onConfirm = { confirmDelete = false; act("Deleting…") { m.delete(w.dir) } }, onDismiss = { confirmDelete = false })
    deleteBackup?.let { b ->
        ConfirmDialog("Delete backup?", "The backup from ${relativeTime(b.createdMs)} is deleted permanently.", "Delete", destructive = true,
            onConfirm = { deleteBackup = null; run("Deleting backup…") { m.deleteBackup(b) } }, onDismiss = { deleteBackup = null })
    }
}

@Composable
private fun TextPromptDialog(title: String, hint: String, initial: String, confirm: String, onDone: (String?) -> Unit) {
    val p = LocalPalette.current
    var text by remember { mutableStateOf(initial) }
    GlassDialog({ onDone(null) }, title, icon = "edit", buttons = {
        GlassButton("Cancel", { onDone(null) })
        Spacer(Modifier.width(8.dp))
        GlassButton(confirm, { if (text.isNotBlank()) onDone(text.trim()) }, style = GlassStyle.PRIMARY, enabled = text.isNotBlank() && text.trim() != initial)
    }) {
        Text(hint, color = p.textMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
        GlassTextField(text, { text = it.take(64) }, Modifier.fillMaxWidth(), placeholder = initial, onDone = { if (text.isNotBlank()) onDone(text.trim()) })
    }
}

// =====================================================================================================================
// Browser: worlds (CurseForge) and datapacks (Modrinth + CurseForge)
// =====================================================================================================================

@Composable
private fun WorldBrowser(vm: LauncherViewModel, profile: Profile, m: WorldManager, worlds: List<WorldInfo>, selectedWorld: WorldInfo?, datapacks: Boolean,
                         busy: Boolean, act: (String, suspend () -> Unit) -> Unit, onInstalledWorld: (String) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val kind = if (datapacks) ProjectKind.DATAPACK else ProjectKind.WORLD
    val cfKey = remember { CurseForgeKey.effective() }
    val catalogs = remember(cfKey, datapacks) {
        if (datapacks) listOf<ContentCatalog>(ModrinthCatalog(Services.http), CurseForgeCatalog(Services.http, cfKey)) else listOf<ContentCatalog>(CurseForgeCatalog(Services.http, cfKey))
    }
    var catalog by remember(datapacks) { mutableStateOf(catalogs.firstOrNull { it.available } ?: catalogs.first()) }
    var query by rememberSaveable(datapacks) { mutableStateOf("") }
    var onlyVersion by rememberSaveable(datapacks) { mutableStateOf(datapacks) }   // datapacks are version-specific; maps usually load in newer versions
    var results by remember(datapacks) { mutableStateOf<List<CatalogProject>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var endReached by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var gen by remember { mutableIntStateOf(0) }
    var opened by remember { mutableStateOf<CatalogProject?>(null) }
    var target by remember(selectedWorld?.folderName) { mutableStateOf(selectedWorld?.folderName ?: worlds.firstOrNull()?.folderName) }
    var pickTarget by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    val grid = rememberLazyGridState()
    val gameVersion = if (onlyVersion) profile.versionId else null
    val loader = if (datapacks && catalog is ModrinthCatalog) "datapack" else null

    fun load(reset: Boolean) {
        if (loading && !reset) return
        val g = if (reset) ++gen else gen
        val offset = if (reset) 0 else results.size
        loading = true; error = null; if (reset) endReached = false
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { catalog.search(query.trim(), kind, gameVersion, null, offset) } }
            if (g != gen) return@launch
            r.onSuccess { page ->
                val merged = if (reset) page else (results + page).distinctBy { it.source + it.id }
                endReached = page.isEmpty() || (!reset && merged.size == results.size); results = merged
                if (reset) grid.scrollToItem(0)
            }.onFailure { error = it.message }
            loading = false
        }
    }
    LaunchedEffect(catalog, gameVersion, datapacks) { if (catalog.available) load(true) }
    LaunchedEffect(grid, results.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.distinctUntilChanged().collect { last ->
            if (results.isNotEmpty() && last >= results.size - 4 && !loading && !endReached && error == null) load(false)
        }
    }

    Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(196.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            SectionTitle("Source", Modifier.padding(top = 0.dp))
            catalogs.forEach { c ->
                val sel = c == catalog
                GlassCard(Modifier.fillMaxWidth().padding(bottom = 4.dp), selected = sel, padding = 8.dp, onClick = { if (c.available) catalog = c }) {
                    Text(if (c.available) c.name else "${c.name} (needs key)", color = if (sel) p.text else p.textSecondary, fontSize = 11.sp)
                }
            }
            if (!datapacks) Text("Modrinth has no worlds, so maps come from CurseForge.", color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp)
            SectionTitle("Filter")
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Only ${profile.versionId}", color = p.text, fontSize = 11.sp, modifier = Modifier.weight(1f)); GlassSwitch(onlyVersion, { onlyVersion = it })
            }
            if (datapacks) {
                SectionTitle("Install into world")
                GlassCard(Modifier.fillMaxWidth(), padding = 8.dp, onClick = { pickTarget = true }) {
                    val tw = worlds.firstOrNull { it.folderName == target }
                    Text(tw?.let { it.levelName ?: it.folderName } ?: if (worlds.isEmpty()) "No worlds yet" else "Choose a world", color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Tap to change", color = p.textMuted, fontSize = 9.sp)
                }
            } else Text("Downloaded worlds go into ${profile.name}'s saves folder; your existing worlds are never overwritten.", color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp, modifier = Modifier.padding(top = 8.dp))
            if (progress != null || busy) { Spacer(Modifier.height(10.dp)); GlassProgress(progress) }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassTextField(query, { query = it }, Modifier.weight(1f), placeholder = if (datapacks) "Search datapacks" else "Search worlds and maps", onDone = { load(true) }, leadingIcon = "search")
                GlassIconButton("search", "Search", { load(true) }, style = GlassStyle.PRIMARY, size = 40.dp)
            }
            if (!catalog.available) EmptyState("warning", "CurseForge needs an API key", "Add one in Settings › Network.")
            error?.let { Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Could not load results: $it", color = p.danger, fontSize = 12.sp, modifier = Modifier.weight(1f)); GlassButton("Retry", { load(true) }, icon = "refresh", height = 32.dp, fontSize = 11.sp) } }
            if (loading && results.isEmpty()) GlassProgress(null, Modifier.padding(top = 12.dp))
            if (!loading && error == null && results.isEmpty() && catalog.available) EmptyState(if (datapacks) "cube" else "world", "Nothing found", "Try another search${if (onlyVersion) " or turn off “Only ${profile.versionId}”" else ""}.")
            LazyVerticalGrid(GridCells.Adaptive(280.dp), Modifier.fillMaxSize(), grid, PaddingValues(top = 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(results, key = { _, r -> r.source + r.id }) { i, r ->
                    GlassCard(Modifier.fillMaxWidth().staggerIn(i), padding = 9.dp, onClick = { opened = r }) {
                        Row {
                            ArtSlot(50.dp) { RemoteImage(r.iconUrl, 40.dp, Modifier.clip(RoundedCornerShape(10.dp)), fallbackIcon = if (datapacks) "cube" else "world") }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.title, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${r.author?.let { "by $it · " } ?: ""}${compactCount(r.downloads)} downloads", color = p.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(r.description, color = p.textSecondary, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
                if (loading && results.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { GlassProgress(null, Modifier.padding(horizontal = 40.dp, vertical = 10.dp)) }
            }
        }
    }

    if (pickTarget) GlassDialog({ pickTarget = false }, "Install datapacks into…", icon = "world", buttons = { GlassButton("Close", { pickTarget = false }) }) {
        if (worlds.isEmpty()) Text("This instance has no worlds yet. Create one in the game first (or download a world).", color = p.textMuted, fontSize = 12.sp)
        worlds.forEach { w ->
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 6.dp), selected = w.folderName == target, padding = 8.dp, onClick = { target = w.folderName; pickTarget = false }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WorldIcon(w, 32.dp); Spacer(Modifier.width(8.dp))
                    Text(w.levelName ?: w.folderName, color = p.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            }
        }
    }

    opened?.let { proj ->
        val cat = catalog
        var files by remember(proj) { mutableStateOf<List<CatalogFile>?>(null) }
        var filesError by remember(proj) { mutableStateOf<String?>(null) }
        LaunchedEffect(proj) {
            val r = withContext(Dispatchers.IO) { runCatching { cat.files(proj.id, gameVersion, loader) } }
            files = r.getOrDefault(emptyList()).filter { it.fileName.endsWith(".zip", true) }; filesError = r.exceptionOrNull()?.message
        }
        GlassDialog({ if (!busy) opened = null }, proj.title, widthFraction = 0.82f, icon = if (datapacks) "cube" else "world", buttons = {
            if (busy) { GlassProgress(progress, Modifier.width(140.dp)); Spacer(Modifier.width(8.dp)) }
            GlassButton("Close", { opened = null }, enabled = !busy)
        }) {
            Row {
                ArtSlot(60.dp) { RemoteImage(proj.iconUrl, 48.dp, Modifier.clip(RoundedCornerShape(12.dp)), fallbackIcon = if (datapacks) "cube" else "world") }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${proj.author?.let { "by $it · " } ?: ""}${compactCount(proj.downloads)} downloads · ${proj.source}", color = p.textMuted, fontSize = 11.sp)
                    Text(proj.description, color = p.textSecondary, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (proj.categories.isNotEmpty()) Box(Modifier.padding(top = 6.dp)) { FlowRowCompat { proj.categories.take(6).forEach { Chip(it) } } }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (datapacks) Text(worlds.firstOrNull { it.folderName == target }?.let { "Installs into “${it.levelName ?: it.folderName}”" } ?: "Choose a world on the left first.",
                color = p.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
            when {
                files == null -> GlassProgress(null)
                files!!.isEmpty() -> Text(filesError?.let { "Could not load files: $it" } ?: "No downloadable file${gameVersion?.let { " for $it" } ?: ""}. The author may block downloads from launchers${if (onlyVersion) ", or try turning off “Only ${profile.versionId}”" else ""}.",
                    color = p.warning, fontSize = 12.sp)
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    files!!.take(15).forEach { f ->
                        Row(Modifier.fillMaxWidth().background(Color(0x0FFFFFFF), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.versionName.ifBlank { f.fileName }, color = p.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(f.fileName, f.size?.let(::formatBytes), f.gameVersions.take(3).joinToString().ifBlank { null }).joinToString(" · "), color = p.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            GlassButton(if (datapacks) "Add to world" else "Download", {
                                if (datapacks) {
                                    val tw = worlds.firstOrNull { it.folderName == target }
                                    if (tw == null) { vm.toast("Choose a world first"); return@GlassButton }
                                    act("Downloading datapack…") {
                                        val file = downloadToCache(f) { progress = it }
                                        try { val info = m.addDatapack(tw.dir, file, f.fileName); vm.toast("Added ${info.name} to “${tw.levelName ?: tw.folderName}”") }
                                        finally { Files.deleteIfExists(file); progress = null }
                                        opened = null
                                    }
                                } else {
                                    act("Downloading world…") {
                                        val file = downloadToCache(f) { progress = it }
                                        try { val w = m.import(file, proj.title); vm.toast("“${w.levelName ?: proj.title}” is ready in ${profile.name}"); withContext(Dispatchers.Main) { onInstalledWorld(w.folderName) } }
                                        finally { Files.deleteIfExists(file); progress = null }
                                        opened = null
                                    }
                                }
                            }, style = GlassStyle.PRIMARY, enabled = !busy, icon = "download", height = 32.dp, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
