package pro.cslauncher.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.ui.theme.*
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Screenshots and recordings inside the launcher: thumbnails decoded off the main thread, and a full-screen viewer
 * (swipe between items, pinch/double-tap zoom for pictures, a built-in player with seek bar for videos).
 */
object MediaThumbs {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private fun sampleFor(w: Int, h: Int, maxPx: Int): Int { var s = 1; while (maxOf(w, h) / (s * 2) >= maxPx) s *= 2; return s }

    /** A downscaled picture of [f] (first second of a video); null when it cannot be read. Call off the main thread. */
    fun load(f: File, maxPx: Int, video: Boolean): Bitmap? {
        val key = "${f.absolutePath}|${f.lastModified()}|$maxPx"
        cache.get(key)?.let { return it }
        val bmp = runCatching { if (video) videoFrame(f, maxPx) else picture(f, maxPx) }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    fun picture(f: File, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        if (o.outWidth <= 0) return null
        return BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sampleFor(o.outWidth, o.outHeight, maxPx) })
    }

    private fun videoFrame(f: File, maxPx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) return Thumbs29.video(f, maxPx)
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            val frame = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val scale = maxPx.toFloat() / maxOf(frame.width, frame.height)
            if (scale < 1f) Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true) else frame
        } finally { runCatching { r.release() } }
    }

    /** Length of a video in milliseconds, or null. Call off the main thread. */
    fun videoDurationMs(f: File): Long? {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(f.absolutePath); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() }
        catch (e: Exception) { null } finally { runCatching { r.release() } }
    }
}

@androidx.annotation.RequiresApi(29)
private object Thumbs29 {
    fun video(f: File, maxPx: Int): Bitmap = ThumbnailUtils.createVideoThumbnail(f, Size(maxPx, maxPx * 9 / 16), null)
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** A thumbnail tile: fades in once decoded; videos get a play badge and their length. */
@Composable
fun MediaThumb(file: File, video: Boolean, modifier: Modifier = Modifier, maxPx: Int = 480) {
    val p = LocalPalette.current
    val inspection = LocalInspectionMode.current
    val bmp by produceState<Bitmap?>(null, file.absolutePath, file.lastModified()) {
        if (!inspection) value = withContext(Dispatchers.IO) { MediaThumbs.load(file, maxPx, video) }
    }
    val dur by produceState<Long?>(null, file.absolutePath) {
        if (video && !inspection) value = withContext(Dispatchers.IO) { MediaThumbs.videoDurationMs(file) }
    }
    val shown = remember { Animatable(0f) }
    LaunchedEffect(bmp) { if (bmp != null) shown.animateTo(1f, tween(220)) }
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(p.text.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b == null) AppIcon(if (video) "record" else "image", size = 26.dp, tint = p.textMuted)
        else Image(remember(b) { b.asImageBitmap() }, null, Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }, contentScale = ContentScale.Crop)
        if (video) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                AppIcon("play", size = 20.dp, tint = Color.White)
            }
            dur?.let { d ->
                Text(formatDuration(d), color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
    }
}

/**
 * Full-screen viewer for [files] starting at [start]. Swipe sideways for the next/previous item; tap toggles the bars.
 * [onDelete] deletes a file (after the user confirmed) and returns whether it worked.
 */
@Composable
fun MediaViewer(files: List<File>, start: Int, video: Boolean, onDismiss: () -> Unit, onShare: (File) -> Unit, onDelete: (File) -> Boolean) {
    val items = remember(files) { files.toMutableStateList() }
    if (items.isEmpty()) { LaunchedEffect(Unit) { onDismiss() }; return }
    val reduce = LocalReduceMotion.current
    val pager = rememberPagerState(start.coerceIn(0, items.lastIndex)) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<File?>(null) }
    val appear = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear.value; val s = 0.94f + 0.06f * appear.value; scaleX = s; scaleY = s }.background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { items[it].absolutePath }) { page ->
                val f = items[page]
                if (video) VideoPage(f, active = pager.settledPage == page, chrome = chrome, onToggleChrome = { chrome = !chrome }, onShowChrome = { chrome = it })
                else ZoomableImage(f, onZoomed = { zoomed = it }, onTap = { chrome = !chrome })
            }
            // ------------------------------------------------ top bar: position, name/date, share, delete, close
            AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { -it / 2 },
                exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 2 }) {
                val cur = items.getOrNull(pager.currentPage)
                Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton("back", "Close", onDismiss, size = 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cur?.name ?: "", color = Color.White, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${pager.currentPage + 1} / ${items.size}" + (cur?.let { " · " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it.lastModified())) + " · " + formatBytes(it.length()) } ?: ""),
                            color = Color(0xB3FFFFFF), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (cur != null) {
                        GlassIconButton("upload", "Share", { onShare(cur) }, size = 36.dp)
                        Spacer(Modifier.width(8.dp))
                        GlassIconButton("trash", "Delete", { confirmDelete = cur }, style = GlassStyle.DANGER, size = 36.dp)
                    }
                }
            }
        }
        confirmDelete?.let { f ->
            ConfirmDialog("Delete?", "${f.name} will be deleted.", "Delete", destructive = true, onConfirm = {
                if (onDelete(f)) { items.remove(f); if (items.isEmpty()) onDismiss() }
                confirmDelete = null
            }, onDismiss = { confirmDelete = null })
        }
    }
}

/** A picture that fits the screen; pinch or double-tap to zoom, drag to pan while zoomed (swiping pages otherwise). */
@Composable
private fun ZoomableImage(file: File, onZoomed: (Boolean) -> Unit, onTap: () -> Unit) {
    val inspection = LocalInspectionMode.current
    val bmp by produceState<Bitmap?>(null, file.absolutePath) {
        if (!inspection) value = withContext(Dispatchers.IO) { runCatching { MediaThumbs.picture(file, 2560) }.getOrNull() }
    }
    val scale = remember { Animatable(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(scale.value > 1.01f) { onZoomed(scale.value > 1.01f) }
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1f) / 2f; val maxY = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    Box(Modifier.fillMaxSize()
        .onSizeChanged { size = it }
        .pointerInput(Unit) {
            detectTapGestures(onTap = { onTap() }, onDoubleTap = { at ->
                scope.launch {
                    if (scale.value > 1.01f) { offset = Offset.Zero; scale.animateTo(1f, tween(220)) }
                    else {
                        val target = 2.5f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        offset = clamp((center - at) * (target - 1f), target)
                        scale.animateTo(target, tween(220))
                    }
                }
            })
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val zoom = event.calculateZoom(); val pan = event.calculatePan()
                    // One finger at 1x is left to the pager (swipe to the next picture); pinch or a zoomed picture is ours.
                    if (event.changes.size > 1 || scale.value > 1.01f) {
                        val s = (scale.value * zoom).coerceIn(1f, 5f)
                        scope.launch { scale.snapTo(s) }
                        offset = if (s <= 1.01f) Offset.Zero else clamp(offset + pan, s)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }, contentAlignment = Alignment.Center) {
        val b = bmp
        if (b == null) AppIcon("image", size = 36.dp, tint = Color(0x66FFFFFF))
        else Image(remember(b) { b.asImageBitmap() }, file.name, Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale.value; scaleY = scale.value; translationX = offset.x; translationY = offset.y
        }, contentScale = ContentScale.Fit)
    }
}

/** Built-in player: Android's VideoView with our own controls (play/pause, seek bar, time), which hide while playing. */
@Composable
private fun VideoPage(file: File, active: Boolean, chrome: Boolean, onToggleChrome: () -> Unit, onShowChrome: (Boolean) -> Unit) {
    val p = LocalPalette.current
    if (LocalInspectionMode.current) { Box(Modifier.fillMaxSize()); return }
    var view by remember { mutableStateOf<VideoView?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var seeking by remember { mutableStateOf(false) }
    fun play() { view?.let { if (prepared) { it.start(); playing = true } } }
    fun pause() { view?.let { it.pause(); playing = false } }
    // Starts when its page settles, pauses when swiped away.
    LaunchedEffect(active, prepared) { if (active && prepared) play() else if (!active) pause() }
    // The position is only polled while playing (4 times a second).
    LaunchedEffect(playing, seeking) { while (playing && !seeking && isActive) { view?.let { position = it.currentPosition }; delay(250) } }
    // The bars hide 2.5 s after they were shown while the video plays.
    LaunchedEffect(chrome, playing) { if (chrome && playing) { delay(2500); onShowChrome(false) } }
    DisposableEffect(Unit) { onDispose { view?.stopPlayback() } }

    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onToggleChrome() }, onDoubleTap = { if (playing) pause() else play() }) },
        contentAlignment = Alignment.Center) {
        AndroidView({ ctx ->
            VideoView(ctx).apply {
                setOnPreparedListener { mp -> duration = mp.duration; prepared = true; mp.isLooping = false }
                setOnCompletionListener { playing = false; position = duration; onShowChrome(true) }
                setOnErrorListener { _, what, extra -> error = "This video cannot be played ($what/$extra)"; playing = false; true }
                setVideoPath(file.absolutePath)
                view = this
            }
        }, Modifier.wrapContentSize())
        error?.let { Text(it, color = p.danger, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(16.dp)) }
        // ------------------------------------------------ centre play/pause and bottom seek bar
        AnimatedVisibility(chrome && error == null, Modifier.align(Alignment.Center), enter = fadeIn(tween(140)), exit = fadeOut(tween(140))) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(Color(0x8C000000)).pressable(scaleTo = 0.9f) { if (playing) pause() else play() },
                contentAlignment = Alignment.Center) { AppIcon(if (playing) "pause" else "play", size = 30.dp, tint = Color.White) }
        }
        AnimatedVisibility(chrome && error == null, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 2 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 }) {
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(formatDuration(position.toLong()), color = Color.White, fontSize = 11.sp, modifier = Modifier.width(52.dp))
                GlassSlider(if (duration > 0) position.toFloat() / duration else 0f, { f ->
                    seeking = true; position = (f * duration).toInt(); view?.seekTo(position); onShowChrome(true)
                }, 0f..1f, Modifier.weight(1f))
                LaunchedEffect(seeking) { if (seeking) { delay(400); seeking = false } }
                Text(formatDuration(duration.toLong()), color = Color(0xB3FFFFFF), fontSize = 11.sp, modifier = Modifier.width(52.dp).padding(start = 8.dp))
            }
        }
    }
}

