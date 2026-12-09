package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pro.cslauncher.app.Services
import pro.cslauncher.app.install.InstallJob
import pro.cslauncher.app.install.InstallManager
import pro.cslauncher.app.install.JobKind
import pro.cslauncher.app.install.JobStatus
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*

internal fun InstallJob.heading() = when (kind) { JobKind.INSTALL -> "Install $title"; JobKind.VERIFY_REPAIR -> "Verify & repair $title"; JobKind.TASK -> title }

/**
 * Bottom-right download widget. Idle: a round glass bubble (with a dot when something finished or failed).
 * Downloading: it grows into a live pill with a progress ring, the job name and the percentage, when there is room.
 * Tapping toggles the download popup. Reads the throttled job flow, so it updates a few times per second at most.
 */
@Composable
fun DownloadWidget(vm: LauncherViewModel, modifier: Modifier = Modifier, maxWidth: androidx.compose.ui.unit.Dp = 220.dp, compact: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    val jobs by vm.uiJobs.collectAsStateWithLifecycle()
    val active = jobs.values.filter { it.active }
    val failed = jobs.values.any { it.status == JobStatus.FAILED }
    val unseen = jobs.values.any { !it.active }
    val lead = active.firstOrNull { it.status == JobStatus.RUNNING } ?: active.firstOrNull()
    if (compact && lead == null) return
    val total = active.sumOf { it.totalFiles }
    val frac = if (total > 0) active.sumOf { it.finishedFiles }.toFloat() / total else null
    val wide = lead != null && maxWidth >= 150.dp && !compact
    val reduce = LocalReduceMotion.current || androidx.compose.ui.platform.LocalInspectionMode.current
    Row(modifier.then(if (reduce) Modifier else Modifier.animateContentSize(spring(0.85f, 500f)))
        .height(if (compact) 44.dp else 48.dp).widthIn(max = maxWidth.coerceAtLeast(48.dp))
        .semantics { contentDescription = if (lead != null) "Downloads: ${active.size} running" else "Downloads" }
        .pressable(scaleTo = 0.94f, onClick = onClick).glass(PillShape, strong = true, elevation = 16.dp).padding(5.dp).then(if (wide) Modifier.padding(end = 12.dp) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Box {
            DownloadOrb(frac, if (lead != null) DlPhase.ACTIVE else if (failed) DlPhase.FAILED else DlPhase.IDLE, size = if (compact) 34.dp else 38.dp)
            androidx.compose.animation.AnimatedVisibility(visible = lead == null && unseen, modifier = Modifier.align(Alignment.TopEnd),
                enter = if (reduce) EnterTransition.None else fadeIn(tween(140)) + scaleIn(spring(0.75f, 500f), initialScale = 0.7f),
                exit = if (reduce) ExitTransition.None else fadeOut(tween(120))) {
                Box(Modifier.size(9.dp).background(if (failed) p.danger else p.accent, androidx.compose.foundation.shape.CircleShape))
            }
            if (active.size > 1) Box(Modifier.align(Alignment.TopEnd).background(p.accent, PillShape).padding(horizontal = 4.dp)) {
                Text("${active.size}", color = p.onAccent, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 8.sp, lineHeight = 11.sp)
            }
        }
        if (wide) {
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(lead!!.heading(), color = p.text, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(frac?.let { "${(it * 100).toInt()}%" }, if (lead.status == JobStatus.QUEUED) "Queued" else lead.stage).joinToString(" · "),
                    color = p.accent, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The download popup: a glass panel that rises from the bottom-right corner over the current screen. It is part of
 * the window (not a separate page or dialog), so it keeps updating live and the app stays usable behind it.
 */
@Composable
fun DownloadPopup(vm: LauncherViewModel, open: Boolean, bottomGap: androidx.compose.ui.unit.Dp, onClose: () -> Unit) {
    val reduce = LocalReduceMotion.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(remember { MutableInteractionSource() }, null, onClick = onClose))
        }
        AnimatedVisibility(open, Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 10.dp, bottom = bottomGap, top = 10.dp),
            enter = if (reduce) fadeIn() else fadeIn(tween(160)) + scaleIn(spring(0.72f, 520f), 0.82f, TransformOrigin(1f, 1f)),
            exit = if (reduce) fadeOut() else fadeOut(tween(140)) + scaleOut(tween(160), 0.92f, TransformOrigin(1f, 1f))) {
            DownloadPanel(vm, onClose)
        }
    }
}

@Composable
internal fun DownloadPanel(vm: LauncherViewModel, onClose: () -> Unit) {
    val p = LocalPalette.current
    val jobs by vm.uiJobs.collectAsStateWithLifecycle()
    val batches by Services.downloads.activeBatches.collectAsStateWithLifecycle()
    val active = jobs.values.filter { it.active }.sortedByDescending { it.startedAtMs }
    val finished = jobs.values.filter { !it.active }.sortedByDescending { it.endedAtMs ?: it.startedAtMs }
    val other = batches.filterKeys { k -> jobs.keys.none { k.contains(it) } }.values.toList()
    BoxWithConstraints {
        Column(Modifier.width(minOf(400.dp, maxWidth)).heightIn(max = maxHeight)
            .glass(RoundedCornerShape(24.dp), strong = true, elevation = 24.dp)
            .clickable(remember { MutableInteractionSource() }, null) {}
            .padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconChip("download", Tint.SLATE, 30.dp); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    GlassTitle("Downloads", fontSize = 14.sp)
                    Text(when {
                        active.isEmpty() && finished.isEmpty() -> "Nothing yet"
                        else -> listOfNotNull(active.size.takeIf { it > 0 }?.let { "$it running" }, finished.size.takeIf { it > 0 }?.let { "$it finished" }).joinToString(" · ")
                    }, color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp)
                }
                if (finished.isNotEmpty()) { GlassButton("Clear", { InstallManager.clearFinished() }, icon = "trash", height = 32.dp, fontSize = 10.sp); Spacer(Modifier.width(6.dp)) }
                GlassIconButton("close", "Close downloads", onClose, size = 32.dp)
            }
            Spacer(Modifier.height(10.dp))
            if (jobs.isEmpty() && other.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    DownloadOrb(null, DlPhase.IDLE, size = 64.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("Nothing downloading", color = p.text, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Installs, repairs, modpacks and OptiFine show up here while they run.", color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, start = 12.dp, end = 12.dp))
                }
            } else LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(active, key = { it.versionId }) { j -> ActiveJobCard(j, vm, Modifier.animateItem()) }
                items(other, key = { "b:" + it.batchName }) { b ->
                    GlassCard(Modifier.fillMaxWidth(), padding = 10.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val frac = if (b.totalFiles > 0) b.finishedFiles.toFloat() / b.totalFiles else null
                            DownloadOrb(frac, DlPhase.ACTIVE, size = 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(b.batchName, color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(5.dp))
                                FlowProgress(frac, DlPhase.ACTIVE, height = 6.dp)
                                Text("${b.finishedFiles}/${b.totalFiles} files · ${formatBytes(b.downloadedBytes)}", color = p.textMuted, fontSize = 9.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
                if (finished.isNotEmpty()) item(key = "finished") { SectionTitle("Finished", Modifier.animateItem()) }
                items(finished, key = { it.versionId }) { j -> FinishedJobCard(j, vm, Modifier.animateItem()) }
            }
        }
    }
}

@Composable
private fun ActiveJobCard(j: InstallJob, vm: LauncherViewModel, modifier: Modifier) {
    val p = LocalPalette.current
    GlassCard(modifier.fillMaxWidth(), padding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DownloadOrb(j.fraction, j.phase(), size = 48.dp, showPercent = true)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(j.heading(), color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    GlassIconButton("stop", "Cancel", { vm.cancelJob(j.versionId) }, style = GlassStyle.DANGER, size = 30.dp)
                }
                Text(if (j.status == JobStatus.QUEUED) "Waiting to start…" else j.stage, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                JobProgress(j)
                if (j.message.isNotBlank()) Text(j.message, color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
private fun FinishedJobCard(j: InstallJob, vm: LauncherViewModel, modifier: Modifier) {
    val p = LocalPalette.current
    val (label, color) = when (j.status) {
        JobStatus.DONE -> "DONE" to p.success; JobStatus.FAILED -> "FAILED" to p.danger; JobStatus.CANCELLED -> "STOPPED" to p.warning
        JobStatus.QUEUED -> "QUEUED" to p.textSecondary; JobStatus.RUNNING -> "RUNNING" to p.info
    }
    GlassCard(modifier.fillMaxWidth(), padding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DownloadOrb(j.fraction, j.phase(), size = 38.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(j.heading(), color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp)); Badge(label, color)
                }
                val detail = j.message.ifBlank { listOfNotNull("${j.finishedFiles}/${j.totalFiles} files".takeIf { j.totalFiles > 0 }, j.bytes.takeIf { it > 0 }?.let(::formatBytes)).joinToString(" · ") }
                Text(detail.ifBlank { j.stage }, color = if (j.status == JobStatus.FAILED) p.danger else p.textMuted, fontSize = 9.sp, lineHeight = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            // Instance installs are TASK jobs keyed "task:profile-<uuid>": they can be retried too,
            // resuming from the partial files the downloader kept. Other TASK jobs (modpacks,
            // OptiFine) need their original source file, so no misleading retry is offered here.
            val instanceId = j.versionId.takeIf { it.startsWith("task:profile-") }?.removePrefix("task:profile-")
            if (j.status == JobStatus.FAILED || j.status == JobStatus.CANCELLED) {
                if (j.kind != JobKind.TASK || instanceId != null || j.versionId == pro.cslauncher.app.engine.CsEngineInstaller.JOB_KEY) {
                    Spacer(Modifier.width(6.dp))
                    GlassIconButton("refresh", "Retry (resumes)", {
                        when {
                            instanceId != null -> vm.installProfile(instanceId)
                            j.versionId == pro.cslauncher.app.engine.CsEngineInstaller.JOB_KEY -> vm.installCsEngine()
                            j.kind == JobKind.INSTALL -> vm.install(j.versionId)
                            else -> vm.repair(j.versionId)
                        }
                    }, size = 34.dp)
                }
            }
        }
    }
}
