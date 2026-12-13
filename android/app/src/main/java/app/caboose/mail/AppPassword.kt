package app.caboose.mail

/** Google's app password as somebody copies it: sixteen letters in groups of four. */
object AppPassword {
    private val shape = Regex("[a-z]{4}( ?[a-z]{4}){3}")
    /** The letters alone, or null when [text] is something else. */
    fun of(text: String): String? = text.map { if (it.isWhitespace()) ' ' else it }.joinToString("").trim().lowercase().takeIf(shape::matches)?.replace(" ", "")
}
