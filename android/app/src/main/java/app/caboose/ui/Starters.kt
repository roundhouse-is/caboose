package app.caboose.ui

/** The suggestions in an empty chat: at most three, each only when its tool can work. */
object Starters {
    const val NEWS = "What is in the news today?"
    const val REMINDER = "Remind me to call the dentist at 9"
    const val PLAN = "Plan a dinner for four on Saturday"
    const val CALENDAR = "What is on my calendar today?"
    const val DRAW = "Draw a small red train at dusk"

    data class Item(val text: String, val mode: String = "Text")
    data class State(
        val listLoaded: Boolean,
        val fromBackup: Boolean = false,
        val temporary: Boolean = false,
        val webSearch: Boolean = false,
        val reminders: Boolean = false,
        val calendar: Boolean = false,
        val images: Boolean = false,
    )

    fun list(s: State): List<Item> {
        if (!s.listLoaded || s.fromBackup) return emptyList()
        val plan = if (s.calendar) Item(CALENDAR) else Item(PLAN)
        val all = listOfNotNull(
            Item(NEWS).takeIf { s.webSearch },
            Item(REMINDER).takeIf { s.reminders && !s.temporary },
            plan,
            Item(DRAW, "Image").takeIf { s.images },
        )
        return all.take(3)
    }
}
