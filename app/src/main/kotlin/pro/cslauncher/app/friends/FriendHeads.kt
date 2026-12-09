package pro.cslauncher.app.friends

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.*
import pro.cslauncher.app.Services
import pro.cslauncher.app.ui.screens.SkinFace

/**
 * Friend heads: the skins friends published through their CS account (`cs_get_skins`, batched), drawn as a face with
 * the hat layer. Unknown players show the plain head icon; misses are retried after each friends sync.
 */
object FriendHeads {
    private val skins = mutableStateMapOf<String, ImageBitmap>()
    private val pending = HashSet<String>()
    private val missing = HashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var batch: Job? = null

    fun invalidateMissing() { synchronized(pending) { missing.clear() } }

    private fun request(name: String) {
        val key = name.lowercase()
        synchronized(pending) {
            if (skins.containsKey(key) || key in missing || !pending.add(key)) return
            if (batch != null) return
            batch = scope.launch {
                try { while (true) {
                    delay(150)  // gather the whole list's names into one call
                    val names = synchronized(pending) { pending.toList().also { if (it.isEmpty()) batch = null } }
                    if (names.isEmpty()) break
                    val got = runCatching { Services.remoteSkins.skinsOf(names) }.getOrDefault(emptyMap())
                    val decoded = got.mapNotNull { (n, png) -> BitmapFactory.decodeByteArray(png, 0, png.size)?.takeIf { it.width == 64 }?.let { n to it.asImageBitmap() } }.toMap()
                    withContext(Dispatchers.Main) { skins.putAll(decoded) }
                    synchronized(pending) { names.forEach { n -> pending.remove(n); if (n !in decoded) missing += n } }
                } } finally { synchronized(pending) { batch = null; pending.clear() } }
            }
        }
    }

    @Composable
    fun Head(name: String?, size: Dp, modifier: Modifier = Modifier) {
        val key = name?.lowercase()
        if (key != null) LaunchedEffect(key) { request(key) }
        SkinFace(key?.let { skins[it] }, size, modifier)
    }
}
