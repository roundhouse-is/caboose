package app.caboose.letters

import app.caboose.folders.FolderCheck
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** One thing that a letter says, with the sentence it stands in. */
@Serializable
data class LetterItem(
    /** [DO], [MAY], [APPOINTMENT], [MONEY], [CONTACT] or [DAY]. */
    val kind: String,
    val words: String = "",
    /** A day as 2027-01-09 or 2027-01-09T10:30, an amount as 84.30 EUR, or the number or address itself. */
    val value: String = "",
    val quote: String = "",
    /** pay, answer, send, visit or other for a step, asked, refund or other for money, phone, mail, link or account for a contact. */
    val label: String = "",
    val place: String = "",
    /** What stands in place of a day, such as "1 month", and what it runs from: letter, receipt or other. */
    val period: String = "", val from: String = "",
    /** The app counted [value] from [period]. */
    val counted: Boolean = false,
    /** [COMPARE] when it does not agree with the words that were read on the phone, [MISSING] when its sentence is not among them, [NEW] for a contact that the sender did not have before. */
    val doubt: String = "",
    /** The person looked at it and said that it is right. */
    val confirmed: Boolean = false,
    /** The contact of this kind that the sender had before. */
    val before: String = "",
    /** The day on which the person was done with it. */
    val doneOn: String? = null,
    /** The amounts a sentence prints when it is not sure, each with its currency. */
    val choices: List<String> = emptyList(),
) {
    val sure get() = doubt.isEmpty() || confirmed
    /** Something with an end: to do, free to do, or a place to be. */
    val step get() = kind == DO || kind == MAY || kind == APPOINTMENT
    val open get() = step && doneOn == null
    val day: LocalDate? get() = if (step || kind == DAY) FolderCheck.date(value) else null

    companion object {
        /** Something the reader has to do. */ const val DO = "do"
        /** Something the reader may do until a day, such as object. */ const val MAY = "may"
        const val APPOINTMENT = "appointment"; const val MONEY = "money"; const val CONTACT = "contact"
        /** A day that stands on the letter and that the model did not speak of. */ const val DAY = "day"
        const val COMPARE = "compare"; const val MISSING = "missing"; const val NEW = "new"
    }
}

/** What a letter says, after the checks. */
@Serializable
data class Letter(
    val sender: String = "",
    /** The date on the letter. Blank when none was found for sure. */
    val date: String = "",
    /** As DE or GB. Blank when nothing says it. */
    val country: String = "", val countryBy: String = "",
    /** One sentence of the model on what the letter is about. */
    val says: String = "",
    val items: List<LetterItem> = emptyList(),
    /** A part of it speaks to assistants and was left out. */
    val talks: Boolean = false,
    /** Only its start was read. */
    val cut: Boolean = false,
) {
    private fun of(kind: String) = items.filter { it.kind == kind }
    val todo get() = of(LetterItem.DO)
    val asked get() = of(LetterItem.MONEY).filter { it.label == "asked" }
    /** The one sum that is asked for and sure, also when the letter names it twice. Null for two sums. */
    val confirmed: String? get() = asked.takeIf { l -> l.all { it.sure && it.value.isNotBlank() } }?.map { it.value }?.distinct()?.singleOrNull()
    val contacts get() = of(LetterItem.CONTACT)
    /** It wants something of the reader, also when that is in doubt. */
    val wants get() = todo.isNotEmpty() || of(LetterItem.APPOINTMENT).isNotEmpty() || asked.isNotEmpty()

    /**
     * The steps that are open, in the order of the card: what is due first, also when it is a right. What has no sure day comes after that, and
     * what is over comes last.
     */
    fun steps(today: LocalDate): List<LetterItem> = items.filter { it.open }.sortedWith(compareBy<LetterItem>({ i -> i.day?.takeIf { i.sure }?.let { if (it < today) 2 else 0 } ?: 1 }, { it.day ?: LocalDate.MAX }, { order.indexOf(it.kind) }))
    /** What stands on top of the card. A letter that wants nothing says so there, and what the person may do follows. */
    fun main(today: LocalDate): LetterItem? = if (wants) steps(today).firstOrNull() else null
    fun rest(today: LocalDate): List<LetterItem> = steps(today).drop(if (wants) 1 else 0)
    val done: List<LetterItem> get() = items.filter { it.step && it.doneOn != null }
    /** The money is asked for or an open step says to pay, and nothing says that it was paid. */
    val owes get() = todo.filter { it.label == "pay" }.let { p -> (asked.isNotEmpty() && (p.isEmpty() || p.any { it.open })) || p.any { it.open } }
    /** The days that can go into a calendar. */
    val days: List<LetterItem> get() = items.filter { it.open && it.sure && it.day != null }

    /** Money is all it wants, so the card of a bill says more. */
    val onlyPay get() = (asked.isNotEmpty() || todo.any { it.label == "pay" && it.open }) && todo.all { it.label == "pay" } && of(LetterItem.APPOINTMENT).isEmpty() && of(LetterItem.MAY).isEmpty()

    /** Pay it: money is owed and the bill can pay it, from an open pay step or a sure asked sum with no pay step. */
    fun canPay(notePays: Boolean): Boolean {
        val pay = todo.filter { it.label == "pay" }
        val openPay = pay.any { it.open && it.doubt != LetterItem.MISSING }
        val askedOnly = pay.isEmpty() && asked.any { it.sure && it.value.isNotEmpty() }
        return notePays && owes && (openPay || askedOnly)
    }

    /** [item] with other contents. */
    fun with(item: LetterItem, to: LetterItem) = copy(items = items.map { if (it === item || it == item) to else it })

    companion object {
        const val PAPER = "paper"; const val PHONE = "phone"; const val PERSON = "person"
        /** Of two things on one day. */
        private val order = listOf(LetterItem.DO, LetterItem.APPOINTMENT, LetterItem.MAY)
    }
}
