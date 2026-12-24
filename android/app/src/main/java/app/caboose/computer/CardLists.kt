package app.caboose.computer

/** The list behind a card, as far as it is here. */
data class CardList(
    /** The card that these files belong to. A yes to them goes out with it, and never with that of a newer card. */
    val ok: ComputerId,
    val moves: List<ComputerMove>,
    /** Of all pages. */
    val count: Int,
    /** The computer gets it back as it came. Null when all is here. */
    val more: String?,
)

/** Reads the list behind a card, page by page. [showList] asks the computer, with the work and `after`. */
class CardLists(private val showList: suspend (ComputerId, String?) -> ComputerCallResult?) {
    /**
     * [shown] with its next page, or the first page. When the work has another card by now it begins anew, and [CardList.ok] is another one:
     * the person has to read it again. Null when there is no list, such as after the end of the work.
     */
    suspend fun next(work: ComputerId, card: ComputerOkCard, shown: CardList? = null): CardList? {
        if (shown != null && shown.more == null) return shown
        val said = showList(work, shown?.more)
        val page = (said as? ComputerCallResult.Moves)?.content
        if (shown != null && (page?.ok ?: shown.ok) != shown.ok || shown != null && (said as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.Changed) return next(work, card)
        // An older computer does not say whose list it is. A card from before the list can only be too old, and that is refused.
        return page?.let { CardList(it.ok ?: shown?.ok ?: card.ok, shown?.moves.orEmpty() + it.moves, it.count, it.more.takeIf { _ -> it.moves.isNotEmpty() }) }
    }
}
