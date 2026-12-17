package app.caboose.turns

/** The words before a notice permission question, and when Android has one left to ask. */
object NoticeAsk {
    const val REMINDER = "Caboose shows a notice then."
    const val REMINDER_SYSTEM = "Caboose shows a notice then. Android asks once whether it may."
    const val RESEARCH = "Caboose tells you when the report is ready."
    const val MIC = "To dictate, Caboose needs the microphone."

    fun systemQuestion(sdk: Int, granted: Boolean, asked: Boolean): Boolean = sdk >= 33 && !granted && !asked
    fun ownLineFirst(granted: Boolean): Boolean = !granted
}
