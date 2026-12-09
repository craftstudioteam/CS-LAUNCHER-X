package pro.cslauncher.app.engine

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.craftstudio.cslauncher.engine.horizon.HorizonNative
import pro.cslauncher.core.util.CsLog

/**
 * Proximity voice chat input: 16 kHz mono 16-bit from the voice-communication source (echo cancelled by the system),
 * fed to the engine in 20 ms frames while the engine wants the microphone. State: 1 = capturing, 2 = failed, 0 = off.
 */
class CsEngineMic {
    companion object {
        private const val RATE = 16_000
        private const val FRAME = 320
        const val STATE_OFF = 0; const val STATE_OK = 1; const val STATE_FAILED = 2
    }
    @Volatile private var thread: Thread? = null
    @Volatile private var running = false
    val active: Boolean get() = running

    /** Caller has checked RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    @Synchronized fun start() {
        if (running) return
        running = true
        thread = Thread({
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, FRAME * 2 * 8))
                if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("microphone unavailable")
                rec.startRecording()
                HorizonNative.nativeHostMicState(STATE_OK)
                val buf = ShortArray(FRAME)
                while (running) {
                    val n = rec.read(buf, 0, FRAME)
                    if (n > 0) HorizonNative.nativeHostMic(buf, n) else if (n < 0) throw IllegalStateException("read failed ($n)")
                }
                HorizonNative.nativeHostMicState(STATE_OFF)
            } catch (t: Throwable) {
                CsLog.w("CsEngineMic", "microphone: ${t.message}")
                runCatching { HorizonNative.nativeHostMicState(STATE_FAILED) }
                running = false
            } finally {
                runCatching { rec?.stop() }; runCatching { rec?.release() }
            }
        }, "cs-engine-mic").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    @Synchronized fun stop() {
        running = false
        thread?.let { runCatching { it.join(300) } }
        thread = null
    }
}
