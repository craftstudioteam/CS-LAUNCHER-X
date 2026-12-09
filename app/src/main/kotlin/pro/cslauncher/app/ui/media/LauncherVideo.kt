package pro.cslauncher.app.ui.media

import android.media.MediaPlayer
import android.net.Uri
import android.view.TextureView
import android.view.Surface
import android.graphics.SurfaceTexture
import android.graphics.Matrix
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Local-only video surface. Owns its decoder and releases it when the screen leaves composition. */
@Composable
fun LauncherVideo(uri: Uri, modifier: Modifier = Modifier, loop: Boolean = false, muted: Boolean = true,
                  play: Boolean = true, onFinished: () -> Unit = {}, onError: () -> Unit = {}) {
    if (LocalInspectionMode.current) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finished by rememberUpdatedState(onFinished)
    val failed by rememberUpdatedState(onError)
    val shouldPlay by rememberUpdatedState(play)
    val view = remember(uri) { TextureView(context) }
    DisposableEffect(view, lifecycle, play) {
        var player: MediaPlayer? = null
        var surface: Surface? = null
        var prepared = false
        fun resize() {
            val p = player ?: return
            if (!prepared || view.width == 0 || view.height == 0 || p.videoWidth == 0 || p.videoHeight == 0) return
            val scale = maxOf(view.width.toFloat() / p.videoWidth, view.height.toFloat() / p.videoHeight)
            view.setTransform(Matrix().apply { setScale(p.videoWidth * scale / view.width, p.videoHeight * scale / view.height, view.width / 2f, view.height / 2f) })
        }
        fun release() { prepared = false; player?.let { runCatching { it.release() } }; player = null; surface?.release(); surface = null }
        fun sync() {
            if (prepared) runCatching {
                if (shouldPlay && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) player?.start()
                else player?.pause()
            }
        }
        fun open(texture: SurfaceTexture) {
            release()
            try {
                surface = Surface(texture)
                player = MediaPlayer().apply {
                    setDataSource(context, uri)
                    setSurface(surface)
                    isLooping = loop
                    if (muted) setVolume(0f, 0f)
                    setOnPreparedListener { prepared = true; resize(); if (!shouldPlay) seekTo(1); sync() }
                    setOnVideoSizeChangedListener { _, _, _ -> resize() }
                    setOnCompletionListener { finished() }
                    setOnErrorListener { _, _, _ -> failed(); true }
                    prepareAsync()
                }
            } catch (_: Exception) { release(); failed() }
        }
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = open(t)
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = resize()
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { release(); return true }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
        }
        if (view.isAvailable) view.surfaceTexture?.let { open(it) }
        val observer = LifecycleEventObserver { _, _ -> sync() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); view.surfaceTextureListener = null; release() }
    }
    AndroidView(factory = { view }, modifier = modifier)
}
