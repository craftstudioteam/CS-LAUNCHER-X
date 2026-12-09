package pro.cslauncher.app.jar

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pro.cslauncher.app.Services
import pro.cslauncher.app.jtask.AndroidJavaTaskRunner
import pro.cslauncher.core.content.ExecutableJar
import pro.cslauncher.core.content.JavaTask
import java.io.File
import java.util.UUID

data class JarExecutionState(
    val busy: Boolean = false, val selected: File? = null, val name: String = "", val info: ExecutableJar.Info? = null,
    val status: String = "Choose a JAR to inspect it.", val output: String = "", val exitCode: Int? = null,
)

/** JARs are trusted code, not sandboxed. The separate Java process shares the app's Android UID. */
object JarExecutor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(JarExecutionState())
    val state = mutable.asStateFlow()

    @Synchronized fun select(context: Context, uri: Uri) {
        if (mutable.value.busy) return
        val old = mutable.value.selected
        mutable.value = JarExecutionState(busy = true, status = "Reading and inspecting JAR…")
        scope.launch {
            val dir = File(context.cacheDir, "execute-jar").apply { mkdirs() }
            val dest = File(dir, UUID.randomUUID().toString() + ".jar")
            try {
                val name = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull()?.take(120) ?: "Selected JAR"
                val input = context.contentResolver.openInputStream(uri) ?: error("Android could not open this file")
                input.use { src -> dest.outputStream().use { out ->
                    val buf = ByteArray(8192); var total = 0L
                    while (true) { val n = src.read(buf); if (n < 0) break; total += n
                        require(total <= ExecutableJar.MAX_BYTES) { "JAR is larger than 128 MB" }; out.write(buf, 0, n) }
                } }
                val info = ExecutableJar.inspect(dest.toPath())
                old?.delete()
                mutable.value = JarExecutionState(selected = dest, name = name, info = info, status = "Ready to run after confirmation")
            } catch (e: Exception) {
                dest.delete(); old?.delete()
                mutable.value = JarExecutionState(status = "Could not open JAR: ${e.message ?: "unknown error"}")
            }
        }
    }

    @Synchronized fun run(arguments: String, javaChoice: Int? = null) {
        val before = mutable.value
        if (before.busy || before.selected == null || before.info == null) return
        val required = javaChoice ?: before.info.minimumJava
        if (required < before.info.minimumJava) {
            mutable.value = before.copy(status = "The main class needs Java ${before.info.minimumJava} or newer"); return
        }
        val args = try { ExecutableJar.parseArgs(arguments) } catch (e: Exception) {
            mutable.value = before.copy(status = e.message ?: "Invalid arguments"); return
        }
        mutable.value = before.copy(busy = true, status = "Preparing Java…", output = "", exitCode = null)
        scope.launch {
            try {
                check(!Services.otherGameProcessRunning()) { "Close Minecraft or the other Java task before running a JAR" }
                Services.provisioner.ensureRuntime(required) { msg -> mutable.update { it.copy(status = msg) } }
                val selectedRuntime = pro.cslauncher.core.runtime.RuntimeSelector.select(
                    required, true, Services.runtimes.list(), Services.platform, null).runtime
                check(selectedRuntime?.libjvm() != null) { "No compatible Android Java $required+ runtime is installed for this CPU" }
                val log = File(Services.app.filesDir, "logs/execute-jar.log")
                val root = Services.dirs.root.toAbsolutePath().toString()
                val task = JavaTask(required, listOf(before.selected.absolutePath), before.info.mainClass,
                    args, root, log.absolutePath)
                mutable.update { it.copy(status = "Running ${before.name} (headless)…") }
                val code = AndroidJavaTaskRunner(Services.app).run(task) { line ->
                    mutable.update { it.copy(output = (it.output + line.take(2048) + "\n").takeLast(12000)) }
                }
                mutable.update { it.copy(busy = false, exitCode = code, status = if (code == 0) "JAR finished (exit 0). Check its output for results." else "JAR failed or stopped (exit $code). Check output below.") }
            } catch (e: Exception) {
                mutable.update { it.copy(busy = false, status = "Could not run JAR: ${e.message ?: "unknown error"}") }
            }
        }
    }
}
