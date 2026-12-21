package pro.cslauncher.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pro.cslauncher.app.audio.MinecraftSound
import pro.cslauncher.app.ui.*
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.launch.FixAction
import pro.cslauncher.core.profile.Profile

/**
 * SC Launcher Home Screen:
 * - Top Header: SC logo badge + "SC LAUNCHER" + "BY VIVEK" on the left; quick actions & account pill on the right.
 * - Left Hero Card: Purple/magenta glassmorphic card with version pill, feature tags, bold "MINECRAFT" title,
 *   "PLAY WITHOUT LIMITS" subtitle, glowing PLAY button, and EDIT button.
 * - Right Column: Selected Profile card, Browse Resources card, and Manager card.
 * - Bottom Dock: Floating glass navigation dock for quick access to Home, Browse, Profiles, Worlds, Accounts, Controls, Settings.
 */
@Composable
fun HomeScreen(
    vm: LauncherViewModel,
    onOpen: (Overlay) -> Unit,
    onTab: (Tab) -> Unit,
    onSkins: () -> Unit = { onTab(Tab.BROWSE) }
) {
    val p = LocalPalette.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val jobs by vm.uiJobs.collectAsStateWithLifecycle()
    val state = vm.playState(ui, jobs)
    val profile = ui.selected
    var showFailure by remember { mutableStateOf(false) }
    var pickProfile by remember { mutableStateOf(false) }
    val profiles = ui.profiles.profiles

    val job = profile?.let { profileJob(jobs, it) }
    val isLaunching = ui.launching || state in setOf(PlayState.PREPARING, PlayState.LAUNCHING)
    val isDownloading = !isLaunching && (job != null || state in setOf(PlayState.DOWNLOADING, PlayState.VERIFYING, PlayState.UPDATING))
    val busy = job != null || state in setOf(
        PlayState.DOWNLOADING, PlayState.VERIFYING, PlayState.UPDATING,
        PlayState.PREPARING, PlayState.LAUNCHING, PlayState.PLAYING
    )

    val playLabel = when (state) {
        PlayState.READY -> "PLAY"
        PlayState.INSTALL -> "INSTALL"
        PlayState.LAUNCH_FAILED -> "RETRY"
        PlayState.REPAIR_REQUIRED -> "REPAIR"
        PlayState.NO_PROFILE -> "CREATE"
        else -> state.label.uppercase()
    }

    val versionTag = profile?.let {
        val loader = it.loader.label.takeIf { l -> l.isNotBlank() && !l.equals("Vanilla", ignoreCase = true) }
        listOfNotNull(it.versionId, loader).joinToString(" · ")
    } ?: "No profile"

    val accountName = ui.activeAccount?.username ?: "Guest"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1A1033), Color(0xFF0A0A14), Color(0xFF06060C)),
                    center = Offset(300f, 150f),
                    radius = 1200f
                )
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // ==================== TOP HEADER ====================
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left: SC badge + SC LAUNCHER + BY VIVEK
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(listOf(Color(0xFF9B5CFF), Color(0xFFEA5CFF)))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text("SC", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
                Column {
                    Text(
                        "SC LAUNCHER",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        "BY VIVEK · v1.0.0",
                        color = Color(0xFFA09DB8),
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.sp,
                        letterSpacing = 1.2.sp
                    )
                }
            }

            // Right: Utility icon buttons + Account pill
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeaderIconButton("logs") { onOpen(Overlay.Logs) }
                HeaderIconButton("about") { onOpen(Overlay.About) }
                HeaderIconButton("controls") { onOpen(Overlay.Controls) }
                HeaderIconButton("settings") { onTab(Tab.SETTINGS) }

                // Account pill
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0x28FFFFFF))
                        .border(1.dp, Color(0x33FFFFFF), CircleShape)
                        .pressable { onOpen(Overlay.Accounts) }
                        .padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AccountFace(vm, ui.activeAccount, 22.dp)
                    Text(
                        accountName,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("▾", color = Color(0xFFB8B5D0), fontSize = 10.sp)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ==================== MAIN 2-COLUMN CONTENT ====================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ---------- LEFT HERO CARD ----------
            Box(
                modifier = Modifier
                    .weight(1.65f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF1E1348),
                                Color(0xFF4C1D95),
                                Color(0xFF9333EA),
                                Color(0xFFC04CFD)
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(900f, 650f)
                        )
                    )
                    .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(22.dp))
            ) {
                CardAssetBackground("hero_card_bg.png", scrimAlpha = 0.35f)
                Box(Modifier.fillMaxSize().padding(20.dp)) {
                // Decorative floating rounded cubes (matching reference art)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = (-32).dp, y = (-10).dp)
                        .size(110.dp)
                        .rotate(14f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.linearGradient(listOf(Color(0x557C83FF), Color(0x33A855F7)))
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-16).dp, y = (-26).dp)
                        .size(54.dp)
                        .rotate(-12f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(listOf(Color(0x6660A5FA), Color(0x44818CF8)))
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(x = (-24).dp, y = 24.dp)
                        .size(64.dp)
                        .rotate(22f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.linearGradient(listOf(Color(0x55E879F9), Color(0x33C084FC)))
                        )
                )

                // Top row inside Hero Card: Version pill & Feature tags
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0x330B0A18))
                            .border(1.dp, Color(0x30FFFFFF), CircleShape)
                            .pressable { if (profiles.isNotEmpty()) pickProfile = true else onTab(Tab.PROFILES) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "$versionTag ▾",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0x28FFFFFF))
                            .border(1.dp, Color(0x28FFFFFF), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "FAST   STABLE   CUSTOMIZABLE",
                            color = Color(0xFFE9E4FF),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                    }
                }

                // Center-Left Title: MINECRAFT / PLAY WITHOUT LIMITS
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(y = (-4).dp)
                ) {
                    Text(
                        "MINECRAFT",
                        color = Color.White,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "PLAY WITHOUT LIMITS",
                        color = Color(0xFFD8D0F5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 3.sp
                    )
                }

                // Bottom-Left Actions: PLAY button + EDIT button + optional progress
                Column(
                    modifier = Modifier.align(Alignment.BottomStart),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isDownloading && job != null) {
                        Column(Modifier.width(260.dp)) {
                            Text(
                                "${job.label} (${(job.progress * 100).toInt()}%)",
                                color = Color.White,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { job.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape),
                                color = Color(0xFFF472B6),
                                trackColor = Color(0x33FFFFFF)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Glowing PLAY button
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.horizontalGradient(
                                        if (busy) listOf(Color(0xFF6D28D9), Color(0xFF9333EA))
                                        else listOf(Color(0xFF8B5CF6), Color(0xFFEC4899))
                                    )
                                )
                                .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(14.dp))
                                .pressable {
                                    MinecraftSound.click()
                                    when {
                                        profile == null -> onTab(Tab.PROFILES)
                                        state == PlayState.LAUNCH_FAILED -> showFailure = true
                                        else -> vm.playSelected()
                                    }
                                }
                                .padding(horizontal = 24.dp, vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    playLabel,
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    versionTag,
                                    color = Color(0xFFFCE7F3),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        // EDIT button
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x33141028))
                                .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(14.dp))
                                .pressable {
                                    if (profile != null) onOpen(Overlay.EditProfile(profile.id))
                                    else onTab(Tab.PROFILES)
                                }
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                        ) {
                            Text(
                                "EDIT",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }
                }
                }
            }

            // ---------- RIGHT COLUMN (3 STACKED CARDS) ----------
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. SELECTED PROFILE CARD
                RightMenuCard(
                    modifier = Modifier.weight(1f),
                    bgAsset = "profile_card_bg.png",
                    onClick = { if (profiles.isNotEmpty()) pickProfile = true else onTab(Tab.PROFILES) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "SELECTED PROFILE",
                            color = Color(0xFF9E9BB8),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.2.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val profileIcon = rememberAssetImage("profile_icon.png")
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        Brush.linearGradient(listOf(Color(0xFF22C55E), Color(0xFF10B981)))
                                    )
                            ) {
                                if (profileIcon != null) {
                                    Image(
                                        bitmap = profileIcon,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    profile?.name ?: "Create Profile",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    versionTag,
                                    color = Color(0xFFA09DB8),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text("▾", color = Color(0xFFA09DB8), fontSize = 12.sp)
                        }
                    }
                }

                // 2. BROWSE RESOURCES CARD
                RightMenuCard(
                    modifier = Modifier.weight(1f),
                    bgAsset = "browse_card_bg.png",
                    onClick = { onTab(Tab.BROWSE) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x1FFFFFFF))
                                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            AppIcon("download", size = 18.dp, tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "BROWSE RESOURCES",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Mods · Resource Packs · Shader Packs",
                                color = Color(0xFFA09DB8),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 3. MANAGER CARD
                RightMenuCard(
                    modifier = Modifier.weight(1f),
                    bgAsset = "manager_card_bg.png",
                    onClick = { onTab(Tab.MANAGER) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x1FFFFFFF))
                                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            AppIcon("profiles", size = 18.dp, tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "MANAGER",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Manage installed mods, packs and worlds",
                                color = Color(0xFFA09DB8),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ==================== BOTTOM FLOATING DOCK ====================
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xCC121220))
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockItem("home", selected = true) { onTab(Tab.HOME) }
                DockItem("download", selected = false) { onTab(Tab.BROWSE) }
                DockItem("profiles", selected = false) { onTab(Tab.PROFILES) }
                DockItem("worlds", selected = false) { onOpen(Overlay.Worlds) }
                DockItem("accounts", selected = false) { onOpen(Overlay.Accounts) }
                DockItem("friends", selected = false) { onTab(Tab.FRIENDS) }
                DockItem("servers", selected = false) { onTab(Tab.SERVERS) }
            }
        }
    }

    // Profile Picker Dialog
    if (pickProfile) {
        ProfilePickerDialog(
            profiles = profiles,
            selectedId = profile?.id,
            onSelect = { vm.selectProfile(it.id); pickProfile = false },
            onDismiss = { pickProfile = false }
        )
    }

    // Launch Failure Dialog
    if (showFailure) {
        val failure = ui.lastFailure
        GlassDialog(onDismiss = { showFailure = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Launch Failed", color = p.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    failure?.message ?: "The game exited unexpectedly.",
                    color = p.textSecondary,
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("View Logs", { showFailure = false; onOpen(Overlay.Logs) }, Modifier.weight(1f))
                    GlassButton("Retry", { showFailure = false; vm.playSelected() }, Modifier.weight(1f), primary = true)
                }
            }
        }
    }
}

@Composable
private fun HeaderIconButton(icon: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Color(0x22FFFFFF))
            .border(1.dp, Color(0x2CFFFFFF), CircleShape)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        AppIcon(icon, size = 16.dp, tint = Color(0xFFD8D5EC))
    }
}

@Composable
private fun rememberAssetImage(fileName: String) = run {
    val ctx = LocalContext.current
    remember(fileName) {
        runCatching {
            val opts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            ctx.assets.open("card_images/$fileName").use { BitmapFactory.decodeStream(it, null, opts) }
            // Downsample large images to save RAM on low-end / 32-bit devices
            var sample = 1
            while (opts.outWidth / sample > 1280 || opts.outHeight / sample > 720) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            }
            ctx.assets.open("card_images/$fileName").use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)?.asImageBitmap()
            }
        }.getOrNull()
    }
}

@Composable
private fun BoxScope.CardAssetBackground(fileName: String, scrimAlpha: Float = 0.45f) {
    val bmp = rememberAssetImage(fileName)
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        )
        Box(
            Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
        )
    }
}

@Composable
private fun RightMenuCard(
    modifier: Modifier = Modifier,
    bgAsset: String? = null,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xCC121220))
            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(18.dp))
            .pressable(onClick = onClick),
        contentAlignment = Alignment.CenterStart
    ) {
        if (bgAsset != null) CardAssetBackground(bgAsset, scrimAlpha = 0.50f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.CenterStart,
            content = content
        )
    }
}

@Composable
private fun DockItem(icon: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        if (selected) Color(0xFF9333EA) else Color.Transparent,
        tween(180),
        label = "dockBg"
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        AppIcon(icon, size = 18.dp, tint = if (selected) Color.White else Color(0xFFA09DB8))
    }
}
