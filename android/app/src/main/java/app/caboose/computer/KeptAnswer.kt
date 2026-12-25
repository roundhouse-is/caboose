package app.caboose.computer

/** Takes up an answer that the computer kept when its line broke off. The iPhone app has the same rule, held by `computer/works.json`. */
object KeptAnswer {
    sealed interface End {
        data object Whole : End
        data object BrokeOff : End
        /** The computer said why there is no more of it, see [Refusal.repeat]. */
        data class Refused(val refusal: Refusal?) : End
    }

    /** What one try brought. */
    data class Piece(val bytes: Long, val end: End)

    /**
     * [here] bytes have arrived. On a slow line each try brings only a piece, so it goes on as long as one brings something new. When one
     * brings nothing, [back] waits for the line, and is false when that takes too long: then one more try is the last. It hears
     * whether this is the first time since something came. [ask] gets the byte to begin at.
     */
    suspend fun takeUp(here: Long, back: (suspend (Boolean) -> Boolean)? = null, ask: suspend (Long) -> Piece): End {
        var from = here; var last = false; var first = true
        while (true) {
            val piece = ask(from)
            from += piece.bytes
            if (piece.end != End.BrokeOff || last) return piece.end
            if (piece.bytes <= 0) { last = !(back ?: return piece.end)(first); first = false } else first = true
        }
    }
}
