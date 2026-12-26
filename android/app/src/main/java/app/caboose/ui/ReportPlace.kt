package app.caboose.ui

import app.caboose.folders.Folder
import app.caboose.shop.ShopPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** The page a report is about. Only a name from this list can go along, so the title of a folder or a chat never does. The list of both phones is in `reports.json`. */
enum class ReportPlace(val id: String, val label: String) {
    CHATS("chats", "Chats"), CHAT("chat", "A chat"), LIVE("live", "Live"), TURN("turn", "Your turn"), FILES("files", "Files"), ABOUT_ME("aboutMe", "About me"),
    FOLDERS("folders", "Folders"), NEW_FOLDER("newFolder", "New folder"), FOLDER("folder", "A folder"), TRIP("trip", "A trip"), BILLS("bills", "Your bills"), BILL("bill", "A bill"),
    HEALTH("health", "Your health"), PEOPLE("people", "Your people"), SHOPPING("shopping", "Your shopping"), ORDER("order", "An order"), MAIL("mail", "A mail or a paper"),
    SERVER("server", "Server"), COMPUTER("computer", "Your computer"), CONNECTIONS("connections", "Connections"), MAY_DO("mayDo", "What Caboose may do"), LOCK("lock", "Lock"),
    INSTRUCTIONS("instructions", "Your instructions"), VOICE("voice", "Voice"), LOOK("look", "Look"), BACKUP("backup", "Backup"), SKILLS("skills", "Skills"), SUGGESTIONS("suggestions", "Suggestions"),
    BROWSER("browser", "Browser"), BANK("bank", "Bank app"), SCANNING("scanning", "Scanning"), PYTHON("python", "Run code"), NEWS("news", "What's new"), ABOUT("about", "About");

    companion object {
        fun ofFolder(kind: String, shop: String): ReportPlace = when {
            shop == ShopPage.SHOPPING -> SHOPPING
            shop == ShopPage.ORDER -> ORDER
            kind == Folder.TRIP -> TRIP
            kind == Folder.BILLS -> BILLS
            kind == Folder.HEALTH -> HEALTH
            kind == Folder.PEOPLE -> PEOPLE
            else -> FOLDER
        }

        /** The page of Settings with this title. Null for one that is not in the list. */
        fun titled(title: String): ReportPlace? = entries.firstOrNull { it.label == title }

        /** A folder page says itself what it is, see [FolderPage]. */
        fun ofRoute(route: String): ReportPlace? = when (route) {
            ChatNav.CHATS -> CHATS
            ChatNav.CHAT -> CHAT
            ChatNav.NEW_FOLDER -> NEW_FOLDER
            SERVER_ROUTE -> SERVER
            "live" -> LIVE
            "timetable" -> TURN
            "files" -> FILES
            "memory" -> ABOUT_ME
            "folders" -> FOLDERS
            "skills" -> SKILLS
            else -> null
        }
    }
}

/** The pages the person was on last, the newest first. They are not saved, and only a report reads them. */
object LastPages {
    private const val MOST = 5
    private val _list = MutableStateFlow(emptyList<ReportPlace>())
    val list: StateFlow<List<ReportPlace>> = _list

    fun visited(list: List<ReportPlace>, now: ReportPlace) = (listOf(now) + (list - now)).take(MOST)
    fun at(p: ReportPlace) = _list.update { visited(it, p) }
}
