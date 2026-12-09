package pro.cslauncher.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.install.JobStatus
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.OptiFineBuild
import pro.cslauncher.core.content.OptiFineJarInfo
import java.io.File

private sealed interface BuildList {
    data object Loading : BuildList
    data class Ready(val builds: List<OptiFineBuild>) : BuildList
    data class Failed(val message: String) : BuildList
}

/**
 * OptiFine inside the launcher: the version list comes from optifine.net (mirror as fallback), one tap downloads the
 * jar in the background and installs it — no browser. A jar the user already has can still be picked.
 */
@Composable
fun OptiFineScreen(vm: LauncherViewModel, profileId: String?, versionHint: String?, onBack: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val target = ui.profiles.profiles.firstOrNull { it.id == profileId }
    val wantVersion = versionHint ?: target?.versionId
    val inspection = LocalInspectionMode.current

    var list by remember { mutableStateOf<BuildList>(BuildList.Loading) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var onlyThisVersion by remember { mutableStateOf(wantVersion != null) }
    var showPreviews by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<OptiFineBuild?>(null) }
    var installKey by remember { mutableStateOf<String?>(null) }
    // imported jar
    var jar by remember { mutableStateOf<File?>(null) }
    var info by remember { mutableStateOf<OptiFineJarInfo?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val job = installKey?.let { jobs[it] }

    LaunchedEffect(reloadTick) {
        if (inspection) { list = BuildList.Ready(PREVIEW_BUILDS); return@LaunchedEffect }   // design previews have no network
        list = BuildList.Loading
        list = vm.optiFineBuilds(refresh = reloadTick > 0).fold({ BuildList.Ready(it) }, { BuildList.Failed(it.message ?: "Network error") })
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { copyToCache(ctx, uri).let { f -> f to vm.inspectOptiFine(f) } } }
            r.onSuccess { (f, i) -> jar = f; info = i; selected = null; status = null }.onFailure { status = it.message; jar = null; info = null }
        }
    }

    val all = (list as? BuildList.Ready)?.builds.orEmpty()
    val versions = remember(all) { all.map { it.minecraftVersion }.distinct() }
    val shown = remember(all, onlyThisVersion, showPreviews, wantVersion) {
        all.filter { (showPreviews || !it.preview) && (!onlyThisVersion || wantVersion == null || it.minecraftVersion == wantVersion) }
    }
    LaunchedEffect(shown) { if (selected == null && info == null) selected = shown.firstOrNull { !it.preview } ?: shown.firstOrNull() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("OptiFine", onBack) {
            HeaderAction("Refresh", "refresh", { reloadTick++ }, compact = true, enabled = list !is BuildList.Loading)
            HeaderAction("Pick jar file", "folder", { picker.launch(arrayOf("application/java-archive", "application/octet-stream", "*/*")) })
        }
        Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // ---------------------------------------------------------------- left: chosen build + install
            Column(Modifier.width(260.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                GlassCard(Modifier.fillMaxWidth().staggerIn(0), selected = selected != null || info != null, padding = 12.dp) {
                    val b = selected; val i = info
                    when {
                        i != null -> {
                            Badge("YOUR JAR", p.info)
                            GlassTitle(i.fullVersion.removePrefix("OptiFine_").replace('_', ' '), fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                            InfoRow("Minecraft", i.minecraftVersion)
                            InfoRow("Edition", i.edition + if (i.isPreview) " (preview)" else "")
                            InfoRow("Installs into", installTargetLabel(target, i.minecraftVersion))
                            Spacer(Modifier.height(8.dp))
                            GlassButton("Install OptiFine", {
                                val f = jar ?: return@GlassButton
                                if (vm.installOptiFine(f, profileId)) installKey = "task:optifine-${i.versionId}"
                            }, Modifier.fillMaxWidth(), style = GlassStyle.PRIMARY, icon = "download", enabled = job?.active != true, height = 40.dp)
                        }
                        b != null -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconChip("bolt", Tint.AMBER, 30.dp); Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    GlassTitle(b.title, fontSize = 15.sp)
                                    Text("Minecraft ${b.minecraftVersion}", color = p.textSecondary, fontSize = 11.sp)
                                }
                                if (b.preview) Badge("PREVIEW", p.warning)
                            }
                            Spacer(Modifier.height(6.dp))
                            b.date?.let { InfoRow("Released", it) }
                            b.forge?.takeIf { it.isNotBlank() && it != "N/A" }?.let { InfoRow("Forge", it.removePrefix("Forge ")) }
                            InfoRow("Installs into", installTargetLabel(target, b.minecraftVersion))
                            if (wantVersion != null && wantVersion != b.minecraftVersion) Text("This build is for ${b.minecraftVersion}, not $wantVersion.", color = p.warning, fontSize = 11.sp, lineHeight = 14.sp)
                            if (b.preview) Text("Preview builds can be unstable.", color = p.textMuted, fontSize = 11.sp)
                            Spacer(Modifier.height(10.dp))
                            GlassButton("Download & install", {
                                if (vm.downloadOptiFine(b, profileId)) installKey = "task:optifine-${b.minecraftVersion}-OptiFine_${b.edition}"
                            }, Modifier.fillMaxWidth(), style = GlassStyle.PRIMARY, icon = "download", enabled = job?.active != true, height = 40.dp)
                        }
                        else -> Row(verticalAlignment = Alignment.CenterVertically) {
                            IconChip("bolt", Tint.AMBER, 28.dp, Modifier.floating(3.dp)); Spacer(Modifier.width(10.dp))
                            Text(status ?: "Choose a version on the right", color = if (status != null) p.danger else p.textSecondary, fontSize = 11.sp, lineHeight = 14.sp)
                        }
                    }
                    AnimatedVisibility(job != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        val j = job ?: return@AnimatedVisibility
                        Column(Modifier.padding(top = 10.dp)) {
                            JobProgress(j, compact = true)
                            Text("${j.stage} ${j.message}".trim(), color = p.textSecondary, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                            when (j.status) {
                                JobStatus.DONE -> GlassButton("Done · back", onBack, Modifier.fillMaxWidth().padding(top = 6.dp), style = GlassStyle.PRIMARY, icon = "check")
                                JobStatus.FAILED -> Text("Failed: ${j.message}", color = p.danger, fontSize = 11.sp, lineHeight = 14.sp)
                                else -> {}
                            }
                        }
                    }
                }
                if (status != null && info == null && selected != null) Text(status!!, color = p.danger, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(8.dp))
                PanelSection("How it works", "info") {
                    Text("The jar is downloaded from optifine.net inside the launcher (a public mirror is used if the site is down), checked, then Minecraft and OptiFine are set up locally. It keeps going in the background.",
                        color = p.textSecondary, fontSize = 10.sp, lineHeight = 14.sp)
                    Text("OptiFine is made by sp614x and is never bundled with CS Launcher X.", color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            // ---------------------------------------------------------------- right: versions
            GlassCard(Modifier.weight(1f).fillMaxHeight().staggerIn(1), padding = 8.dp) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (wantVersion != null) GlassSegmented(listOf(true, false), onlyThisVersion, label = { if (it) "Minecraft $wantVersion" else "All versions" }, onSelect = { onlyThisVersion = it })
                        Spacer(Modifier.weight(1f))
                        GlassSegmented(listOf(false, true), showPreviews, label = { if (it) "With previews" else "Releases" }, onSelect = { showPreviews = it })
                    }
                    when (val l = list) {
                        BuildList.Loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            GlassProgress(null, Modifier.width(160.dp)); Spacer(Modifier.height(8.dp))
                            Text("Loading OptiFine versions…", color = p.textSecondary, fontSize = 11.sp)
                        }
                        is BuildList.Failed -> Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            IconChip("warning", Tint.RED, 36.dp); Spacer(Modifier.height(8.dp))
                            Text(l.message, color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                            Spacer(Modifier.height(8.dp))
                            GlassButton("Try again", { reloadTick++ }, icon = "refresh", height = 36.dp)
                        }
                        is BuildList.Ready -> if (shown.isEmpty()) Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (onlyThisVersion && wantVersion != null) "No OptiFine ${if (showPreviews) "" else "release "}for Minecraft $wantVersion yet." else "Nothing to show.",
                                color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (onlyThisVersion && !showPreviews && all.any { it.minecraftVersion == wantVersion }) GlassButton("Show previews", { showPreviews = true }, Modifier.padding(top = 8.dp), height = 34.dp)
                            else if (onlyThisVersion) GlassButton("Show all versions", { onlyThisVersion = false }, Modifier.padding(top = 8.dp), height = 34.dp)
                        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(shown, key = { it.fileName }) { b ->
                                val sel = b == selected && info == null
                                GlassCard(Modifier.fillMaxWidth(), selected = sel, padding = 10.dp, onClick = { selected = b; info = null; jar = null }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("OptiFine ${b.title}", color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(listOfNotNull("Minecraft ${b.minecraftVersion}", b.date, b.forge?.takeIf { it.isNotBlank() && it != "N/A" }).joinToString(" · "),
                                                color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (b.preview) Badge("PREVIEW", p.warning)
                                        if (sel) { Spacer(Modifier.width(6.dp)); AppIcon("check", size = 18.dp, tint = p.accent) }
                                    }
                                }
                            }
                            if (!onlyThisVersion) item { Text("${versions.size} Minecraft versions", color = p.textMuted, fontSize = 10.sp, modifier = Modifier.padding(6.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** Shown only in design previews/screenshot tests (no network there); real lists come from optifine.net. */
private val PREVIEW_BUILDS = listOfNotNull(
    OptiFineBuild.fromFileName("preview_OptiFine_26.2_HD_U_K2_pre5.jar", date = "28.10.2026"),
    OptiFineBuild.fromFileName("OptiFine_1.21.11_HD_U_J9.jar", "Forge 61.0.8", "05.02.2026"),
    OptiFineBuild.fromFileName("OptiFine_1.21.11_HD_U_J8.jar", "Forge 61.0.2", "11.01.2026"),
    OptiFineBuild.fromFileName("OptiFine_1.21.4_HD_U_J3.jar", "Forge 54.0.12", "07.03.2025"),
    OptiFineBuild.fromFileName("OptiFine_1.20.1_HD_U_I6.jar", "Forge 47.1.3", "17.06.2023"),
)

private fun installTargetLabel(target: pro.cslauncher.core.profile.Profile?, mc: String) =
    target?.takeIf { it.versionId == mc && (it.loader == null || it.loader?.type == pro.cslauncher.core.profile.LoaderType.VANILLA) }?.let { "“${it.name}”" } ?: "a new instance"
