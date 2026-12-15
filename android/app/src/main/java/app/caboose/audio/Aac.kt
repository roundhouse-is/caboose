package app.caboose.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/** Kept sound as AAC in an MP4 file, about a tenth of the WAV it is made from. */
object Aac {
    private const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    /** Enough for one voice. */
    private const val BIT_RATE = 48_000
    /** How long one call to the codec may block. Only a bound: it answers as soon as it has a buffer. */
    private const val WAIT_US = 10_000L

    /** Writes 16-bit mono [pcm] at [rate] to [out] as an m4a. [out] appears only when it is whole. */
    fun write(pcm: InputStream, rate: Int, out: File) {
        val part = File(out.path + ".part")
        val codec = MediaCodec.createEncoderByType(MIME)
        val muxer = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            codec.configure(MediaFormat.createAudioFormat(MIME, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var track = -1; var fed = 0L; var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(WAIT_US)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!; buf.clear()
                        val chunk = ByteArray(buf.remaining() and 1.inv())
                        var n = 0
                        while (n < chunk.size) { val r = pcm.read(chunk, n, chunk.size - n); if (r < 0) break; n += r }
                        n = n and 1.inv()
                        val us = fed / 2 * 1_000_000L / rate
                        if (n <= 0) { codec.queueInputBuffer(i, 0, 0, us, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { buf.put(chunk, 0, n); codec.queueInputBuffer(i, 0, n, us, 0); fed += n }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, WAIT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && track >= 0) muxer.writeSampleData(track, buf, info)
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            if (track < 0) throw java.io.IOException("No sound to write.")
            muxer.stop()
        } catch (e: Throwable) { part.delete(); throw e }
        finally { runCatching { codec.stop() }; codec.release(); runCatching { muxer.release() } }
        if (!part.renameTo(out)) { part.delete(); throw java.io.IOException("Could not keep the sound.") }
    }

    /** The rate and the length in ms of an m4a, or null when it cannot be read. */
    fun info(file: File): Pair<Int, Long>? = runCatching {
        val x = MediaExtractor()
        try { x.setDataSource(file.path); val f = x.getTrackFormat(0); f.getInteger(MediaFormat.KEY_SAMPLE_RATE) to f.getLong(MediaFormat.KEY_DURATION) / 1000 } finally { x.release() }
    }.getOrNull()
}

/** Sound as 16-bit mono PCM, read at any place. */
internal interface PcmSource : Closeable {
    val rate: Int
    /** Bytes there are now. */
    fun available(): Long
    /** Reads up to [n] bytes at [pos] into [buf]. 0 at the end. */
    fun read(pos: Long, buf: ByteArray, n: Int): Int
}

/** A WAV, also one that still grows. It holds the file open, so it reads on when the file is removed meanwhile. */
internal class WavSource(file: File) : PcmSource {
    private val f = RandomAccessFile(file, "r")
    override val rate = GrowingWav.rate(file)
    override fun available() = (f.length() - GrowingWav.HEADER).coerceAtLeast(0) and 1L.inv()
    override fun read(pos: Long, buf: ByteArray, n: Int): Int { val m = minOf(n.toLong(), available() - pos).toInt().coerceAtLeast(0); f.seek(GrowingWav.HEADER + pos); f.readFully(buf, 0, m); return m }
    override fun close() = f.close()
}

/** An m4a, decoded as it is read. A read at another place than the last one ended seeks first. */
internal class AacSource(file: File) : PcmSource {
    private val x = MediaExtractor().apply { setDataSource(file.path); selectTrack(0) }
    private val format = x.getTrackFormat(0)
    override val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private val total = format.getLong(MediaFormat.KEY_DURATION) * rate / 1_000_000 * 2
    private val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
    private val info = MediaCodec.BufferInfo()
    private var next = 0L
    private var left = ByteArray(0)
    private var ended = false

    override fun available() = total

    override fun read(pos: Long, buf: ByteArray, n: Int): Int {
        if (pos != next) seek(pos)
        while (left.isEmpty() && !ended) decode()
        val m = minOf(n, left.size)
        System.arraycopy(left, 0, buf, 0, m); left = left.copyOfRange(m, left.size); next += m
        return m
    }

    private fun seek(pos: Long) {
        codec.flush(); ended = false; left = ByteArray(0)
        val us = pos / 2 * 1_000_000L / rate
        x.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        // AAC frames are all sync frames, so the extractor lands at or just before the place, and the rest is dropped.
        var skip = ((us - x.sampleTime.coerceAtLeast(0)) * rate / 1_000_000 * 2).coerceAtLeast(0) and 1L.inv()
        next = pos
        while (skip > 0 && !ended) { if (left.isEmpty()) decode(); val d = minOf(skip, left.size.toLong()).toInt(); left = left.copyOfRange(d, left.size); skip -= d }
    }

    private fun decode() {
        val i = codec.dequeueInputBuffer(WAIT_US)
        if (i >= 0) {
            val n = x.readSampleData(codec.getInputBuffer(i)!!, 0)
            if (n < 0) codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM) else { codec.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() }
        }
        val o = codec.dequeueOutputBuffer(info, WAIT_US)
        if (o >= 0) {
            val b = codec.getOutputBuffer(o)!!
            val out = ByteArray(info.size); b.position(info.offset); b.get(out)
            codec.releaseOutputBuffer(o, false)
            left += if (channels > 1) mono(out, channels) else out
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
        }
    }

    private fun mono(pcm: ByteArray, ch: Int): ByteArray { val out = ByteArray(pcm.size / ch); for (i in 0 until out.size / 2) { out[2 * i] = pcm[2 * i * ch]; out[2 * i + 1] = pcm[2 * i * ch + 1] }; return out }

    override fun close() { runCatching { codec.stop() }; codec.release(); x.release() }

    private companion object { const val WAIT_US = 10_000L }
}
