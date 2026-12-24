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

    /** [here] bytes have arrived. On a slow line each try brings only a piece, so it goes on as long as one brings something new. [ask] gets the byte to begin at. */
    suspend fun takeUp(here: Long, ask: suspend (Long) -> Piece): End {
        var from = here
        while (true) {
            val piece = ask(from)
            from += piece.bytes
            if (piece.end != End.BrokeOff || piece.bytes <= 0) return piece.end
        }
    }
}
