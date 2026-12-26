package app.caboose.agent

/**
 * Ids of folders and mails are for the model, which needs them to call a tool and at times writes them into what it says. On the screen
 * a folder is its name and a mail is its subject. The same rules are in the iPhone app, fed by `id_words.json`.
 */
object IdWords {
    private const val MAIL = "\\d{1,6}-[ias]\\d{1,18}"
    private const val FOLDER = "f\\d{1,9}"
    private val shape = Regex("\\b(?:$MAIL|$FOLDER)\\b")
    /** "(f17)", "(id f17)" and "(mail 1-i12345)" after a name that is already there. */
    private val aside = Regex("\\s*\\(\\s*(?:(?:mail|message|email|folder)\\s+)?(?:id\\s*:?\\s*)?($MAIL|$FOLDER)\\s*\\)", RegexOption.IGNORE_CASE)
    /** A mail by its id, with the words that name it as one. */
    private val mail = Regex("\\b(?:(?:the\\s+)?(?:mail|message|e-?mail)\\s+)?(?:id\\s+)?($MAIL)\\b", RegexOption.IGNORE_CASE)
    private val folder = Regex("\\b(?:id\\s+)?($FOLDER)\\b", RegexOption.IGNORE_CASE)
    private val fence = Regex("<email_data id=\"([^\"]+)\"[^>]*>[\\s\\S]*?\\nsubject: ([^\\n]*)")

    /** Whether [text] may hold an id, so that names are looked up only then. */
    fun any(text: String) = shape.containsMatchIn(text)

    /** The subjects of the mails in tool results, by their ids. */
    fun subjects(results: List<String>): Map<String, String> = results.flatMap { r -> fence.findAll(r).map { it.groupValues[1] to it.groupValues[2].trim() } }.filter { it.second.isNotBlank() }.toMap()

    /**
     * [text] with ids in words. [names] gives a folder's name for "f17" and a mail's subject for "1-i12345". A folder id with no name is
     * left alone, as it may be anything; a mail id has a shape that nothing else has, so one with no subject is "the mail". In [values] a bare
     * mail id is its subject alone.
     */
    fun plain(text: String, names: Map<String, String>, values: Boolean = false): String {
        if (!any(text)) return text
        fun known(id: String) = id.lowercase().startsWith("f").not() || names.containsKey(id.lowercase())
        var t = aside.replace(text) { m -> if (known(m.groupValues[1])) "" else m.value }
        t = mail.replace(t) { m ->
            // In the values of a step, "mail: 1-i12345" reads as "mail: \"Your ticket\"".
            val bare = values && m.value == m.groupValues[1]
            val words = names[m.groupValues[1].lowercase()]?.let { if (bare) "\"$it\"" else "the mail \"$it\"" } ?: if (bare) "a mail" else "the mail"
            if (m.value.first().isUpperCase()) words.replaceFirstChar { it.uppercase() } else words
        }
        return folder.replace(t) { m -> names[m.groupValues[1].lowercase()] ?: m.value }
    }
}
