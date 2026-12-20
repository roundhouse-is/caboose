package app.caboose.bills

/**
 * A bill read in a chat and Your bills, see docs/design/bills-folder.md, slice 2: once the folder is there, a bill to pay goes into it by itself
 * and its card says so, with a way back; before, the card offers to start it. A temporary chat keeps nothing. Pure.
 */
object BillsKeep {
    /** What the card says about Your bills. */
    @Suppress("EnumEntryName")
    enum class Line { none, kept, start }

    /** True when the bill of [n] goes into Your bills by itself now. [yours]: the folder is there. */
    fun keeps(n: BillNote, temporary: Boolean, yours: Boolean): Boolean = yours && open(n, temporary) && n.keptIn == 0L

    fun line(n: BillNote, temporary: Boolean, yours: Boolean): Line = when {
        temporary || n.bill.kind != Bill.PAY -> Line.none
        n.keptIn != 0L && !n.keepDone -> Line.kept
        !yours && open(n, false) && n.keptIn == 0L -> Line.start
        else -> Line.none
    }

    /** The card after Undo or Not a bill: its paper is out of the folder, and it does not go in again by itself. */
    fun out(n: BillNote): BillNote = n.copy(keptIn = 0, keptPaper = 0, keepDone = true)

    private fun open(n: BillNote, temporary: Boolean) = !temporary && !n.keepDone && n.bill.kind == Bill.PAY
}
