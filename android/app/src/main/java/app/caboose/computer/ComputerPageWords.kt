package app.caboose.computer

import java.time.ZoneId
import java.util.Locale

/** The words on the pages of "Your computer". The iPhone app says the same, held by `computer/pages.json`. */
object ComputerPageWords {
    const val TITLE = "Your computer"
    const val ALL = "Your computers"
    const val CONNECT = "Connect a computer"
    const val HOLD = "Hold this phone to the square on your computer"
    const val HOLD_HOW = "Open Caboose on the computer. It shows the square."
    const val HOLD_CAMERA = "Caboose looks through the camera only on this page."
    const val OTHER_CODE = "That is another code. Look for the square that Caboose shows on the computer."
    const val CAMERA_ASK = "The square is read with the camera. There is no other way to connect."
    const val CAMERA_ALLOW = "Allow the camera"
    const val CAMERA_OFF = "Caboose may not use the camera. Without it this phone cannot connect to a computer."
    const val CAMERA_BROKEN = "The camera does not open. Another app may be using it."
    const val ASKING = "Asking the computer"
    const val COMPARE = "Compare with the words on the computer"
    const val COMPARE_HOW = "Are they the same? Then say yes on the computer. If not, say no on the computer."
    /** The value in Settings before there is a computer. */
    const val NEEDS = "Needs Caboose on your computer"
    /** The value when this phone or the computer has to be updated first. Its page says which. */
    const val NEEDS_UPDATE = "Needs an update"
    const val NEEDS_HOW = "For this, Caboose has to be on your computer too."
    const val LATER = "Later"
    const val FINISHED = "Done"
    const val REMOVE_OLD = "Remove the old one"
    const val KEEP_BOTH = "Keep both"
    const val FAILED = "That did not work."
    const val DISCONNECTING = "Disconnecting"
    const val LOST = "The connection to a computer was damaged on this phone and is gone. Connect it again."
    const val UNREAD = "Your computers cannot be read right now."
    const val UNREAD_HOW = "Nothing is lost. Close Caboose and open it again."
    const val READY = "Ready"
    const val OPEN_SETTINGS = "Open settings"
    const val STOP = "Stop"
    const val DONE = "Continue"
    const val CONNECTED = "Connected"
    const val NOT_CONNECTED = "Not connected"
    const val SCAN_NEW = "Scan a new code"
    const val FOLDERS = "Folders"
    const val ADD_COMPUTER = "Add another computer"
    const val DISCONNECT = "Disconnect"
    const val STAY = "Stay"
    const val DELETE_NOW = "Delete now"
    const val CONNECT_AGAIN = "Connect again"
    const val CLOSE = "Close"
    const val TRY_AGAIN = "Try again"
    const val OWN = "Caboose's folder"
    const val ASKS = "Before Caboose changes anything in one of your folders, it asks. In its own it does not."
    const val ADD_THERE = "Add folders at the computer."
    /** The page of a phone in the app there has a button with these words. */
    const val ADD_THERE_HOW = "Open Caboose there, then this phone, then Folders or Add a folder."
    // The labels of the app there, word for word.
    const val ALL_FILES = "All my files"
    private const val SWITCH = "switch on $ALL_FILES under More of this computer"
    /** Behind [ADD_THERE_HOW], which is the smaller step. */
    const val ALL_FILES_THERE = "Or $SWITCH. Then this phone can open any file there."
    const val ALL_FILES_HOW = "Find any file and open it here"
    const val ALL_FILES_SEEN = "Only you see what is found. The AI of Caboose does not."
    const val SEARCH = "Search"
    const val NO_FOLDERS = "No folders yet"
    const val NO_FOLDERS_HOW = "Caboose sees nothing of the computer but the folders that you add there."
    const val STOP_SHOWING = "Stop showing this folder"
    const val STOP_SHOWING_HOW = "Caboose does not see it any more. The files stay where they are. To show it again, choose it at the computer."
    const val STOP_IT = "Stop showing"
    const val KEEP = "Keep"
    const val FIND = "Find a file"
    const val MORE = "Show more"
    const val EMPTY = "Nothing in here"
    const val NOTHING_FOUND = "No file with that name"
    /** From this many files on a folder can be searched. */
    const val FIND_FROM = 200

    const val KEEP_OPEN = "Keep Caboose open until the file is here."
    const val MOBILE_YES = "Use mobile data"
    const val NOT_NOW = "Not now"
    const val EMPTY_FILE = "This file is empty."
    const val NO_VIEW = "Caboose cannot show this kind of file."
    const val TEXT_CUT = "This is only the beginning. Keep or share the file to have all of it."
    const val KEEPING = "Keeping it"
    const val KEPT = "Kept in Files."
    const val NOT_KEPT = "It could not be kept."
    const val SHARE = "Share"
    const val ASK_ABOUT = "Ask about it"

    data class Line(val title: String, val rest: String = "")

    /** Why there may be more than what was found. */
    fun notAll(why: ComputerNotAll) = when (why) {
        ComputerNotAll.Time -> "There may be more. Search again to look further."
        ComputerNotAll.Place -> "Not everything could be searched."
        ComputerNotAll.TooMany -> "These are the newest. More words find fewer."
    }
    fun searching(name: String) = "Searching $name"
    /** Where a found file lies, and its size. */
    fun detail(f: ComputerFoundFile) = (f.place + size(f.bytes)).joinToString(" / ")
    /** What the phone asks for with face, finger or PIN. */
    fun confirm(f: ComputerFoundFile, name: String) = Line("Open ${ComputerFileRules.name(f.name)}",
        "It comes from ${if (f.place.isEmpty()) "" else f.place.joinToString(" / ") { ComputerText.clean(it, ComputerText.NAME) } + " on "}$name to this phone. After this, files open for 5 minutes without asking.")
    val noLock = Line("This phone needs a screen lock for this.", "Files are opened with your face, finger or PIN. Set that up in the settings of the phone.")

    fun fetching(name: String) = "Fetching it from $name"
    /** Where a kept file came from. */
    fun from(name: String) = "From $name"
    fun far(done: Long, total: Long) = "${size(done)} of ${size(total)}"
    fun mobile(bytes: Long) = Line("You are on mobile data.", "Fetching this takes ${size(bytes)}.")

    fun noSpaceHere(bytes: Long) = Line("This phone has no space for this.", "The file has ${size(bytes)}. Make room and try again.")

    /** Why a file is not here. */
    fun not(why: ComputerFetch.Why, given: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Line = when (why) {
        ComputerFetch.Why.There(ComputerDesk.Said.TooLarge) -> Line("$given does not send a file this large.", "The limit is on the computer, not on this phone.")
        is ComputerFetch.Why.There -> said(why.said, given, now, zone) ?: Line(FAILED)
        is ComputerFetch.Why.BrokeOff -> Line("The connection broke off.", "${far(why.done, why.total)} is here. It goes on from there.")
        is ComputerFetch.Why.NoSpaceHere -> noSpaceHere(why.bytes)
        ComputerFetch.Why.Damaged -> Line("The file arrived damaged.", "Nothing of it was kept. Try again.")
        ComputerFetch.Why.NotWritten -> Line("This phone could not store the file.", "Try again.")
    }

    fun waiting(name: String) = "Waiting for the yes at $name"
    fun replaces(known: String) = "You have $known here already. It stays one computer."
    /** After connecting again brought another computer than the one of before. */
    fun old(name: String) = Line("Remove the old one?", "$name is still on this phone from before. If it is a computer that you still use, keep both.")
    fun connected(name: String) = "This phone is connected to $name."
    fun also(names: List<String>) = when (names.size) { 0 -> ""; 1 -> "${names[0]} is connected there too."; else -> "${names.dropLast(1).joinToString(", ")} and ${names.last()} are connected there too." }
    fun asking(name: String) = "Asking $name"

    /** The phone calls only addresses at home and those of a tunnel. Away from there nobody was removed. */
    private const val WAY = "If you use a tunnel such as Tailscale, turn it on at both."
    private const val AWAY = "It may be asleep or off. Is this phone in the same Wi-Fi? $WAY"
    /** For [ComputerNotVerified]. The line cannot tell one cause from the other, so both are said. */
    private const val TIME = "A clock may be wrong, or another computer answered. Check that the time is right on both."
    fun notChecked(given: String) = Line("$given could not be checked.", "$TIME This phone keeps trying.")

    fun not(why: NotConnected): Line = when (why) {
        NotConnected.UsedByAnother -> Line("This code no longer works.", "It was used, or its time ran out. Show a new one at the computer. If a phone is connected there that you do not know, take it out.")
        NotConnected.CodeOver -> Line("This code no longer works.", "The computer shows a new one.")
        NotConnected.NoSuchComputer -> Line("The computer cannot be reached.", "Is it on, and is this phone in the same Wi-Fi? $WAY")
        NotConnected.NotChecked -> Line("The computer could not be checked.", TIME)
        NotConnected.SaidNo -> Line("Somebody at the computer said no.", "Nothing was connected.")
        NotConnected.NotLetIn -> Line("The computer did not let this phone in.", "Nothing was connected.")
        NotConnected.TooManyTries -> Line("Too many tries.", "Ask for a new code at the computer.")
        NotConnected.UpdatePhone -> Line("Update Caboose on this phone first.", "The computer has a newer one.")
        NotConnected.UpdateComputer -> Line("Update Caboose on the computer first.", "This phone has a newer one.")
        NotConnected.Lost -> Line("The computer stopped answering.", "Nothing was connected. If the computer asks about a phone, say no.")
        NotConnected.BrokeOff -> Line("The connection broke off.", "Look at the computer. If it asks about a phone, say no.")
        NotConnected.NotKept -> Line("This phone could not store the connection.", "Nothing was connected. Is there room on this phone?")
        NotConnected.Other -> Line("Something went wrong.", "Nothing was connected. Try again.")
    }

    /**
     * For a question of the computer that waits for this phone, which this version cannot answer. An older computer asks the phone about each new
     * folder. Now what is chosen there counts, and nothing on this phone says yes in the name of the person.
     */
    fun question(about: ComputerAskAbout, given: String) = when (about) {
        is ComputerAskAbout.AddFolder -> Line("$given waits for a yes to a new folder.", "This version of Caboose does not ask about that any more. Update Caboose on the computer, then add the folder there again.")
        is ComputerAskAbout.UseService -> Line("$given asks something that this version does not know.", "Update Caboose, or answer at the computer.")
    }

    /** Null when all is well. Nothing here is about the AI of the computer. */
    fun top(standing: Standing, given: String, last: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Line? {
        val asOf = if (last > 0) "This is how it was at ${ComputerWords.clock(last, now, zone)}." else ""
        return when (standing) {
            Standing.NoNetwork -> Line("This phone is offline.", asOf)
            is Standing.Away -> Line("$given cannot be reached.", "$AWAY $asOf".trim())
            is Standing.Off -> Line("Caboose is switched off on $given.", "Somebody there closed it. $asOf".trim())
            is Standing.Paused -> Line(standing.until?.let { "$given is paused until ${ComputerWords.clock(it, now, zone)}." } ?: "$given is paused.")
            Standing.Waiting -> Line("$given has not let this phone in yet.", "Somebody there has to say yes.")
            Standing.ConnectAgain -> Line("This phone has lost its key for $given.", "Connect it again.")
            Standing.KeyShut -> Line("The key for $given does not open right now.", "Try again in a moment.")
            else -> null
        }
    }

    /** For a computer that does not know this phone any more. Null for every other. */
    fun gone(standing: Standing, given: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Line? = when (standing) {
        is Standing.Removed -> Line("This phone was removed at $given. Your chats are all here.", standing.until?.let { "Somebody there can put it back until ${ComputerWords.day(it, zone)}. It is connected again by itself then." } ?: "Connect it again.")
        Standing.VisitOver -> Line("$given no longer answers this phone. Your chats are all here.")
        is Standing.Off -> if (standing.uninstalled) Line("Caboose was removed from $given. Your chats are all here.") else null
        else -> null
    }

    fun files(n: Int) = when (n) { 0 -> "Empty"; 1 -> "1 file"; else -> "${"%,d".format(Locale.ENGLISH, n)} files" }
    fun own(things: Int) = "What Caboose made for you. " + when (things) { 0 -> "Nothing yet"; 1 -> "1 thing"; else -> "${"%,d".format(Locale.ENGLISH, things)} things" }
    fun notThere(since: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()) = since?.let { "Not there since ${ComputerWords.clock(it, now, zone)}" } ?: "Not there now"
    /** The number of files of one that is not there is not known, so it is not shown. */
    fun detail(f: SharedFolder, now: Long, zone: ZoneId = ZoneId.systemDefault()) = f.away?.let { notThere(it.since, now, zone) } ?: files(f.files)

    /** The row that leads to the folders. */
    fun foldersRow(own: Boolean, folders: Int) = when {
        !own -> if (folders == 0) "None yet" else "$folders"
        folders == 0 -> OWN
        else -> "$OWN and $folders more"
    }

    fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(Locale.ENGLISH, bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%.1f MB".format(Locale.ENGLISH, bytes / (1L shl 20).toDouble())
        else -> "${(bytes + 1023) / 1024} KB"
    }

    /** Null when there is nothing to say. */
    fun said(said: ComputerDesk.Said, given: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Line? = when (said) {
        ComputerDesk.Said.Done, is ComputerDesk.Said.Page, is ComputerDesk.Said.Ready, is ComputerDesk.Said.Found -> null
        ComputerDesk.Said.NotSwitchedOn -> Line("$ALL_FILES is not switched on for this phone.", "Add the folder at $given with Add a folder, or $SWITCH.")
        ComputerDesk.Said.TooOld -> Line("What was found is too old by now.", "Go back and search again.")
        ComputerDesk.Said.NotConfirmed -> Line("You did not confirm it.", "Nothing was fetched.")
        ComputerDesk.Said.Removed -> Line("This phone was removed at $given.", "Connect it again.")
        ComputerDesk.Said.NoSpaceThere -> Line("$given has no space for this.", "Make room on its disk and try again.")
        ComputerDesk.Said.TooLarge -> Line("This is too large to send to $given.", "Nothing was sent.")
        ComputerDesk.Said.NotAllowed -> Line("This phone may not see this folder any more.", "To show it again, choose it at $given.")
        is ComputerDesk.Said.FolderAway -> Line("This folder is not there now.", (said.since?.let { "Not there since ${ComputerWords.clock(it, now, zone)}. " }.orEmpty()) + "It may be on a disk that is not plugged in. It shows up again by itself.")
        ComputerDesk.Said.NotThere -> Line("This is gone or was moved.", "Go back to see what is there now.")
        is ComputerDesk.Said.Paused -> Line(said.until?.let { "$given is paused until ${ComputerWords.clock(it, now, zone)}." } ?: "$given is paused.")
        is ComputerDesk.Said.Later -> Line("$given answers later.", said.seconds?.let { "It is busy, for ${ComputerWords.about(it)}." } ?: "It is busy right now.")
        ComputerDesk.Said.NotReached -> Line("$given cannot be reached.", AWAY)
        ComputerDesk.Said.NotChecked -> notChecked(given)
        ComputerDesk.Said.Failed -> Line(FAILED)
    }

    /** Why a question has no answer, or not all of it. */
    fun notAnswered(not: Asked.Not, given: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Line {
        if (not.had) return Line(when {
            not.refusal == null && (not.said == ComputerDesk.Said.NotReached || not.said is ComputerDesk.Said.Later) -> "The line to ${ComputerWords.name(given)} broke."
            not.refusal?.why == ComputerWhy.Expired || not.refusal?.why == ComputerWhy.NotFound -> "The answer is not at ${ComputerWords.name(given)} any more."
            else -> notAnswered(not.copy(had = false), given, now, zone).title.removeSuffix(" You can ask again.")
        }, "It may have the question already. You can ask again.")
        not.refusal?.let { ComputerWords.notAnswered(it.why, given) }?.let { return Line(it) }
        return when (not.said) {
            ComputerDesk.Said.Removed, ComputerDesk.Said.TooLarge, is ComputerDesk.Said.Paused, is ComputerDesk.Said.Later, ComputerDesk.Said.NotReached, ComputerDesk.Said.NotChecked -> said(not.said, given, now, zone)
            // The others speak of a file.
            else -> null
        } ?: Line(FAILED)
    }

    const val USE_CHATS = "Use it for my chats"
    const val STOP_CHATS = "Stop using it for chats"
    /** Whether the chats of this phone go there. Only the person decides that. */
    fun chats(used: Boolean, given: String, /** Who has them after that. */ after: String = "") = if (used) Line("$given answers your chats.", "A question waits here while $given cannot answer." + if (after.isEmpty()) "" else " When you stop, ${chatsGo(after, small = true)}") else Line("$given can answer your chats.", "They go there once you say so.")

    /** Before the chats leave a computer. */
    fun chatsGo(after: String, small: Boolean = false) = (if (small) "your" else "Your") + " chats go to $after, and so does a question that waits."

    /** The value of one computer in Settings and in the list of all. Blank until it was asked. */
    fun setting(view: ComputerDesk.View, network: Boolean, now: Long): ComputerWords.Setting {
        val standing = view.standing(network, now)?.worker
        val update = view.reach == ComputerDesk.Reach.UpdatePhone || view.reach == ComputerDesk.Reach.UpdateComputer
        return if (standing == null || view.reach == ComputerDesk.Reach.Asking) ComputerWords.Setting("")
            else if (update && standing != Standing.NoNetwork) ComputerWords.Setting(NEEDS_UPDATE, amber = true)
            else if (view.reach == ComputerDesk.Reach.Failed && standing == Standing.Ready) ComputerWords.Setting("Something went wrong") else ComputerWords.setting(listOf(standing))
    }

    fun disconnect(name: String) = "Disconnect from $name?"
    fun disconnectHow(reached: Boolean) = if (reached) "It forgets which folders this phone may see. The files stay."
        else "It cannot be reached right now, so take this phone out there too. The files stay."
    fun notTold(name: String) = "Disconnected here. $name could not be told: take this phone out there too."

    /** The names of all computers, so that no two look the same. A kind of computer or a number comes behind one that is there twice. */
    fun names(computers: List<KnownComputer>): List<String> = names(computers.map { it.name to it.state?.computer?.system })

    @JvmName("namesOf")
    fun names(computers: List<Pair<String?, ComputerSystem?>>): List<String> {
        val plain = computers.map { ComputerWords.name(it.first) }
        val kinds = computers.mapIndexed { i, c -> if (plain.count { it == plain[i] } < 2 || c.second == null) plain[i] else "${plain[i]}, ${kind(c.second!!)}" }
        return kinds.mapIndexed { i, n -> if (kinds.count { it == n } < 2) n else "$n ${kinds.take(i + 1).count { it == n }}" }
    }

    private fun kind(system: ComputerSystem) = when (system) { ComputerSystem.Linux -> "Linux"; ComputerSystem.Mac -> "Mac"; ComputerSystem.Windows -> "Windows" }
}

/** How it stands without its AI: a computer that can work is ready, whatever its AI does. */
val Standing.worker: Standing get() = when (this) { Standing.NoAi, is Standing.GettingReady, Standing.NoRoom, Standing.SwitchedOff, is Standing.Busy -> Standing.Ready; else -> this }
