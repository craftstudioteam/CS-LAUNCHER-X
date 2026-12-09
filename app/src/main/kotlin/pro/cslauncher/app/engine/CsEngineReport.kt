package pro.cslauncher.app.engine

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.RandomAccessFile

/**
 * "Report a problem" for the CS Engine: one text file with device and build info, the engine's own (already redacted)
 * diagnostics log, its exit report, the Android error file and the input diagnostics. Used by the in-game menu and by
 * the launcher's CS Engine report page. Account tokens never reach these files (the session file is deleted after start).
 */
object CsEngineReport {
    data class Part(val title: String, val file: File, val tail: Int)

    fun parts(ctx: Context): List<Part> {
        val home = CsEngine.home(ctx)
        return listOf(
            Part("Input diagnostics", File(home, CsEngine.INPUT_DIAGNOSTICS), 16 * 1024),
            Part("Exit report", File(home, CsEngine.EXIT_FILE), 16 * 1024),
            Part("Android error", File(home, CsEngine.ERROR_FILE), 32 * 1024),
            Part("Session", File(home, "performance/current-session.json"), 16 * 1024),
            Part("Engine log", File(home, "performance/diagnostic.log"), 400 * 1024),
            Part("Previous engine log", File(home, "performance/previous-diagnostic.log"), 120 * 1024),
        )
    }

    fun build(ctx: Context, header: List<String> = emptyList(), summary: String? = null): String {
        val sb = StringBuilder("CS Engine problem report\n")
        sb.append("time: ").append(java.util.Date()).append('\n')
        sb.append("device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.joinToString()}\n")
        sb.append("bundle: ").append(CsEngine.label(ctx).ifBlank { "not bundled" }).append(" · installed: ").append(CsEngine.isInstalled(ctx)).append('\n')
        sb.append("launcher: ").append(runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()).append('\n')
        CsEngine.unsupportedReason(ctx)?.let { sb.append("unsupported: ").append(it).append('\n') }
        CsEngine.installState(ctx).let { s -> sb.append("install: status ${s.status} · ${s.stage}").append(s.error?.let { " · error $it" } ?: "").append('\n') }
        header.forEach { sb.append(it).append('\n') }
        summary?.let { sb.append("\n===== summary =====\n").append(it).append('\n') }
        parts(ctx).forEach { appendTail(sb, it.file, it.tail) }
        return sb.toString()
    }

    /** Short tail of one file for showing on screen. */
    fun tail(file: File, bytes: Int): String? {
        if (!file.isFile) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length(); val start = maxOf(0L, len - bytes)
                raf.seek(start); val buf = ByteArray((len - start).toInt()); raf.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    fun appendTail(sb: StringBuilder, file: File, tail: Int) {
        sb.append("\n===== ").append(file.name).append(" =====\n")
        if (!file.isFile) { sb.append("(missing)\n"); return }
        val len = file.length()
        if (len > tail) sb.append("(last ${tail / 1024} KB of ${len / 1024} KB)\n")
        sb.append(tail(file, tail) ?: "(unreadable)").append('\n')
    }

    /** Writes the report to cache/exports and opens the share sheet. Throws when the file cannot be written. */
    fun share(ctx: Context, text: String) {
        val out = File(ctx.cacheDir, "exports/cs-engine-report.txt").apply { parentFile?.mkdirs() }
        out.writeText(text)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", out)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "CS Engine problem report").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Report a problem").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
