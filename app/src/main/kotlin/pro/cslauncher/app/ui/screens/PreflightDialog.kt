package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.PreflightUi
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.ModProblemKind

/**
 * Pre-launch check popup: what is wrong with the profile (a renderer that failed on this phone, mods), in plain words,
 * with what "Fix" will do for each. Fix switches the renderer to Auto and downloads the right mod versions (or turns
 * off mods that have none, nothing is deleted); Continue plays anyway.
 */
@Composable
fun PreflightDialog(vm: LauncherViewModel, pf: PreflightUi) {
    val p = LocalPalette.current
    val fixedSomething = pf.outcomes.isNotEmpty() || pf.rendererFixed != null
    val count = pf.problems.size + (if (pf.renderer != null) 1 else 0)
    val allGood = count == 0
    val title = when {
        pf.fixing -> "Fixing ${pf.profileName}…"
        allGood -> "${pf.profileName} is ready"
        fixedSomething -> "$count problem${if (count == 1) "" else "s"} left in ${pf.profileName}"
        else -> "$count problem${if (count == 1) "" else "s"} found in ${pf.profileName}"
    }
    GlassDialog({ vm.preflightDismiss() }, title, widthFraction = 0.66f, icon = if (allGood) "check" else "warning", tint = if (allGood) Tint.MINT else Tint.RED,
        dismissible = !pf.fixing, buttons = {
        if (pf.fixing) GlassButton("Cancel", { vm.preflightCancelFix() }, icon = "close", height = 38.dp)
        else {
            if (allGood) GlassButton("Play", { vm.preflightContinue() }, style = GlassStyle.PRIMARY, icon = "play", height = 38.dp)
            else {
                GlassButton("Continue anyway", { vm.preflightContinue() }, icon = "play", height = 38.dp)
                GlassButton(if (fixedSomething) "Try again" else "Fix", { vm.preflightFix() }, style = GlassStyle.PRIMARY, icon = "shield", height = 38.dp)
            }
        }
    }) {
        if (pf.fixing) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = p.accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(pf.step ?: "Working…", color = p.textSecondary, fontSize = 12.sp, lineHeight = 15.sp)
            }
            Text("Old files go to the launcher trash (backups/trash), nothing is deleted.", color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp)
            return@GlassDialog
        }
        if (fixedSomething) {
            Text("What was done", color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
            pf.rendererFixed?.let { msg ->
                Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.Top) {
                    val ok = !msg.startsWith("Could not")
                    AppIcon(if (ok) "check" else "warning", size = 13.dp, tint = if (ok) p.accent else p.warning, modifier = Modifier.padding(top = 1.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(msg, color = p.textSecondary, fontSize = 11.sp, lineHeight = 14.sp)
                }
            }
            pf.outcomes.forEach { o ->
                Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.Top) {
                    AppIcon(if (o.ok) "check" else "warning", size = 13.dp, tint = if (o.ok) p.accent else p.warning, modifier = Modifier.padding(top = 1.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("${o.problem.modName}: ${o.message}", color = p.textSecondary, fontSize = 11.sp, lineHeight = 14.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (allGood) {
            Text(if (pf.outcomes.isEmpty()) "No problems left." else "No problems left. Old files are in the launcher trash (backups/trash) if you need them back.",
                color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
            return@GlassDialog
        }
        if (!fixedSomething) Text(
            if (pf.problems.isEmpty()) "This would probably stop Minecraft from starting again. Fix can repair it for you."
            else "These would probably stop Minecraft from starting or crash it. Fix can repair them for you.",
            color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(bottom = 8.dp))
        pf.renderer?.let { r ->
            ProblemCard("${r.rendererName} couldn't start the game on this phone", "Renderer",
                "Last launch failed before the game window opened. ${r.reason.substringBefore(". Switch the profile")}.",
                "switch this profile's renderer to Auto, which picks a renderer that works on this phone")
        }
        pf.problems.forEach { pr -> ProblemCard(pr.title, kindLabel(pr.kind), pr.detail, pr.fix) }
    }
}

@Composable
private fun ProblemCard(title: String, badge: String, detail: String, fix: String) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp).glass(RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Badge(badge, p.warning)
        }
        Text(detail, color = p.textSecondary, fontSize = 11.sp, lineHeight = 14.sp)
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.Top) {
            AppIcon("shield", size = 12.dp, tint = p.accent, modifier = Modifier.padding(top = 1.dp))
            Spacer(Modifier.width(5.dp))
            Text("Fix: $fix", color = p.accent, fontSize = 10.sp, lineHeight = 13.sp)
        }
    }
}

private fun kindLabel(k: ModProblemKind) = when (k) {
    ModProblemKind.BROKEN_FILE -> "Damaged"
    ModProblemKind.WRONG_LOADER -> "Wrong loader"
    ModProblemKind.WRONG_MINECRAFT -> "Wrong version"
    ModProblemKind.MISSING_DEPENDENCY -> "Missing"
    ModProblemKind.OUTDATED_DEPENDENCY -> "Too old"
    ModProblemKind.DUPLICATE -> "Duplicate"
    ModProblemKind.INCOMPATIBLE -> "Conflict"
}
