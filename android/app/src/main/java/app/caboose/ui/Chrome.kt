package app.caboose.ui

/** Which navigation chrome a screen shows. Pure so the rules can be tested without a device. */
object Chrome {
    private val topLevel = setOf(ChatNav.CHATS, "library", "live", "timetable", "tools")

    /** At the largest text the bar steps aside inside a chat and on pushed pages, leaving the screen to the words. */
    fun tabsVisible(route: String, big: Boolean): Boolean = !big || route in topLevel
}
