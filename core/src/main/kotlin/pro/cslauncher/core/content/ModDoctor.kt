package pro.cslauncher.core.content

import pro.cslauncher.core.profile.LoaderType as L
import pro.cslauncher.core.util.CsLog
import java.nio.file.Files
import java.nio.file.Path

enum class ModProblemKind { BROKEN_FILE, WRONG_LOADER, WRONG_MINECRAFT, MISSING_DEPENDENCY, OUTDATED_DEPENDENCY, DUPLICATE, INCOMPATIBLE }

/**
 * A problem found in a profile's mods before the game starts. [fix] says in plain words what the Fix button does for
 * it; nothing is ever deleted (old files go to the launcher trash, others are only turned off).
 */
data class ModProblem(
    val kind: ModProblemKind,
    /** The file the problem is about (for a missing dependency: the mod that needs it). */
    val file: Path,
    val modName: String,
    val title: String,
    val detail: String,
    val fix: String,
    /** Missing/outdated dependency id and the version range that is required. */
    val dependencyId: String? = null,
    val dependencyRange: String? = null,
    /** DUPLICATE: the copies that go to the trash. OUTDATED_DEPENDENCY / INCOMPATIBLE: the file to update. */
    val targets: List<Path> = emptyList(),
)

data class FixOutcome(val problem: ModProblem, val ok: Boolean, val message: String)

/**
 * Pre-launch check of a profile's mods: the mistakes that make a modded game crash at start (a Forge mod on Fabric,
 * a mod for another Minecraft version, a missing or too old library mod, two copies of a mod, mods that declare each
 * other incompatible, a damaged jar). It reads only metadata (cached), so it takes well under a second for most
 * profiles. Uncertain cases (version ranges that can't be evaluated) are never reported.
 */
object ModDoctor {
    fun check(mods: List<ModInfo>, mcVersion: String, loader: LoaderTypeId): List<ModProblem> {
        val enabled = mods.filter { it.enabled }
        val out = mutableListOf<ModProblem>()
        val installed = ModInspector.resolveInstalled(enabled)
        val byId = installed.byId
        val provided = installed.provided
        val hasConnector = installed.hasConnector

        val wrong = HashSet<Path>()
        for (m in enabled) {
            if (m.metadataError?.startsWith("Unreadable") == true) {
                out += ModProblem(ModProblemKind.BROKEN_FILE, m.file, m.name, "${m.file.fileName} is damaged",
                    "The file can't be opened as a mod (${m.metadataError.removePrefix("Unreadable archive: ")}). The game would crash while loading it.",
                    "Move it to the launcher trash (it can be restored from backups/trash)")
                wrong.add(m.file); continue
            }
            if (m.loaders.isNotEmpty() && !runsOn(m.loaders, loader, mcVersion, hasConnector)) {
                val made = m.loaders.joinToString("/") { it.name.lowercase().replaceFirstChar(Char::uppercase) }
                out += ModProblem(ModProblemKind.WRONG_LOADER, m.file, m.name, "${m.name} is a $made mod",
                    "This profile runs ${label(loader)}. $made mods don't load on it and usually stop the game from starting.",
                    "Replace it with the ${label(loader)} version for Minecraft $mcVersion, or turn it off if there is none")
                wrong.add(m.file); continue
            }
            val range = m.minecraftRange
            if (range != null && ModInspector.matchesVersion(range, mcVersion) == false) {
                out += ModProblem(ModProblemKind.WRONG_MINECRAFT, m.file, m.name, "${m.name} ${m.version ?: ""} is for another Minecraft version".replace("  ", " "),
                    "It needs Minecraft $range, this profile is Minecraft $mcVersion.",
                    "Download the ${m.name} version made for Minecraft $mcVersion, or turn it off if there is none")
                wrong.add(m.file)
            }
        }
        for (m in enabled) {
            if (m.file in wrong) continue
            for (d in m.dependencies) {
                if (!d.required || d.modId in ModInspector.BUILTIN) continue
                if (!provided.containsKey(d.modId)) {
                    out += ModProblem(ModProblemKind.MISSING_DEPENDENCY, m.file, m.name, "${m.name} needs ${d.modId}",
                        "${d.modId}${if (d.versionRange.isNotBlank() && d.versionRange != "*") " (${d.versionRange})" else ""} is not installed. Without it the game stops at start.",
                        "Download ${d.modId} for Minecraft $mcVersion, or turn ${m.name} off if it can't be found", d.modId, d.versionRange)
                    continue
                }
                val have = provided[d.modId]?.takeIf { it.isNotEmpty() } ?: continue
                if (ModInspector.matchesVersion(d.versionRange, have) == false) {
                    val holder = byId[d.modId]?.file
                    out += ModProblem(ModProblemKind.OUTDATED_DEPENDENCY, m.file, m.name, "${m.name} needs a different ${d.modId}",
                        "It needs ${d.modId} ${d.versionRange}, the installed one is $have.",
                        if (holder != null) "Update ${d.modId} to the newest version for Minecraft $mcVersion" else "Turn ${m.name} off (${d.modId} comes inside another mod)",
                        d.modId, d.versionRange, listOfNotNull(holder))
                }
            }
            val declaredBreaks = if (m.breakRanges.isNotEmpty()) m.breakRanges else m.breaks.associateWith { "*" }
            for ((id, r) in declaredBreaks) {
                if (!ModInspector.breaksInstalled(m.modId, id, r, installed)) continue
                val have = provided[id].orEmpty()
                val holder = byId[id]
                val unbounded = ModInspector.isUnboundedRange(r)
                out += ModProblem(ModProblemKind.INCOMPATIBLE, m.file, m.name, "${m.name} doesn't work with ${holder?.name ?: id}",
                    "${m.name} says it is incompatible with $id${if (!unbounded) " $r" else ""}${if (have.isNotEmpty()) " (installed: $have)" else ""}.",
                    if (!unbounded && holder != null) "Update ${holder.name}; if that doesn't help, turn ${m.name} off" else "Turn ${m.name} off",
                    id, r, listOfNotNull(holder?.file))
            }
        }
        enabled.filter { it.file !in wrong && it.modId != null }.groupBy { it.modId }.filter { it.value.size > 1 }.forEach { (id, copies) ->
            val keep = ModInspector.newest(copies)
            out += ModProblem(ModProblemKind.DUPLICATE, keep.file, keep.name, "${keep.name} is installed ${copies.size} times",
                "Files: ${copies.joinToString { it.file.fileName.toString() }}. Two copies of '$id' stop the game from starting.",
                "Keep ${keep.file.fileName} (newest) and move the others to the launcher trash", targets = copies.map { it.file }.filter { it != keep.file })
        }
        return out
    }

    fun runsOn(made: Set<L>, loader: LoaderTypeId, mcVersion: String, hasConnector: Boolean): Boolean {
        return when (loader) {
            LoaderTypeId.FABRIC -> L.FABRIC in made
            LoaderTypeId.QUILT -> L.QUILT in made || L.FABRIC in made
            LoaderTypeId.FORGE -> L.FORGE in made || (hasConnector && L.FABRIC in made)
            LoaderTypeId.NEOFORGE -> L.NEOFORGE in made || (mcVersion == "1.20.1" && L.FORGE in made) || (hasConnector && L.FABRIC in made)
        }
    }

    fun label(l: LoaderTypeId) = when (l) { LoaderTypeId.FABRIC -> "Fabric"; LoaderTypeId.QUILT -> "Quilt"; LoaderTypeId.FORGE -> "Forge"; LoaderTypeId.NEOFORGE -> "NeoForge" }
}

/**
 * Carries out the fixes: replacements come from Modrinth/CurseForge for the profile's exact Minecraft version and
 * loader (checksum-verified); when no compatible file exists the mod is turned off (renamed to .disabled). Replaced
 * and duplicate files go to the launcher trash. Every step is reported, nothing fails silently.
 */
class ModFixer(
    private val sources: ModSources,
    private val replacer: ModReplacer,
    private val gameDir: Path,
    private val trash: Path,
    private val mcVersion: String,
    private val loader: LoaderTypeId,
) {
    private val loaders = sources.loaderIds(loader, mcVersion)
    private val mm = ModManager(gameDir)

    private fun turnOff(file: Path, why: String): String {
        if (!Files.exists(file)) return "already removed"
        mm.list().firstOrNull { it.file == file }?.let { mm.setEnabled(it, false) }
        return "turned off ($why)"
    }

    private fun toTrash(file: Path) {
        if (!Files.exists(file)) return
        Files.createDirectories(trash)
        Files.move(file, trash.resolve("${System.currentTimeMillis()}-${file.fileName}"))
    }

    /** Fixes [problems] in a safe order and returns one outcome per problem. */
    suspend fun fix(problems: List<ModProblem>, onStep: (String) -> Unit = {}): List<FixOutcome> {
        val outcomes = mutableListOf<FixOutcome>()
        val files = (problems.flatMap { listOf(it.file) + it.targets } + mm.list().map { it.file }).filter { Files.exists(it) }.distinct()
        onStep("Looking the mods up on Modrinth and CurseForge…")
        val remote = runCatching { sources.identify(files) }.getOrDefault(emptyMap())
        val installedProjects = remote.filterKeys { k -> problems.none { it.file == k && it.kind in setOf(ModProblemKind.BROKEN_FILE, ModProblemKind.WRONG_LOADER) } }
            .values.map { it.source + ":" + it.projectId }.toMutableSet()
        val handled = HashSet<Path>()
        val installedDeps = HashSet<String>()
        val order = listOf(ModProblemKind.BROKEN_FILE, ModProblemKind.DUPLICATE, ModProblemKind.WRONG_LOADER, ModProblemKind.WRONG_MINECRAFT,
            ModProblemKind.OUTDATED_DEPENDENCY, ModProblemKind.MISSING_DEPENDENCY, ModProblemKind.INCOMPATIBLE)
        for (p in problems.sortedBy { order.indexOf(it.kind) }) {
            val r = runCatching {
                when (p.kind) {
                    ModProblemKind.BROKEN_FILE -> { toTrash(p.file); handled.add(p.file); "moved to the trash" }
                    ModProblemKind.DUPLICATE -> { p.targets.forEach { toTrash(it); handled.add(it) }; "kept ${p.file.fileName}, moved ${p.targets.size} copy/copies to the trash" }
                    ModProblemKind.WRONG_LOADER, ModProblemKind.WRONG_MINECRAFT -> {
                        if (p.file in handled) return@runCatching "already handled"
                        handled.add(p.file)
                        onStep("Finding ${p.modName} for Minecraft $mcVersion…")
                        replaceOrOff(p.file, p.modName, remote[p.file])
                    }
                    ModProblemKind.OUTDATED_DEPENDENCY -> {
                        val target = p.targets.firstOrNull()
                        if (target == null) turnOff(p.file, "${p.dependencyId} can't be updated on its own")
                        else if (target in handled) "already handled"
                        else {
                            handled.add(target)
                            onStep("Updating ${p.dependencyId}…")
                            val rf = remote[target] ?: sources.identify(listOf(target))[target]
                            val latest = rf?.let { sources.latest(it.source, it.projectId, mcVersion, loaders) }
                            if (latest != null) { replacer.replace(gameDir, target, latest.first, p.dependencyId ?: latest.first.fileName); "updated ${p.dependencyId} to ${latest.first.versionName}" }
                            else turnOff(p.file, "no newer ${p.dependencyId} for Minecraft $mcVersion")
                        }
                    }
                    ModProblemKind.MISSING_DEPENDENCY -> {
                        val dep = p.dependencyId ?: return@runCatching "nothing to do"
                        if (dep in installedDeps) return@runCatching "installed with an earlier fix"
                        onStep("Downloading $dep…")
                        // The dependent mod's own Modrinth/CurseForge page names its required projects exactly; else the mod id as a Modrinth slug.
                        val owner = remote[p.file]
                        val candidates = buildList {
                            owner?.requiredDependencies?.forEach { add(owner.source to it) }
                            sources.modrinthProjectForModId(dep)?.let { add("modrinth" to it) }
                        }.distinct()
                        var done: String? = null
                        for ((src, pid) in candidates) {
                            if ("$src:$pid" in installedProjects) continue
                            val latest = runCatching { sources.latest(src, pid, mcVersion, loaders) }.getOrNull() ?: continue
                            val path = replacer.replace(gameDir, null, latest.first, dep)
                            installedProjects += "$src:$pid"
                            val got = ModInspector.inspectCached(path)
                            if (got.modId == dep || dep in got.provides) { installedDeps += dep; done = "installed $dep ${latest.first.versionName}"; break }
                            // A different required project of the owner (also needed): keep it, continue looking for this one.
                            got.modId?.let { installedDeps += it }; installedDeps += got.provides.keys
                        }
                        done ?: turnOff(p.file, "$dep isn't available for Minecraft $mcVersion")
                    }
                    ModProblemKind.INCOMPATIBLE -> {
                        val target = p.targets.firstOrNull()
                        if (p.dependencyRange?.trim() != "*" && target != null && target !in handled) {
                            handled.add(target)
                            val rf = remote[target] ?: sources.identify(listOf(target))[target]
                            val latest = rf?.let { sources.latest(it.source, it.projectId, mcVersion, loaders) }
                            if (latest != null && !target.fileName.toString().removeSuffix(".disabled").equals(latest.first.fileName, true)) {
                                replacer.replace(gameDir, target, latest.first, p.dependencyId ?: latest.first.fileName)
                                return@runCatching "updated ${p.dependencyId} to ${latest.first.versionName}"
                            }
                        }
                        turnOff(p.file, "incompatible with ${p.dependencyId}")
                    }
                }
            }
            r.onFailure { CsLog.w("ModFixer", "${p.kind} ${p.modName}: ${it.message}") }
            outcomes += FixOutcome(p, r.isSuccess && r.getOrNull()?.startsWith("turned off") != true, r.getOrElse { "failed: ${it.message}" })
        }
        return outcomes
    }

    private suspend fun replaceOrOff(file: Path, name: String, rf: RemoteFile?): String {
        val latest = rf?.let { runCatching { sources.latest(it.source, it.projectId, mcVersion, loaders) }.getOrNull() }
            ?: ModInspector.inspectCached(file).modId?.let { id -> sources.modrinthProjectForModId(id)?.let { pid -> runCatching { sources.latest("modrinth", pid, mcVersion, loaders) }.getOrNull() } }
        if (latest == null) return turnOff(file, "no version for ${ModDoctor.label(loader)} $mcVersion")
        replacer.replace(gameDir, file, latest.first, name)
        return "replaced with ${latest.first.fileName}"
    }
}
