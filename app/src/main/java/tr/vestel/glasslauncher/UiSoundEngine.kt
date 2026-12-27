package tr.vestel.glasslauncher

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Ultra-low-latency synthesized Liquid Glass UI sound engine (< 5ms latency, zero external audio assets).
 * Generates a subtle, warm Apple tvOS / PS5 style acoustic glass droplet tick (26ms) once into
 * cacheDir and plays it via SoundPool with automatic 55ms debounce for smooth rapid D-pad navigation.
 */
class UiSoundEngine(context: Context) {

    private val soundPool: SoundPool
    private var tickSoundId: Int = 0
    private var clickSoundId: Int = 0
    private var lastTickMs: Long = 0L

    @Volatile
    var enabled: Boolean = true

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(attrs)
            .build()

        try {
            val tickFile = File(context.cacheDir, "camtv_glass_tick.wav")
            if (!tickFile.exists() || tickFile.length() < 200L) {
                writeWav(tickFile, synthesizeGlassTick(startHz = 760.0, endHz = 460.0, durationMs = 26, gain = 0.24))
            }
            tickSoundId = soundPool.load(tickFile.absolutePath, 1)

            val clickFile = File(context.cacheDir, "camtv_glass_click.wav")
            if (!clickFile.exists() || clickFile.length() < 200L) {
                writeWav(clickFile, synthesizeGlassTick(startHz = 980.0, endHz = 620.0, durationMs = 34, gain = 0.28))
            }
            clickSoundId = soundPool.load(clickFile.absolutePath, 1)
        } catch (_: Throwable) {
        }
    }

    fun playFocusTick() {
        if (!enabled || tickSoundId == 0) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTickMs < 55L) return
        lastTickMs = now
        try {
            soundPool.play(tickSoundId, 0.34f, 0.34f, 1, 0, 1.0f)
        } catch (_: Throwable) {
        }
    }

    fun playSelectClick() {
        if (!enabled || clickSoundId == 0) return
        try {
            soundPool.play(clickSoundId, 0.42f, 0.42f, 1, 0, 1.0f)
        } catch (_: Throwable) {
        }
    }

    fun release() {
        try {
            soundPool.release()
        } catch (_: Throwable) {
        }
    }

    private fun synthesizeGlassTick(
        startHz: Double,
        endHz: Double,
        durationMs: Int,
        gain: Double
    ): ShortArray {
        val sampleRate = 22050
        val count = (sampleRate * durationMs) / 1000
        val pcm = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / count.toDouble()
            // Fast 2ms attack + smooth exponential decay for crisp organic glass/wood feel
            val attack = (t / 0.08).coerceAtMost(1.0)
            val decay = exp(-t * 7.2)
            val env = attack * decay
            val freq = startHz + (endHz - startHz) * t
            phase += 2.0 * PI * freq / sampleRate
            // Fundamental + soft 2nd harmonic
            val sample = (sin(phase) * 0.82 + sin(phase * 2.0) * 0.18) * env * gain
            pcm[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }

    private fun writeWav(outFile: File, pcm: ShortArray) {
        val sampleRate = 22050
        val dataSize = pcm.size * 2
        val totalSize = 36 + dataSize
        val bos = ByteArrayOutputStream(44 + dataSize)

        fun writeStr(s: String) = bos.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            bos.write(v and 0xFF)
            bos.write((v shr 8) and 0xFF)
            bos.write((v shr 16) and 0xFF)
            bos.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            bos.write(v and 0xFF)
            bos.write((v shr 8) and 0xFF)
        }

        writeStr("RIFF")
        writeIntLE(totalSize)
        writeStr("WAVE")
        writeStr("fmt ")
        writeIntLE(16)
        writeShortLE(1) // PCM
        writeShortLE(1) // Mono
        writeIntLE(sampleRate)
        writeIntLE(sampleRate * 2)
        writeShortLE(2)
        writeShortLE(16)
        writeStr("data")
        writeIntLE(dataSize)
        for (s in pcm) writeShortLE(s.toInt())

        FileOutputStream(outFile).use { it.write(bos.toByteArray()) }
    }
}
