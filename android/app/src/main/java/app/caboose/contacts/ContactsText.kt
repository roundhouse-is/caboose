package app.caboose.contacts

/** Contacts text as a person sees it: strips the trailing data-only reminder meant for the model. */
object ContactsText {
    fun shown(text: String): String = text.lines()
        .filterNot { it.trim() == ContactsRead.DATA }
        .joinToString("\n")
        .trim()
}
