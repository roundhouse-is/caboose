package app.caboose.agent

/** Tools that get one level together. [name] is what a person reads. */
class ToolGroup(val name: String, vararg tools: String) { val tools = tools.toSet() }

/**
 * The built-in tools as a person sees them. Reading and acting are apart, so what asks by default is not in one group with what does not.
 * Nothing is stored for a group: its level is that of its tools, so a tool that comes later keeps its own default.
 */
object ToolGroups {
    val builtin = listOf(
        ToolGroup("Search and read the web", "web_search", "web_fetch", "open_url", app.caboose.weather.WeatherTool.NAME, app.caboose.skills.SetUpLink.NAME),
        ToolGroup("Use web pages", "browser_open", "browser_read", "browser_click", "browser_type"),
        ToolGroup("Read files and calculate", "document_read", "code_run"),
        ToolGroup("About me and past chats", "memory_save", "memory_search", "chats_search", app.caboose.notforme.NotForMeTool.NAME),
        ToolGroup("Look at this phone", "calendar_read", "contacts_read", "location_read", "trip_follow", "device_info"),
        ToolGroup("Do things on this phone", "calendar_add", "calendar_change", "reminder_add", "alarm_set", "timer_set", "message_draft", "maps_open"),
        ToolGroup("Cards, documents and parts", "ui_show", "document_write", "bill_read", "letter_read", "delegate", "messages_read", "messages_draft", "shop", app.caboose.watch.WatchTool.NAME),
        ToolGroup("About Caboose", SelfHelp.STATUS_NAME, SelfHelp.CHANGE_NAME),
        ToolGroup("Look at your computer", app.caboose.computer.ComputerTools.FILES, app.caboose.computer.ComputerTools.SITE),
        ToolGroup("Do things on your computer", app.caboose.computer.ComputerTools.JOB, app.caboose.computer.ComputerTools.SORT, app.caboose.computer.ComputerTools.ACT),
    )
    val mail = listOf(
        ToolGroup("Read mail", "email_search", "email_read", "email_verification_code", "folder"),
        ToolGroup("Draft, send and watch", "email_draft", "email_send", "email_watch"),
    )

    /** [defs] by group, empty groups left out. A tool that is in none is a group of its own. */
    fun of(groups: List<ToolGroup>, defs: List<ToolDef>): List<Pair<String, List<ToolDef>>> =
        groups.map { g -> g.name to defs.filter { it.name in g.tools } }.filter { it.second.isNotEmpty() } +
            defs.filter { d -> groups.none { d.name in it.tools } }.map { ToolNames.plain(it.label) to listOf(it) }
}
