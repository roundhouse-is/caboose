package app.caboose.ui

/** Which navigation chrome a screen shows. Pure so the rules can be tested without a device. */
object Chrome {
    private val topLevel = setOf(ChatNav.CHATS, "live", "timetable")

    /** The tab bar stays on the three top-level tabs only. Inside a chat and on pushed pages it is hidden. */
    fun tabsVisible(route: String, big: Boolean): Boolean = route in topLevel
}
