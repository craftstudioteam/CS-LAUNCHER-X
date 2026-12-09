package pro.cslauncher.app.jtask

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import kotlinx.serialization.json.*
import pro.cslauncher.app.Services
import pro.cslauncher.app.game.NativeBridge
import pro.cslauncher.core.content.JavaTask
import pro.cslauncher.core.content.JavaTaskRunner
import pro.cslauncher.core.launch.AndroidRuntimeEnv
import pro.cslauncher.core.runtime.RuntimeSelector
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.CsLog
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Runs one [JavaTask] (for example the Forge/NeoForge installer) on the bundled Java runtime in its own process
 * (":jtask"). A process can create only one JVM, and the task may call System.exit, so every task gets a fresh process
 * that ends with it. The result (exit code) is written next to the task file; output goes to the task's log file.
 */
class JavaTaskService : Service() {
    private val binder = Binder()
    @Volatile private var started = false

    override fun onBind(intent: Intent): IBinder {
        val spec = intent.getStringExtra(EXTRA_SPEC)
        if (spec != null && !started) { started = true; thread(name = "cs-jtask") { runTask(File(spec)) } }
        return binder
    }

    private fun runTask(specFile: File) {
        val result = File(specFile.path + ".result")
        fun finish(code: Int, message: String? = null) {
            runCatching { File(result.path + ".tmp").apply { writeText(code.toString() + (message?.let { "\n$it" } ?: "")) }.renameTo(result) }
            // The JVM (if any) cannot be unloaded: end the process so the next task starts clean.
            Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 200)
        }
        try {
            val task = decode(specFile.readText())
            val runtime = RuntimeSelector.select(task.javaMajor, true, Services.runtimes.list(), Services.platform, null).runtime
                ?: Services.runtimes.list().filter { it.major >= task.javaMajor }.minByOrNull { it.major }
                ?: error("No Java ${task.javaMajor} runtime is installed")
            val libjvm = runtime.libjvm()?.toAbsolutePath()?.toString() ?: error("Java ${runtime.major} has no libjvm.so for ${Services.abi}")
            File(task.logFile).parentFile?.mkdirs()
            if (!NativeBridge.redirectStdio(task.logFile)) error("Cannot create the task log")
            val tmp = File(cacheDir, "jtask-tmp").apply { mkdirs() }.absolutePath
            val resolv = File(cacheDir, "jtask-resolv.conf").apply { writeText(AndroidRuntimeEnv.resolvConf(dnsServers())) }
            val rt = AndroidRuntimeEnv.build(libjvm, runtime.major, emptyList(), emptyMap(), tmp, task.workDir, resolv.absolutePath,
                java.util.TimeZone.getDefault().id, android.os.Build.VERSION.RELEASE, emptyList(),
                cxxShared = File(applicationInfo.nativeLibraryDir, "libc++_shared.so").takeIf { it.isFile }?.absolutePath)
            NativeBridge.updateLinkerPath(rt.linkerPath)
            NativeBridge.preloadLibraries(rt.preload.map { it.first }.toTypedArray(), rt.preload.map { it.second }.toBooleanArray())
                ?.let { error("The Java runtime could not be loaded: $it") }
            rt.env.forEach { (k, v) -> NativeBridge.setEnv(k, v) }
            File(task.workDir).mkdirs(); NativeBridge.chdir(task.workDir)
            NativeBridge.listener = object : NativeBridge.Listener { override fun onJvmExit(code: Int) { finish(code) } }
            val opts = listOf("-Xms128m", "-Xmx${task.heapMb}m", "-Djava.class.path=" + task.classpath.joinToString(":"),
                "-Djava.net.preferIPv4Stack=true") + rt.jvmOptions   // rt.jvmOptions: headless AWT, user.home, resolver, tz
            println("[CSLauncher] Java task ${task.mainClass} on Java ${runtime.major}: ${task.args.joinToString(" ")}")
            val rc = NativeBridge.launchJvm(libjvm, opts.toTypedArray(), task.mainClass, task.args.toTypedArray(), 8)
            if (rc != 0) error("Could not start the Java thread (error $rc)")
        } catch (e: Throwable) {
            CsLog.e("JavaTask", "Task failed to start: ${e.message}", e)
            runCatching { File(decodeOrNull(specFile)?.logFile ?: return@runCatching).appendText("[CSLauncher] ${e.message}\n") }
            finish(250, e.message)
        }
    }

    private fun dnsServers(): List<String> = try {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    companion object {
        const val EXTRA_SPEC = "spec"
        const val PROCESS_SUFFIX = ":jtask"

        fun encode(t: JavaTask): String = buildJsonObject {
            put("javaMajor", t.javaMajor); put("classpath", JsonArray(t.classpath.map(::JsonPrimitive))); put("mainClass", t.mainClass)
            put("args", JsonArray(t.args.map(::JsonPrimitive))); put("workDir", t.workDir); put("logFile", t.logFile); put("heapMb", t.heapMb)
        }.toString()

        fun decode(s: String): JavaTask {
            val o = CsJson.parseToJsonElement(s).jsonObject
            fun str(k: String) = o[k]!!.jsonPrimitive.content
            return JavaTask(o["javaMajor"]!!.jsonPrimitive.int, o["classpath"]!!.jsonArray.map { it.jsonPrimitive.content }, str("mainClass"),
                o["args"]!!.jsonArray.map { it.jsonPrimitive.content }, str("workDir"), str("logFile"), o["heapMb"]!!.jsonPrimitive.int)
        }
        private fun decodeOrNull(f: File) = runCatching { decode(f.readText()) }.getOrNull()
    }
}

/**
 * Launcher-side [JavaTaskRunner]: binds [JavaTaskService] in its own process (a bound service shares the importance of
 * the installing launcher, so it is not killed in the background), streams the task log to [JavaTaskRunner.run]'s
 * callback and returns the exit code. One task at a time.
 */
class AndroidJavaTaskRunner(private val ctx: Context, private val timeoutMs: Long = 30 * 60_000L) : JavaTaskRunner {
    override fun run(task: JavaTask, onLine: (String) -> Unit): Int = synchronized(LOCK) {
        val dir = File(ctx.cacheDir, "jtask").apply { mkdirs() }
        val spec = File(dir, UUID.randomUUID().toString() + ".json").apply { writeText(JavaTaskService.encode(task)) }
        val result = File(spec.path + ".result")
        File(task.logFile).apply { parentFile?.mkdirs(); writeText("") }
        waitForProcessGone(10_000)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        val intent = Intent(ctx, JavaTaskService::class.java).putExtra(JavaTaskService.EXTRA_SPEC, spec.absolutePath)
        val bound = CountDownLatch(1); var ok = false
        Handler(Looper.getMainLooper()).post { ok = ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT); bound.countDown() }
        bound.await(10, TimeUnit.SECONDS)
        if (!ok) throw java.io.IOException("Could not start the Java task process")
        try {
            var offset = 0L
            var sawProcess = false; var goneSince = 0L
            val deadline = System.currentTimeMillis() + timeoutMs
            // Reads whole lines only (up to the last '\n'), so a UTF-8 character or a line is never split across reads.
            // String-only APIs: java.lang.StringBuilder.indexOf/substring are not in the Android API surface.
            val maxChunk = 256 * 1024
            fun pump(final: Boolean = false) {
                val f = File(task.logFile); if (!f.isFile || f.length() <= offset) return
                val buf = RandomAccessFile(f, "r").use { raf ->
                    raf.seek(offset); ByteArray((f.length() - offset).coerceAtMost(maxChunk.toLong()).toInt()).also { raf.readFully(it) }
                }
                var end = buf.lastIndexOf('\n'.code.toByte()) + 1
                if (end == 0) end = if (final || buf.size == maxChunk) buf.size else return
                offset += end
                val lines = String(buf, 0, end, Charsets.UTF_8).split('\n')
                for ((i, line) in lines.withIndex()) if (i < lines.size - 1 || line.isNotEmpty()) onLine(line.trimEnd('\r'))
            }
            while (true) {
                Thread.sleep(300)
                pump()
                if (result.isFile) { pump(true); return result.readText().lineSequence().first().trim().toIntOrNull() ?: 1 }
                val alive = processAlive()
                if (alive) { sawProcess = true; goneSince = 0 }
                else if (sawProcess) {
                    if (goneSince == 0L) goneSince = System.currentTimeMillis()
                    else if (System.currentTimeMillis() - goneSince > 3000) { pump(true); onLine("[CSLauncher] The Java task process ended without a result (killed by Android?)"); return 137 }
                }
                if (System.currentTimeMillis() > deadline) { onLine("[CSLauncher] The Java task timed out"); return 124 }
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
            }
            @Suppress("UNREACHABLE_CODE") throw IllegalStateException("unreachable")
        } finally {
            Handler(Looper.getMainLooper()).post { runCatching { ctx.unbindService(conn) } }
            spec.delete(); result.delete()
        }
    }

    private fun processAlive(): Boolean = runCatching {
        ctx.getSystemService(ActivityManager::class.java).runningAppProcesses?.any { it.processName == ctx.packageName + JavaTaskService.PROCESS_SUFFIX } == true
    }.getOrDefault(false)

    private fun waitForProcessGone(ms: Long) { val end = System.currentTimeMillis() + ms; while (processAlive() && System.currentTimeMillis() < end) Thread.sleep(200) }

    private companion object { val LOCK = Any() }
}
