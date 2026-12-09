package pro.cslauncher.app.game

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import pro.cslauncher.app.Services
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.*
import pro.cslauncher.core.download.TaskState
import pro.cslauncher.core.util.CsLog
import pro.cslauncher.core.util.Hashing
import java.nio.file.Files
import java.nio.file.Path

/**
 * Downloads for the in-game content browser. Lives for the whole game process (not the menu), so an install keeps
 * running and finishes when the menu is closed; reopening the menu shows the current state.
 *
 * Pipeline per item: pick the best file for the running version → download with checksum → check the archive really is
 * a resource pack / shader pack / mod → move it into the instance folder (asking before replacing a file) → record it.
 * Mods also get their required dependencies (unless already in the instance).
 */
object InGameContentManager {
    enum class Status { RESOLVING, DOWNLOADING, VERIFYING, AWAITING_REPLACE, INSTALLED, KEPT_EXISTING, FAILED }

    data class Task(
        val key: String, val project: CatalogProject, val kind: GameContentKind, val status: Status,
        val done: Long = 0, val total: Long = -1, val error: String? = null, val fileName: String? = null, val dependencyOf: String? = null,
    ) {
        val active get() = status == Status.RESOLVING || status == Status.DOWNLOADING || status == Status.VERIFYING
        val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val pendingTemp = HashMap<String, Pair<Path, String>>()
    private val _tasks = MutableStateFlow<Map<String, Task>>(emptyMap())
    val tasks: StateFlow<Map<String, Task>> = _tasks
    private val _installed = MutableStateFlow<Map<GameContentKind, Set<String>>>(emptyMap())
    /** Project ids already in the instance per kind (launcher index + files Modrinth recognises). */
    val installed: StateFlow<Map<GameContentKind, Set<String>>> = _installed

    fun keyOf(kind: GameContentKind, project: CatalogProject) = kind.name + ":" + project.source + ":" + project.id

    private fun set(t: Task) = _tasks.update { it + (t.key to t) }
    private fun edit(key: String, f: (Task) -> Task) = _tasks.update { m -> m[key]?.let { m + (key to f(it)) } ?: m }

    fun catalog(source: String): ContentCatalog = if (source == "curseforge") CurseForgeCatalog(Services.http, pro.cslauncher.app.content.CurseForgeKey.effective())
        else ModrinthCatalog(Services.http)

    /** Reads what is already in the instance folders (index first, then one Modrinth hash lookup for the rest). */
    fun refreshInstalled(ctx: GameContentContext) {
        scope.launch {
            val index = ContentInstallIndex(ctx.gameDir)
            val result = GameContentKind.entries.associateWith { index.installedIds(it).toMutableSet() }
            runCatching {
                val byHash = HashMap<String, GameContentKind>()
                for (kind in GameContentKind.entries) {
                    if (kind == GameContentKind.WORLD) continue
                    val dir = ctx.gameDir.resolve(kind.folder)
                    if (!Files.isDirectory(dir)) continue
                    Files.list(dir).use { s -> s.iterator().asSequence().filter { Files.isRegularFile(it) && Files.size(it) < 256L * 1024 * 1024 }.take(300).toList() }
                        .forEach { f -> runCatching { byHash[Hashing.sha1(f)] = kind } }
                }
                ModrinthCatalog(Services.http).projectsForFiles(byHash.keys).forEach { (sha, id) -> byHash[sha]?.let { result.getValue(it).add(id) } }
            }.onFailure { CsLog.i("Content", "Installed-file lookup skipped: ${it.message}") }
            _installed.value = result.mapValues { it.value.toSet() }
        }
    }

    /** Starts the install (no-op while the same item is already running). */
    fun install(project: CatalogProject, kind: GameContentKind, ctx: GameContentContext, dependencyOf: String? = null) {
        val key = keyOf(kind, project)
        synchronized(this) {
            if (_tasks.value[key]?.active == true) return
            set(Task(key, project, kind, Status.RESOLVING, dependencyOf = dependencyOf))
            jobs[key] = scope.launch { run(key, project, kind, ctx) }
        }
    }

    fun cancel(key: String) {
        synchronized(this) { jobs.remove(key)?.cancel() }
        _tasks.update { it - key }
    }

    fun confirmReplace(key: String, ctx: GameContentContext) {
        val (temp, name) = synchronized(this) { pendingTemp.remove(key) } ?: return
        val t = _tasks.value[key] ?: return
        scope.launch { finish(key, t, ctx, temp, name, replace = true) }
    }

    fun keepExisting(key: String) {
        synchronized(this) { pendingTemp.remove(key) }?.let { runCatching { Files.deleteIfExists(it.first) } }
        edit(key) { it.copy(status = Status.KEPT_EXISTING) }
    }

    private suspend fun run(key: String, project: CatalogProject, kind: GameContentKind, ctx: GameContentContext) {
        val tempDir = ctx.gameDir.resolve(".cslauncher").resolve("downloads")
        try {
            val catalog = catalog(project.source)
            val loader = GameContent.loaderFilter(kind, ctx)
            val files = catalog.files(project.id, ctx.mcVersion, loader).ifEmpty { catalog.files(project.id, null, loader) }
            val candidates = if (kind == GameContentKind.WORLD) files.filter { it.fileName.endsWith(".zip", true) }.ifEmpty { files } else files
            val file = GameContent.pickBest(candidates, ctx.mcVersion) ?: throw IllegalStateException("No downloadable file for this instance")
            edit(key) { it.copy(status = Status.DOWNLOADING, total = file.size ?: -1, fileName = file.fileName) }
            Files.createDirectories(tempDir)
            val task = file.task(tempDir).let { it.copy(destination = tempDir.resolve(key.hashCode().toUInt().toString(16) + "-" + it.destination.fileName)) }
            val result = Services.downloads.downloadOne(task) { delta -> edit(key) { t -> t.copy(done = (t.done + delta).coerceAtLeast(0)) } }
            if (result.state != TaskState.DONE && result.state != TaskState.SKIPPED) throw IllegalStateException(result.error ?: "Download failed")
            edit(key) { it.copy(status = Status.VERIFYING) }
            GameContent.validate(task.destination, kind)?.let { reason -> Files.deleteIfExists(task.destination); throw IllegalStateException(reason) }
            val t = _tasks.value[key] ?: return
            finish(key, t, ctx, task.destination, file.fileName, replace = false)
            if (kind == GameContentKind.MOD && file.requiredDependencies.isNotEmpty() && project.source == "modrinth") installDependencies(file.requiredDependencies, ctx, project.title)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CsLog.w("Content", "Install of ${project.title} failed: ${e.message}")
            edit(key) { it.copy(status = Status.FAILED, error = e.message ?: e.javaClass.simpleName) }
        } finally {
            synchronized(this) { jobs.remove(key) }
        }
    }

    private fun finish(key: String, t: Task, ctx: GameContentContext, temp: Path, fileName: String, replace: Boolean) {
        try {
            val target = GameContent.install(temp, ctx, t.kind, fileName, replace, t.project.title)
            ContentInstallIndex(ctx.gameDir).record(ContentInstallIndex.Entry(t.project.id, t.kind.name, target.fileName.toString(), t.project.title))
            _installed.update { m -> m + (t.kind to (m[t.kind].orEmpty() + t.project.id)) }
            edit(key) { it.copy(status = Status.INSTALLED, fileName = target.fileName.toString()) }
        } catch (e: FileAlreadyExistsException) {
            synchronized(this) { pendingTemp[key] = temp to fileName }
            edit(key) { it.copy(status = Status.AWAITING_REPLACE, fileName = fileName) }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(temp) }
            edit(key) { it.copy(status = Status.FAILED, error = e.message ?: "Could not save the file") }
        }
    }

    private fun installDependencies(ids: List<String>, ctx: GameContentContext, parent: String) {
        val have = _installed.value[GameContentKind.MOD].orEmpty()
        val modrinth = ModrinthCatalog(Services.http)
        for (id in ids.distinct().take(8)) {
            if (id in have) continue
            val ref = runCatching { modrinth.projectById(id) }.getOrNull() ?: continue
            if (ref.id in have) continue
            install(CatalogProject("modrinth", ref.id, id, ref.title, "", 0, ref.iconUrl, null, emptyList()), GameContentKind.MOD, ctx, dependencyOf = parent)
        }
    }
}

// =====================================================================================================================
// UI: the "Content" tab of the in-game menu
// =====================================================================================================================

@Composable
internal fun ContentTab(host: GameMenuHost, onScrolled: (Boolean) -> Unit = {}) {
    val p = LocalPalette.current
    val ctx = remember { host.contentContext() }
    if (ctx == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Content downloads are not available for this game.", color = p.textSecondary, fontSize = 12.sp) }
        return
    }
    val kinds = remember(ctx) { GameContentKind.entries.filter { it != GameContentKind.MOD || ctx.supportsMods } }
    var kind by rememberSaveable { mutableStateOf(GameContentKind.RESOURCE_PACK) }
    val hasCurse = remember { pro.cslauncher.app.content.CurseForgeKey.effective() != null }
    var source by rememberSaveable { mutableStateOf("modrinth") }
    val effectiveSource = if (kind == GameContentKind.WORLD) "curseforge" else source
    var query by rememberSaveable { mutableStateOf("") }
    var onlyCompatible by rememberSaveable(kind) { mutableStateOf(kind == GameContentKind.MOD) }
    var results by remember { mutableStateOf<List<CatalogProject>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var endReached by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val tasks by InGameContentManager.tasks.collectAsStateWithLifecycle()
    val installed by InGameContentManager.installed.collectAsStateWithLifecycle()
    LaunchedEffect(ctx) { InGameContentManager.refreshInstalled(ctx) }

    suspend fun load(reset: Boolean) {
        if (loading) return
        loading = true; error = null
        val offset = if (reset) 0 else (page + 1) * 20
        val r = withContext(Dispatchers.IO) {
            runCatching { InGameContentManager.catalog(effectiveSource).search(query.trim(), kind.project, if (onlyCompatible) ctx.mcVersion else null, GameContent.loaderFilter(kind, ctx), offset) }
        }
        r.onSuccess { list ->
            results = if (reset) list else (results + list).distinctBy { it.id }
            page = if (reset) 0 else page + 1; endReached = list.size < 20
        }.onFailure { error = it.message ?: "Search failed" }
        loading = false
    }
    LaunchedEffect(query, kind, effectiveSource, onlyCompatible, retry) { delay(if (query.isEmpty()) 0 else 420); results = emptyList(); load(reset = true) }
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 6 } == true } }
    LaunchedEffect(nearEnd, results.size) { if (nearEnd && !endReached && results.isNotEmpty()) load(reset = false) }

    // Everything scrolls together: the filters move away so the results get the whole panel.
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 24 } }
    LaunchedEffect(scrolled) { onScrolled(scrolled) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // ------------------------------------------------ the running instance
        item("chips") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                ContentChip("Minecraft ${ctx.mcVersion}", p.textSecondary)
                if (ctx.loader.isNotEmpty()) ContentChip(pro.cslauncher.core.presence.PresenceInfo.loaderLabel(ctx.loader), p.textSecondary)
                ContentChip(ctx.shaderLoader?.let { "Shaders: $it" } ?: "No shader loader", if (ctx.shaderLoader != null) p.success else p.warning)
                val active = tasks.values.count { it.active }
                if (active > 0) ContentChip("$active downloading", p.accent)
            }
        }
        item("kinds") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassSegmented(kinds, kind, { it.label }, { kind = it }, Modifier.weight(1f),
                    icon = { when (it) { GameContentKind.RESOURCE_PACK -> "image"; GameContentKind.SHADER -> "sun"; GameContentKind.MOD -> "cube"; GameContentKind.WORLD -> "world" } }, height = 32.dp, scrollable = false)
                if (hasCurse && kind != GameContentKind.WORLD) { Spacer(Modifier.width(6.dp)); GlassSegmented(listOf("modrinth", "curseforge"), source, { if (it == "modrinth") "Modrinth" else "CurseForge" }, { source = it }, height = 32.dp, scrollable = false) }
            }
        }
        item("search") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassTextField(query, { query = it.take(80) }, Modifier.weight(1f), placeholder = "Search ${kind.label.lowercase()}", leadingIcon = "search")
                Spacer(Modifier.width(6.dp))
                Text((if (onlyCompatible) "✓ " else "") + "Only ${ctx.mcVersion}", color = if (onlyCompatible) p.onAccent else p.text, fontSize = 11.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (onlyCompatible) p.accent else Color(0x1AFFFFFF)).clickable { onlyCompatible = !onlyCompatible }
                        .padding(horizontal = 10.dp, vertical = 9.dp))
            }
        }
        if (kind == GameContentKind.SHADER && ctx.shaderLoader == null) item("noShaders") {
            Text("This instance has no shader loader. Install Iris (Fabric/Quilt/NeoForge) from the Mods tab, or use an OptiFine instance, then restart the game.",
                color = p.warning, fontSize = 10.sp, lineHeight = 13.sp)
        }
        itemsIndexed(results, key = { _, it -> it.source + it.id }) { _, item ->
            val key = InGameContentManager.keyOf(kind, item)
            ContentCard(item, kind, ctx, tasks[key], item.id in installed[kind].orEmpty())
        }
        if (loading) item("loading") { GlassProgress(null, Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
        if (!loading && results.isEmpty()) item("empty") {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AppIcon(if (error != null) "warning" else "search", size = 28.dp, tint = if (error != null) p.warning else p.textMuted)
                Text(error ?: "Nothing found", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                if (error != null) { Spacer(Modifier.height(8.dp)); GlassButton("Retry", { retry++ }, icon = "refresh", height = 34.dp) }
            }
        }
        val deps = tasks.values.filter { it.dependencyOf != null && it.kind == kind && results.none { r -> r.id == it.project.id } }
        if (deps.isNotEmpty()) item("deps") {
            Column { deps.forEach { t -> Text("Dependency of ${t.dependencyOf}: ${t.project.title} · ${statusText(t)}", color = p.textMuted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 2.dp)) } }
        }
        item("hint") {
            Text(when (kind) {
                GameContentKind.RESOURCE_PACK -> "Turn new packs on in Options → Resource Packs (no restart needed)."
                GameContentKind.SHADER -> "Pick new shaders in Options → Video Settings → Shader Packs."
                GameContentKind.MOD -> "New mods load the next time you start the game. Required dependencies are added automatically."
                GameContentKind.WORLD -> "Downloaded worlds extract to saves/ and appear in Singleplayer right away."
            }, color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
        }
    }
}

private fun statusText(t: InGameContentManager.Task): String = when (t.status) {
    InGameContentManager.Status.RESOLVING -> "Finding the right file…"
    InGameContentManager.Status.DOWNLOADING -> t.fraction?.let { "${(it * 100).toInt()}%" } ?: "Downloading…"
    InGameContentManager.Status.VERIFYING -> "Checking…"
    InGameContentManager.Status.AWAITING_REPLACE -> "Already there"
    InGameContentManager.Status.INSTALLED -> "Installed"
    InGameContentManager.Status.KEPT_EXISTING -> "Kept the existing file"
    InGameContentManager.Status.FAILED -> t.error ?: "Failed"
}

@Composable
private fun ContentChip(text: String, color: Color) {
    Text(text, color = color, fontSize = 10.sp, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun ContentCard(item: CatalogProject, kind: GameContentKind, ctx: GameContentContext, task: InGameContentManager.Task?, alreadyInstalled: Boolean) {
    val p = LocalPalette.current
    val compat = remember(item, kind, ctx) { GameContent.evaluate(item, kind, ctx) }
    val (label, color) = when (compat.level) {
        CompatLevel.COMPATIBLE -> "Compatible" to p.success
        CompatLevel.POSSIBLE -> "Probably works" to p.info
        CompatLevel.MISMATCH -> "Other version" to p.danger
        CompatLevel.NEEDS_SHADER_LOADER -> "Needs shader loader" to p.warning
        CompatLevel.UNKNOWN -> "Unknown" to p.textMuted
    }
    GlassCard(Modifier.fillMaxWidth(), padding = 8.dp, shape = RoundedCornerShape(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteImage(item.iconUrl, 42.dp, Modifier.clip(RoundedCornerShape(10.dp)), fallbackIcon = when (kind) { GameContentKind.SHADER -> "sun"; GameContentKind.WORLD -> "world"; GameContentKind.MOD -> "cube"; else -> "image" })
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp)); ContentChip(label, color)
                }
                Text(listOfNotNull(item.author, if (item.downloads > 0) formatCount(item.downloads) + " downloads" else null).joinToString(" · ").ifEmpty { item.description },
                    color = p.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val note = task?.takeIf { it.status == InGameContentManager.Status.FAILED }?.error ?: compat.note
                if (note != null) Text(note, color = if (task?.status == InGameContentManager.Status.FAILED) p.danger else p.textSecondary, fontSize = 10.sp, maxLines = 2, lineHeight = 12.sp)
                if (task != null && task.active) {
                    val f by animateFloatAsState(task.fraction ?: 0f, tween(200), label = "dl")
                    GlassProgress(if (task.fraction == null) null else f, Modifier.padding(top = 4.dp).fillMaxWidth(), height = 4.dp)
                }
            }
            Spacer(Modifier.width(8.dp))
            AnimatedContent(task?.status to alreadyInstalled, label = "contentAction", transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(90)) }) { (st, inst) ->
                when {
                    st == InGameContentManager.Status.AWAITING_REPLACE -> Column(horizontalAlignment = Alignment.End) {
                        Text("Same file exists", color = p.warning, fontSize = 10.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            GlassButton("Keep", { task?.let { InGameContentManager.keepExisting(it.key) } }, height = 30.dp, fontSize = 10.sp)
                            GlassButton("Replace", { task?.let { InGameContentManager.confirmReplace(it.key, ctx) } }, style = GlassStyle.PRIMARY, height = 30.dp, fontSize = 10.sp)
                        }
                    }
                    st == InGameContentManager.Status.RESOLVING || st == InGameContentManager.Status.DOWNLOADING || st == InGameContentManager.Status.VERIFYING -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(task?.let { statusText(it) } ?: "", color = p.textSecondary, fontSize = 10.sp)
                        Spacer(Modifier.width(4.dp))
                        GlassIconButton("close", "Cancel", { task?.let { InGameContentManager.cancel(it.key) } }, size = 30.dp)
                    }
                    st == InGameContentManager.Status.INSTALLED || st == InGameContentManager.Status.KEPT_EXISTING || (st == null && inst) -> InstalledBadge()
                    else -> GlassButton(if (st == InGameContentManager.Status.FAILED) "Retry" else if (compat.level == CompatLevel.MISMATCH || compat.level == CompatLevel.NEEDS_SHADER_LOADER) "Install anyway" else "Install",
                        { InGameContentManager.install(item, kind, ctx) }, style = if (compat.level == CompatLevel.COMPATIBLE || compat.level == CompatLevel.POSSIBLE) GlassStyle.PRIMARY else GlassStyle.GLASS,
                        icon = if (st == InGameContentManager.Status.FAILED) "refresh" else "download", height = 32.dp, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable private fun InstalledBadge() = pro.cslauncher.app.ui.screens.Badge("Installed", LocalPalette.current.success, icon = "check")

private fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.ROOT, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(java.util.Locale.ROOT, "%.1fK", n / 1_000.0)
    else -> n.toString()
}
