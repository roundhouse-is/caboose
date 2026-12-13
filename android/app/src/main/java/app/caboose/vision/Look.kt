package app.caboose.vision

/** What the on-screen camera indicator says. Off shows nothing. */
enum class Indicator { Off, On, Sending }

/** A one-off message for the Live screen, produced by [Look.tick]. */
enum class LookNotice { FrameDropped, AutoOff, Unavailable }

/**
 * The state of Look in a Live session. Pure: the clock is passed in, and the frame bytes live outside, in
 * memory only, so nothing here can be written anywhere.
 */
data class LookState(
    val camera: Boolean = false,
    val everyTurn: Boolean = false,
    /** When a Look frame was taken and is waiting for the next turn; null when none waits. */
    val frameAt: Long? = null,
    /** From the capture for a turn until its request is sent. */
    val sending: Boolean = false,
    val lastActivityAt: Long = 0,
    val lastLookAt: Long = Long.MIN_VALUE / 2,
    /** Frames sent this session, for the receipt line. */
    val sent: Int = 0,
)

object Look {
    const val FRAME_TTL_MS = 60_000L
    const val AUTO_OFF_MS = 5 * 60_000L
    /** Taps closer together than this are one tap: a held button must not flood the camera. */
    const val MIN_GAP_MS = 800L

    fun cameraOn(now: Long) = LookState(camera = true, lastActivityAt = now)

    /** Every way the camera stops drops the frame and the Every turn choice with it: each session starts off. */
    fun cameraOff(s: LookState) = LookState(sent = s.sent)

    fun indicator(s: LookState) = when { !s.camera -> Indicator.Off; s.sending -> Indicator.Sending; else -> Indicator.On }

    /** Look is offered while the camera is on and no turn is sending. */
    fun canLook(s: LookState) = s.camera && !s.sending

    /** The state after a Look tap, or null when the tap must be ignored (camera off, sending, or too soon). */
    fun look(s: LookState, now: Long): LookState? =
        if (!canLook(s) || now - s.lastLookAt < MIN_GAP_MS) null else s.copy(frameAt = now, lastLookAt = now, lastActivityAt = now)

    /** A fresh frame is taken at the end of speech only when Every turn is on and nothing is already sending. */
    fun captureForTurn(s: LookState) = s.camera && s.everyTurn && !s.sending

    /** Whether a held Look frame may ride on a turn now. At most one frame per turn is ever sent. */
    fun heldFrameUsable(s: LookState, now: Long) = s.camera && s.frameAt != null && now - s.frameAt <= FRAME_TTL_MS

    fun beginSend(s: LookState, now: Long) = s.copy(sending = true, frameAt = null, lastActivityAt = now)
    fun endSend(s: LookState, sentOne: Boolean) = s.copy(sending = false, sent = s.sent + if (sentOne) 1 else 0)

    fun setEveryTurn(s: LookState, on: Boolean) = if (s.camera) s.copy(everyTurn = on) else s

    /** Expires a waiting frame after [FRAME_TTL_MS] and turns the camera off after [AUTO_OFF_MS] without a Look or a send. */
    fun tick(s: LookState, now: Long): Pair<LookState, LookNotice?> {
        if (!s.camera) return s to null
        if (!s.sending && now - s.lastActivityAt >= AUTO_OFF_MS) return cameraOff(s) to LookNotice.AutoOff
        if (s.frameAt != null && now - s.frameAt > FRAME_TTL_MS) return s.copy(frameAt = null) to LookNotice.FrameDropped
        return s to null
    }

    /** Said when the camera turned itself off. It names the frames that went out since the camera came on and never claims that none did. */
    fun autoOffLine(s: LookState) = "Camera off after ${AUTO_OFF_MS / 60_000} minutes without a look." +
        when (s.sent) { 0 -> ""; 1 -> " 1 picture was sent before that."; else -> " ${s.sent} pictures were sent before that." }

    /** The line under the frame chip, or null when no frame waits. */
    fun chip(s: LookState) = if (s.camera && s.frameAt != null) "Picture ready. It goes with your next words." else null

    /** The marker stored with the user turn instead of the image, so later requests stay small and the prefix stays stable. */
    const val MARKER = "[Looked at 1 frame]"

    /** A stored turn as a person reads it. [MARKER] itself is part of old chats and goes to the model, so it stays as it is. */
    fun shown(text: String) = if (text.endsWith(MARKER)) text.removeSuffix(MARKER) + "With a picture from the camera." else text

    fun stored(text: String, sentFrame: Boolean) = if (sentFrame) "$text\n$MARKER" else text
}

/** Size and quality limits for a frame that leaves the phone. */
object Frame {
    const val LONG_EDGE = 1024
    val QUALITIES = intArrayOf(80, 70, 60, 50)
    const val MAX_BYTES = 300_000

    /** The scaled size: long edge at most [LONG_EDGE], never enlarged, aspect kept, both sides at least 1. */
    fun target(w: Int, h: Int): Pair<Int, Int> {
        val long = maxOf(w, h)
        if (long <= LONG_EDGE || w <= 0 || h <= 0) return w to h
        val f = LONG_EDGE.toDouble() / long
        return maxOf(1, Math.round(w * f).toInt()) to maxOf(1, Math.round(h * f).toInt())
    }

    /** Smallest power-of-two decode sample that still leaves the long edge at [LONG_EDGE] or more. */
    fun sample(w: Int, h: Int): Int {
        var s = 1
        while (maxOf(w, h) / (s * 2) >= LONG_EDGE) s *= 2
        return s
    }

    /** Encodes at quality 80 and steps down only while the result is over [MAX_BYTES]; the last attempt wins. */
    fun encode(encoder: (Int) -> ByteArray): ByteArray {
        var out = ByteArray(0)
        for (q in QUALITIES) { out = encoder(q); if (out.size <= MAX_BYTES) return out }
        return out
    }
}
