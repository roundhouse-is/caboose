package app.caboose.folders

import app.caboose.shop.ShopPage

/** A thing that **Add** at the top of a folder page puts in, with the words of its row. See "One Add" in docs/design/dossiers.md. */
enum class FolderAdd(val label: String, val note: String) {
    MAIL("Mail", "One or several from your mailbox"),
    CAMERA("Camera", "A paper, page after page"),
    PHOTOS("Photos", "Pages or pictures you have"),
    FILE("File", "A PDF, a picture or a pass, up to ${FolderPapers.MAX_MB} MB"),
    FILES("Several files", "PDFs or pictures at once"),
    STATEMENT("Bank statement", "Read once to mark bills paid, not kept"),
    MEDICINE("Medicine", "From a letter, a photo or by hand"),
    DOCTOR("Doctor", "A practice or a clinic you go to"),
    PERSON("Person", "Who else is part of your care"),
    RECEIPT("Receipt or invoice", "A photo or a PDF"),
    WATCH("Watch", "A product or a kind of thing to follow the price of"),
    IDEA("Gift idea", "Who it is for, and what"),
    EVENT("Event", "A day, and a time if you know it"),
    PLACE("Place", "A name and an address"),
    EXPENSE("Expense", "Type it or photograph the receipt"),
    NOTE("Note", "In your own words"),
    DATE("Date", "Once, or every year"),
    CONTACTS("From your contacts", "Caboose sees only whom you pick"),
    BIRTHDAYS("Birthdays from your calendar", "You choose which come in"),
    NEXT("For next time", "Something to ask or to tell"),
    OWE("Open between you", "A promise, or something lent"),
    CLOSE("Someone close", "Partner, child, parent, pet"),
    ALLERGY("Allergy", "Cannot eat, or allergic to"),
    LIKE("What they like", "Or what they do not"),
    PACK("Packing list", Packing.ASK);

    companion object {
        private val papers = listOf(CAMERA, PHOTOS, FILE)
        private val typed = listOf(EVENT, PLACE, EXPENSE, NOTE)

        /**
         * The rows of the sheet in two groups: what is read, and what fits the folder. Empty where nothing can be added: a folder that is
         * closed, deleted or [locked], and the page of an order. [page] is the role of a page of Your shopping, or [People.PERSON] on the page of a person. [mail] says that a mailbox can be searched, and [pack] that a trip has no packing list on its page. The cases are in `folder-add.json`.
         */
        fun rows(kind: String, page: String?, state: String, locked: Boolean, mail: Boolean, pack: Boolean = false): List<List<FolderAdd>> {
            val mails = if (mail) listOf(MAIL) else emptyList()
            return when {
                state != Folder.KEPT || locked || page == ShopPage.ORDER -> emptyList()
                page == ShopPage.SHOPPING -> listOf(mails + listOf(RECEIPT, WATCH, IDEA))
                page == People.PERSON -> listOf(listOf(NEXT, OWE, CLOSE, DATE, ALLERGY, LIKE))
                kind == Folder.PEOPLE -> listOf(listOf(PERSON, CONTACTS, BIRTHDAYS), listOf(DATE, NOTE))
                else -> listOf(
                    mails + papers + (if (kind == Folder.HEALTH) listOf(FILES) else emptyList()),
                    when (kind) { Folder.HEALTH -> listOf(MEDICINE, DOCTOR, PERSON); Folder.BILLS -> listOf(STATEMENT); Folder.TRIP -> if (pack) listOf(PACK) else emptyList(); else -> emptyList() } + typed,
                )
            }
        }
    }
}
