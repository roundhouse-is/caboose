package app.caboose.audio

import android.content.Context
import android.content.Intent
import app.caboose.speech.PhoneVoices
import java.io.File

/**
 * Debug builds can hear WAV files in place of the microphone, named by the launch extra `mic_wav` with `:` between them, so that Live
 * can be tried on an emulator without sound. Each file is heard once, in order, then only silence.
 */
object MicBuild {
    private var files: ArrayDeque<File>? = null

    fun read(ctx: Context, intent: Intent) {
        val names = intent.getStringExtra("mic_wav") ?: return
        val all = names.split(':').filter { it.isNotBlank() }.map { File(it).takeIf(File::isAbsolute) ?: File(ctx.filesDir, it) }
        synchronized(this) { files = if (all.isEmpty()) null else ArrayDeque(all) }
    }

    fun open(rate: Int): MicIn? = synchronized(this) { files }?.let { WavMic(rate, { next(rate) }) }

    private fun next(rate: Int): ByteArray? = synchronized(this) { files?.removeFirstOrNull() }?.let { f ->
        PhoneVoices.sound(f.readBytes()).let { (pcm, from) -> Pcm.resample(pcm, from, rate) }
    }
}
