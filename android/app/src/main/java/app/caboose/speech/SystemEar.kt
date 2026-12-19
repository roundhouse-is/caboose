package app.caboose.speech

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import androidx.annotation.RequiresApi
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The speech recognition of the phone, used where Parakeet cannot fit. Android 13 and later hear the same 16 kHz recording through
 * EXTRA_AUDIO_SOURCE; older versions let the recognizer listen live for the turn. Every recognition is bounded by the recording and a
 * timeout, because the recognizer can hang.
 */
object SystemEar {
    const val NAME = "Your phone's speech recognition (Google)"
    const val DID_NOT_HEAR = "Your phone's speech recognition did not hear that. Try again."
    const val DENIED = "Caboose may not use your phone's speech recognition. Allow it in Settings."
    const val GOES = "Your voice goes to Google."

    private val state = MutableStateFlow(false)
    val availableFlow: StateFlow<Boolean> = state
    val available get() = state.value

    @Volatile private var ctx: Context? = null
    private const val RATE = 16_000
    private const val CHUNK = 3_200 // 100 ms of 16 kHz, 16 bit mono

    fun attach(c: Context) {
        ctx = c.applicationContext
        refresh()
    }

    /** Reads availability again, also after a debug launch flag changed what this build pretends to have. */
    fun refresh() {
        val c = ctx
        state.value = if (EarBuild.systemEarNone()) false else EarBuild.fakeWords() != null || (c != null && platform(c))
    }

    private fun platform(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) true
        else SpeechRecognizer.isRecognitionAvailable(c)

    /** Older Android has no API to hand a recording to the recognizer, so it listens to the microphone during the turn. */
    val liveOnly get() = available && Build.VERSION.SDK_INT < 33 && EarBuild.fakeWords() == null

    internal interface SystemRun {
        fun cancel()
        fun destroy()
    }

    /** One recognition bounded by [limitMs]. On timeout the recognizer is cancelled and destroyed, and the person is told. */
    internal suspend fun hear(limitMs: Long, start: (done: (String) -> Unit, fail: (Throwable?) -> Unit) -> SystemRun): String {
        val reply = CompletableDeferred<String>()
        val run = start({ text -> reply.complete(text) }, { e -> reply.completeExceptionally(e ?: EarFault(DID_NOT_HEAR)) })
        return try {
            val text = withTimeoutOrNull(limitMs) { reply.await() }
            if (text == null) {
                run.cancel(); run.destroy()
                throw EarFault(DID_NOT_HEAR)
            }
            EarWords.said(text.trim())
        } catch (e: CancellationException) {
            run.cancel(); run.destroy(); throw e
        } catch (e: EarFault) {
            run.destroy(); throw e
        } catch (e: Exception) {
            run.destroy(); throw EarFault(DID_NOT_HEAR)
        } finally {
            runCatching { run.destroy() }
        }
    }

    private fun intent(language: String): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, true)
        }

    private fun makeRecognizer(c: Context): SpeechRecognizer =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) SpeechRecognizer.createOnDeviceSpeechRecognizer(c)
        else SpeechRecognizer.createSpeechRecognizer(c)

    /** The words of a whole recording, through EXTRA_AUDIO_SOURCE on Android 13 and later. */
    suspend fun hear(wav: ByteArray): String {
        EarBuild.fakeWords()?.let { return EarWords.said(it.trim()) }
        val c = ctx ?: throw EarFault(DENIED)
        if (Build.VERSION.SDK_INT < 33) throw EarFault(DID_NOT_HEAR)
        val pcm = wav.copyOfRange(44.coerceAtMost(wav.size), wav.size)
        if (pcm.size < 2) return ""
        return hear(EarLimits.hear(pcm.size)) { done, fail -> WholeRun(c, pcm, done, fail) }
    }

    /** Lets the recognizer listen live for one turn, for Android before 13. [stopped] ends dictation at a tap. */
    suspend fun listen(maxMs: Long, stopped: () -> Boolean = { false }): String {
        EarBuild.fakeWords()?.let { return EarWords.said(it.trim()) }
        val c = ctx ?: throw EarFault(DENIED)
        return hear(maxMs + EarLimits.hear(0)) { done, fail -> LiveRun(c, stopped, done, fail) }
    }

    @RequiresApi(33)
    private class WholeRun(
        private val ctx: Context, private val pcm: ByteArray, private val done: (String) -> Unit, private val fail: (Throwable?) -> Unit,
    ) : SystemRun {
        private val main = Handler(Looper.getMainLooper())
        private val finished = AtomicBoolean(false)
        private val stopped = AtomicBoolean(false)
        private var recognizer: SpeechRecognizer? = null
        private var pipe: Array<ParcelFileDescriptor>? = null
        private var writer: Thread? = null
        private var partial = ""

        init {
            main.post {
                if (stopped.get()) return@post
                try {
                    val p = ParcelFileDescriptor.createPipe(); pipe = p
                    val r = makeRecognizer(ctx); recognizer = r
                    r.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) answer(partial)
                            else finish(EarFault(DID_NOT_HEAR))
                        }
                        override fun onResults(results: Bundle?) {
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            answer(list?.firstOrNull()?.ifBlank { null } ?: partial)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {
                            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { partial = it }
                        }
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    r.startListening(intent(Locale.getDefault().toLanguageTag()).apply {
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, p[0])
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    })
                    writer = Thread({ feed(p[1]) }, "system-ear-feed").apply { isDaemon = true; start() }
                } catch (e: Exception) { finish(EarFault(DID_NOT_HEAR)) }
            }
        }

        /** Four times the speed of speech: faster than real time, and slower than one write, which a long recording failed. */
        private fun feed(fd: ParcelFileDescriptor) {
            try {
                FileOutputStream(fd.fileDescriptor).use { out ->
                    var at = 0
                    while (at < pcm.size && !stopped.get()) {
                        val n = minOf(CHUNK, pcm.size - at)
                        out.write(pcm, at, n); out.flush(); at += n
                        if (at < pcm.size) Thread.sleep(25)
                    }
                }
            } catch (_: Exception) { /* closed on the end of the run */ }
        }

        private fun answer(text: String) { if (finished.compareAndSet(false, true)) done(text) }
        private fun finish(e: Throwable) { if (finished.compareAndSet(false, true)) fail(e) }

        override fun cancel() { stopped.set(true); close(false) }
        override fun destroy() { stopped.set(true); close(true) }

        private fun close(destroy: Boolean) {
            main.post {
                val r = recognizer; recognizer = null
                runCatching { r?.cancel() }
                if (destroy) runCatching { r?.destroy() }
                pipe?.forEach { runCatching { it.close() } }; pipe = null
            }
        }
    }

    private class LiveRun(
        private val ctx: Context, private val stopped: () -> Boolean, private val done: (String) -> Unit, private val fail: (Throwable?) -> Unit,
    ) : SystemRun {
        private val main = Handler(Looper.getMainLooper())
        private val finished = AtomicBoolean(false)
        private val ended = AtomicBoolean(false)
        private var recognizer: SpeechRecognizer? = null
        private var partial = ""
        private var watch: Thread? = null
        private val askStop = AtomicBoolean(false)

        init {
            main.post {
                if (ended.get()) return@post
                try {
                    val r = makeRecognizer(ctx); recognizer = r
                    r.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) answer(partial)
                            else finish(EarFault(DID_NOT_HEAR))
                        }
                        override fun onResults(results: Bundle?) {
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            answer(list?.firstOrNull()?.ifBlank { null } ?: partial)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {
                            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { partial = it }
                        }
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    r.startListening(intent(Locale.getDefault().toLanguageTag()).apply {
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
                    })
                    watch = Thread({
                        while (!finished.get() && !ended.get()) {
                            if (stopped() && askStop.compareAndSet(false, true)) main.post { recognizer?.stopListening() }
                            try { Thread.sleep(80) } catch (_: InterruptedException) { break }
                        }
                    }, "system-ear-stop").apply { isDaemon = true; start() }
                } catch (e: Exception) { finish(EarFault(DID_NOT_HEAR)) }
            }
        }

        private fun answer(text: String) { if (finished.compareAndSet(false, true)) done(text) }
        private fun finish(e: Throwable) { if (finished.compareAndSet(false, true)) fail(e) }
        override fun cancel() { ended.set(true); close(false) }
        override fun destroy() { ended.set(true); close(true) }
        private fun close(destroy: Boolean) {
            main.post {
                val r = recognizer; recognizer = null
                runCatching { r?.cancel() }
                if (destroy) runCatching { r?.destroy() }
            }
        }
    }
}
