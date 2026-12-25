package app.caboose.computer

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words for "Your computer", all in one place. The iPhone app says the same, held by `computer/standing.json`. */
object ComputerWords {
    /** The line above the composer: how it stands, then what that means for a question. */
    data class Line(val title: String, val rest: String = "")

    /** The value of the row in Settings. */
    data class Setting(val value: String, val amber: Boolean = false)

    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val dayAndTime = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)

    fun name(given: String?) = given?.trim().orEmpty().ifEmpty { "Home computer" }

    /** Null when there is nothing to say, or when the app says it already. [ownAi] is whether this phone has an AI of its own. */
    fun line(standing: Standing, given: String?, ownAi: Boolean, now: Long, zone: ZoneId = ZoneId.systemDefault()): Line? {
        val name = name(given)
        val instead = if (ownAi) "The AI of this phone answers." else "Your question is not sent."
        return when (standing) {
            Standing.NoNetwork, Standing.NoAi, Standing.Ready -> null
            is Standing.Removed -> Line("This phone was removed at $name.", "Your chats are all here. $instead")
            Standing.VisitOver -> Line("$name no longer answers this phone.", "Your chats are all here. $instead")
            Standing.Waiting -> Line("$name has not let this phone in yet.", "Somebody there has to say yes. $instead")
            is Standing.Off -> if (standing.uninstalled) Line("Caboose was removed from $name.", "Your chats are all here. $instead")
                else Line("Caboose is switched off on $name.", "Somebody there closed it. Your question is kept until it is opened again.")
            Standing.ConnectAgain -> Line("This phone has lost its key for $name.", "Connect it again. $instead")
            Standing.KeyShut -> Line("The key for $name does not open right now.", "Your question is kept.")
            is Standing.Paused -> standing.until?.let { Line("$name is paused until ${clock(it, now, zone)}.", "Your question is kept until then.") }
                ?: Line("$name is paused.", "Your question is kept.")
            is Standing.Away -> Line("$name cannot be reached.", "It may be asleep or off. Your question is kept and goes out when it is back.")
            is Standing.GettingReady -> Line("$name is getting ready${standing.seconds?.let { ", ${about(it)}" }.orEmpty()}.", "You can ask already.")
            Standing.NoRoom -> Line("$name has no memory free just now.", if (ownAi) instead else "Your question is kept.")
            Standing.SwitchedOff -> Line("The AI at $name is switched off for this phone.", if (ownAi) instead else "Your question is kept.")
            is Standing.Busy -> Line(
                "$name is busy. " + if (standing.before <= 1) "You are next." else "${standing.before} questions are before yours.",
                standing.seconds?.let { about(it).replaceFirstChar(Char::uppercaseChar) + "." }.orEmpty(),
            )
        }
    }

    /** One for each computer that is connected. */
    fun setting(standings: List<Standing>): Setting = when (standings.size) {
        0 -> Setting("Not connected")
        1 -> when (val standing = standings[0]) {
            is Standing.Removed -> Setting("Not connected any more", amber = true)
            Standing.VisitOver -> Setting("Not connected any more")
            Standing.Waiting -> Setting("Not let in yet")
            is Standing.Off -> if (standing.uninstalled) Setting("Not connected any more") else Setting("Switched off")
            Standing.ConnectAgain -> Setting("Connect again", amber = true)
            is Standing.Paused -> Setting("Paused")
            Standing.NoNetwork, Standing.KeyShut, is Standing.Away -> Setting("Cannot be reached")
            is Standing.GettingReady -> Setting("Getting ready")
            Standing.NoAi, Standing.NoRoom, Standing.SwitchedOff, is Standing.Busy, Standing.Ready -> Setting("Ready")
        }
        else -> Setting("${standings.size} computers")
    }

    /** Before PDFs are joined or split, unless a look says for each of them what will be lost. */
    const val BEFORE_A_PDF = "A digital signature does not stay valid in the new PDF, and forms can no longer be filled in. Your PDFs stay as they are."

    /** The same for photos of which new ones are made, and after the end when one of them had [LeftBehind.OtherPictures]. */
    const val BEFORE_A_PHOTO = "A photo can hold more than one picture. The new photo has only the main one. The others stay in the old file."

    fun nobody(given: String?) = "No AI answers at ${name(given)} now."
    fun notConnected(given: String?) = "${name(given)} is not connected any more."

    /** Why a question got no answer, or not all of it. Null when the app has other words for it, or when a person cannot meet it. */
    fun notAnswered(why: ComputerWhy, given: String?): String? = when (why) {
        ComputerWhy.SwitchedOff -> "The AI for this question is switched off for this phone at ${name(given)}."
        ComputerWhy.ServiceEnded -> "The service for this question has ended at ${name(given)}. You can ask again."
        else -> null
    }

    /** Above the composer, before the first question goes to this [service]. It says where the service stands, never where a question ends: that may be somewhere else. */
    fun answers(service: ComputerService, given: String?) = Line("${service.name} answers your questions.", when (service.runs) {
        ComputerRuns.ThisComputer -> "It runs on ${name(given)}."
        ComputerRuns.HomeNetwork -> "It runs in the network of ${name(given)}."
        ComputerRuns.Outside -> "It runs on the internet."
        null -> ""
    })
    const val NOT_THIS = "Not this one"
    const val GO_ON = "Go on"
    /** On the page of the computer, with the way back. */
    fun refused(service: ComputerService) = "This phone does not use ${service.name}."
    const val USE_AGAIN = "Use it again"

    /** What came of putting files into a folder. Files that lay there already are never the same as nothing. */
    fun put(outcome: ComputerOutcome): String {
        val already = outcome.alreadyThere ?: 0
        fun files(n: Int) = if (n == 1) "1 file" else "$n files"
        fun are(n: Int) = if (n == 1) "is" else "are"
        fun were(n: Int) = if (n == 1) "was" else "were"
        return when {
            outcome.count > 0 -> "${files(outcome.count)} ${were(outcome.count)} put there." + if (already > 0) " $already ${were(already)} there already." else ""
            already > 0 -> "${files(already)} ${are(already)} there already."
            else -> "Nothing was put there."
        }
    }

    /** Why one file of a work did not work. */
    fun notDone(why: ComputerWhy): String = when (why) {
        ComputerWhy.NotThisKind -> "This kind of file does not work yet."
        ComputerWhy.Damaged -> "The file is damaged."
        ComputerWhy.Locked -> "It needs a password."
        ComputerWhy.HiddenLayers -> "It has layers that are switched off."
        ComputerWhy.NothingInside -> "There is no file in it."
        ComputerWhy.NoSuchPages -> "It does not have all of these pages."
        ComputerWhy.TooMany -> "There are too many files in it."
        ComputerWhy.TookTooLong -> "It took too long."
        ComputerWhy.Changed -> "It was changed or is gone."
        ComputerWhy.DiskFull -> "There is no room at the computer."
        ComputerWhy.FolderAway -> "Its folder is not there now."
        else -> "It did not work."
    }

    /** With its day when that is not today. */
    internal fun clock(at: Long, now: Long, zone: ZoneId): String {
        val then = Instant.ofEpochSecond(at).atZone(zone)
        return then.format(if (then.toLocalDate() == Instant.ofEpochSecond(now).atZone(zone).toLocalDate()) time else dayAndTime)
    }

    internal fun day(at: Long, zone: ZoneId) = Instant.ofEpochSecond(at).atZone(zone).format(day)

    internal fun about(seconds: Int): String {
        val minutes = (seconds + 59) / 60
        return if (seconds < 60) "less than a minute" else if (minutes == 1) "about 1 minute" else "about $minutes minutes"
    }
}
