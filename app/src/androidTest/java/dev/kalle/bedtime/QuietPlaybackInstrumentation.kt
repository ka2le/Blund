package dev.kalle.bedtime

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Exercises the real PlaybackEngine -> renderer -> PCM processor path on Android, without JUnit dependencies. */
@UnstableApi
class QuietPlaybackInstrumentation : Instrumentation() {
    private var nightServiceOnly = false
    private var workflowOnly = false
    private var linkedApp: String? = null
    private var sleepOnly = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        nightServiceOnly = arguments?.getString("nightService") == "true"
        workflowOnly = arguments?.getString("workflow") == "true"
        linkedApp = arguments?.getString("linkedApp")
        sleepOnly = arguments?.getString("sleep") == "true"
        start()
    }

    override fun onStart() {
        val report = Bundle().apply {
            putString("id", "InstrumentationTestRunner")
            putString("class", this@QuietPlaybackInstrumentation.javaClass.name)
            putString("test", "quietPercentageReachesActualPlaybackOutput")
            putInt("numtests", 1)
            putInt("current", 1)
        }
        sendStatus(1, report)
        val testContext = IsolatedContext(targetContext)
        var engine: PlaybackEngine? = null
        val latest = AtomicReference<PeakRange>()
        val observed = ConcurrentLinkedQueue<PeakRange>()
        val results = mutableListOf<String>()
        var passed = false
        fun observe(buffer: ByteBuffer) {
            if (!buffer.hasRemaining()) return
            var minimum = Int.MAX_VALUE
            var maximum = 0
            while (buffer.hasRemaining()) {
                val sample = abs(buffer.short.toInt())
                minimum = minOf(minimum, sample)
                maximum = maxOf(maximum, sample)
            }
            val range = PeakRange(minimum, maximum)
            latest.set(range)
            observed.add(range)
        }
        fun expectOutput(label: String, expected: Int, change: () -> Unit) {
            runOnMainSync(change)
            // Require freshly processed audio after the command, allowing the 10 ms ramp to finish.
            latest.set(null)
            val deadline = SystemClock.elapsedRealtime() + 8000
            while (SystemClock.elapsedRealtime() < deadline) {
                val sample = latest.get()
                if (sample != null && abs(sample.minimum - expected) <= 1 && abs(sample.maximum - expected) <= 1) {
                    results += "$label: PCM peak $expected / $SOURCE_PEAK"
                    return
                }
                SystemClock.sleep(20)
            }
            error("$label: expected PCM peak $expected, observed ${latest.get()}")
        }
        try {
            val source = File(testContext.filesDir, "quiet-test.wav")
            writeTestWave(source, SOURCE_PEAK, 60)
            if (workflowOnly || nightServiceOnly || sleepOnly || linkedApp != null) {
                when {
                    linkedApp != null -> runConnectedChecks(this, ListeningApp.valueOf(linkedApp!!), results)
                    workflowOnly -> {
                        runLibraryRecoveryChecks(testContext, results)
                        runWorkflowPlaybackChecks(this, testContext, source, results)
                    }
                    nightServiceOnly -> runNightMotionServiceChecks(this, source, results)
                    else -> runSleepAndLevelingChecks(this, testContext, source, results)
                }
                report.putString("stream", "\n" + results.joinToString("\n") + "\n")
                sendStatus(0, report)
                passed = true
                return
            }
            val show = Show("quiet-test", "Quiet test", listOf(
                Track(source.toURI().toString(), "first.wav", emptyList()),
                Track(source.toURI().toString() + "#second", "second.wav", emptyList()),
            ))
            val library = Library(testContext)
            check(library.quietOutputPercent == 5 && library.quietEnabled)
            library.saveDefaults(SleepSettings(mode = SleepMode.OFF))
            expectOutput("Startup at default 5%", 600) {
                engine = PlaybackEngine(testContext, library).also {
                    it.quietAudio.outputObserver = ::observe
                    it.playShow(show)
                }
            }
            check(observed.all { it.maximum <= 600 }) { "Startup emitted unattenuated samples" }
            expectOutput("Quiet off", 12000) { engine!!.setQuiet(false) }
            expectOutput("Change saved strength while off", 12000) { engine!!.setQuietOutputPercent(1) }
            expectOutput("Quiet on at 1%", 120) { engine!!.setQuiet(true) }
            expectOutput("Live change to 20%", 2400) { engine!!.setQuietOutputPercent(20) }
            expectOutput("Live change to 5%", 600) { engine!!.setQuietOutputPercent(5) }
            expectOutput("Seek retains 5%", 600) { engine!!.seek(5000) }
            expectOutput("Next track retains 5%", 600) { engine!!.next() }
            runOnMainSync {
                check(engine!!.player.currentMediaItemIndex == 1)
                engine!!.release()
                engine = null
            }
            observed.clear()
            val restored = Library(testContext)
            check(restored.quietEnabled && restored.quietOutputPercent == 5)
            expectOutput("Restart retains 5%", 600) {
                engine = PlaybackEngine(testContext, restored).also {
                    it.quietAudio.outputObserver = ::observe
                    it.playShow(show)
                }
            }
            check(observed.all { it.maximum <= 600 }) { "Restart emitted unattenuated samples" }
            runOnMainSync { engine!!.release(); engine = null }
            runSleepAndLevelingChecks(this, testContext, source, results)
            runResumePlaybackChecks(this, testContext, source, results)
            runMotionPlaybackChecks(this, testContext, source, results)
            runMotionRuleChecks(this, testContext, source, results)
            runMotionFlipChecks(this, testContext, source, results)
            runLibraryRecoveryChecks(testContext, results)
            runWorkflowPlaybackChecks(this, testContext, source, results)
            runSeriesSettingsChecks(testContext, results)
            runBackgroundChecks(testContext, results)
            report.putString("stream", "\n" + results.joinToString("\n") + "\n")
            sendStatus(0, report)
            passed = true
        } catch (error: Throwable) {
            report.putString("stack", error.stackTraceToString())
            report.putString("stream", "\n" + results.joinToString("\n") + "\n" + error.stackTraceToString())
            sendStatus(-2, report)
        } finally {
            runOnMainSync { engine?.release() }
            testContext.cleanUp()
            val group = when {
                workflowOnly -> "workflow"
                nightServiceOnly -> "night service"
                sleepOnly -> "sleep"
                else -> "playback"
            }
            finish(if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", if (passed) "\nOK (${results.size} $group checks)\n" else "\nFAILURES\n")
            })
        }
    }

    private data class PeakRange(val minimum: Int, val maximum: Int)

    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val suffix = "quiet-test-${System.nanoTime()}"
        private val directory = File(base.cacheDir, suffix).apply { mkdirs() }
        private val preferenceNames = mutableSetOf<String>()
        override fun getFilesDir(): File = directory
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "$name-$suffix"
            preferenceNames += isolated
            return super.getSharedPreferences(isolated, mode)
        }
        fun cleanUp() {
            preferenceNames.forEach { baseContext.deleteSharedPreferences(it) }
            directory.deleteRecursively()
        }
    }

    companion object { private const val SOURCE_PEAK = 12000 }
}

internal fun writeTestWave(file: File, peak: Int, seconds: Int) {
    val sampleRate = 48000
    val frames = sampleRate * seconds
    val bytes = frames * 2
    val buffer = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
    buffer.putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
    buffer.putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes)
    repeat(frames) { buffer.putShort((if (it % 480 < 240) peak else -peak).toShort()) }
    file.writeBytes(buffer.array())
}
