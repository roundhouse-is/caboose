package app.caboose.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler

/** What Live and dictation hear, as 16-bit mono PCM: the microphone, or in a debug build a recorded file (see `MicBuild`). */
interface MicIn : AutoCloseable {
    /** Fills [len] bytes of [buf] from [off], waiting as long as a microphone would take to hear them. Returns the count, or a negative number when it failed. */
    fun read(buf: ByteArray, off: Int, len: Int): Int

    companion object {
        /** Opens what is heard at [rate] from the [source] of `MediaRecorder.AudioSource`, with [bytes] of buffer. [echo] turns on the phone's echo canceller where it has one. */
        fun open(rate: Int, source: Int, bytes: Int, echo: Boolean = false): MicIn = MicBuild.open(rate) ?: PhoneMic(rate, source, bytes, echo)
    }
}

/** The phone's microphone. Live asks for the permission before it opens one. */
@SuppressLint("MissingPermission")
private class PhoneMic(rate: Int, source: Int, bytes: Int, echo: Boolean) : MicIn {
    private val rec = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), bytes))
    private val aec: AcousticEchoCanceler?

    init {
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw MicException("The microphone is not available.") }
        aec = if (echo && AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { close(); throw MicException("The microphone is in use by another app.") }
    }

    override fun read(buf: ByteArray, off: Int, len: Int) = rec.read(buf, off, len)

    override fun close() { aec?.release(); runCatching { rec.stop() }; rec.release() }
}
