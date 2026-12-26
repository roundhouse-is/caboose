package app.caboose.ui

import app.caboose.computer.ComputerPageWords

data class SettingsEntry(val id: String, val title: String, val value: String = "", val amber: Boolean = false)

data class SettingsResult(val top: List<SettingsEntry>, val more: List<SettingsEntry>, val moreValue: String, val moreAmber: Boolean)

/** What the rows of Settings show, from the caps of the server and the state of the phone. The same rule on both phones. */
data class SettingsInput(
    val platform: String = "android",
    val hasServer: Boolean = false,
    val server: String = "Not set up",
    val connectionsNeed: Int = 0,
    val tools: Boolean = true,
    val autoMode: Boolean = false,
    val instructionsSet: Boolean = false,
    val voice: Boolean = false,
    val voiceLine: String = "Heart",
    val look: String = "System",
    val backup: String = "Not backed up",
    val healthFolder: Boolean = false,
    val lockState: String = "On",
    val skills: Boolean = true,
    val suggestions: Boolean = true,
    val browser: Boolean = true,
    val bank: Boolean = true,
    val replyHelp: Boolean = false,
    val calls: Boolean = false,
    val callsNeed: Boolean = false,
    val screenControl: Boolean = false,
    val python: Boolean = true,
    val about: Boolean = true,
    /** The version of the app, empty when it cannot say what is new in it. */
    val version: String = "",
    /** The value of "Your computer". Null where this app does not have it, see [app.caboose.computer.ComputerSwitch]. */
    val computer: String? = null,
    val computerAmber: Boolean = false,
)

object SettingsRows {
    private fun connectionValue(n: Int) = when { n <= 0 -> "All on"; n == 1 -> "1 needs you"; else -> "$n need you" }
    private fun needValue(n: Int) = when { n <= 0 -> ""; n == 1 -> "1 needs you"; else -> "$n need you" }

    fun result(i: SettingsInput): SettingsResult {
        val android = i.platform != "iphone"
        val more = buildList {
            if (i.skills) add(SettingsEntry("skills", "Skills"))
            if (i.suggestions) add(SettingsEntry("suggestions", "Suggestions"))
            add(SettingsEntry("shopping", "Your shopping"))
            if (i.browser) add(SettingsEntry("browser", "Browser"))
            if (android && i.bank) add(SettingsEntry("bank", "Bank app"))
            if (android && i.replyHelp) add(SettingsEntry("replyHelp", "Reply help"))
            if (android && i.calls) add(SettingsEntry("calls", "Calls", if (i.callsNeed) "Needs you" else ""))
            if (android && i.screenControl) add(SettingsEntry("screenControl", "Control this screen"))
            if (android && i.python) add(SettingsEntry("python", "Run code"))
            if (!i.healthFolder) add(SettingsEntry("lock", "Lock", i.lockState))
            if (i.version.isNotEmpty()) add(SettingsEntry("whats-new", "What's new", i.version))
            if (i.about) add(SettingsEntry("about", "About"))
        }
        val moreNeeds = if (android && i.calls && i.callsNeed) 1 else 0
        val moreValue = if (moreNeeds > 0) needValue(moreNeeds) else when (more.size) {
            0 -> ""
            1 -> more[0].title
            2 -> "${more[0].title} and ${more[1].title}"
            else -> "${more[0].title}, ${more[1].title} and ${more.size - 2}\u00A0more"
        }
        val top = buildList {
            add(SettingsEntry("server", "Server", if (i.hasServer) i.server else "Not set up"))
            i.computer?.let { add(SettingsEntry("computer", ComputerPageWords.TITLE, it, amber = i.computerAmber)) }
            add(SettingsEntry("connections", "Connections", connectionValue(i.connectionsNeed), amber = i.connectionsNeed > 0))
            if (i.tools) add(SettingsEntry("may-do", "What Caboose may do", if (i.autoMode) "Auto mode on" else "Asks first", amber = i.autoMode))
            if (i.healthFolder) add(SettingsEntry("lock", "Lock", i.lockState))
            add(SettingsEntry("instructions", "Your instructions", if (i.instructionsSet) "Set" else "None"))
            if (i.voice) add(SettingsEntry("voice", "Voice", i.voiceLine))
            add(SettingsEntry("look", "Look", i.look))
            add(SettingsEntry("backup", "Backup", i.backup, amber = i.backup == "Not backed up"))
            add(SettingsEntry("more", "More", moreValue, amber = moreNeeds > 0))
            add(SettingsEntry("report", Report.ROW))
        }
        return SettingsResult(top, more, moreValue, moreNeeds > 0)
    }
}
