package app.caboose.computer

/** The words of a job at the computer, for its card and for the model. The iPhone app says the same, held by `computer/jobs.json`. */
object JobWords {
    data class Question(val title: String, val lines: List<String>, val rows: List<String>, /** The folder once more, for beside the buttons where large text moves the title out of sight. */ val at: String = "")

    private const val UNDO = "You can undo it for 7 days."
    const val NO_PAYING = "Caboose never buys or pays."
    /** Above a card that comes after a yes. */
    const val CHANGED = "It changed after the last yes, so Caboose asks again."
    /** A name for a control that the page gives none. */
    private const val NAMELESS = "something without a name"

    fun files(n: Int) = count(n, "file")
    private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"
    private fun was(n: Int) = if (n == 1) "was" else "were"
    fun file(pick: ComputerPick) = pick.shown.substringAfterLast('/')
    fun website(address: String) = address.substringAfter("://").removePrefix("www.").substringBefore('/').substringBefore('?')

    private fun same(a: String, b: String) = a.removePrefix("www.").lowercase().let { x -> b.removePrefix("www.").lowercase().let { y -> x == y || x.endsWith(".$y") || y.endsWith(".$x") } }

    /** The card that takes a password or a code: the website, the field, the computer. [since]: the day when the person signed in there before, or at the website [above] it. */
    fun secret(code: Boolean, website: String, field: String, at: String, since: String? = null, above: String? = null) = listOfNotNull(
        "Type the ${if (code) "code" else "password"} for $website",
        since?.takeUnless { code }?.let { "You signed in ${above?.let { a -> "to $a" } ?: "there"} $it. Now the page asks for a password." },
        "It goes into ${if (field.isBlank()) "one field" else "the field ${label(field)}"} of that page at $at, and nowhere else.",
        "Caboose does not keep it, and the AI does not see it.").joinToString("\n")
    const val FILL = "Fill it in"

    /** What it is about, the same from the start to the end. */
    fun title(note: JobNote): String {
        note.press?.let { return "Press ${label(it.label)}" }
        return when (val what = note.what) {
            is ComputerWhat.Job -> title(what.content.job, what.content.from.size)
            is ComputerWhat.Put -> "New files into ${note.folder}"
            is ComputerWhat.Sort -> "Sort ${note.folder} by ${by(what.content.by)}"
            null -> "A job at ${ComputerWords.name(note.name)}"
        }
    }

    private fun label(given: String) = if (given.isBlank()) NAMELESS else "“${ComputerText.clean(given, ComputerText.NAME)}”"
    private fun by(by: ComputerSortBy) = when (by) { ComputerSortBy.Day -> "day"; ComputerSortBy.Month -> "month"; ComputerSortBy.Year -> "year"; ComputerSortBy.Kind -> "kind" }

    private fun title(job: ComputerJob, n: Int): String = when (job) {
        is ComputerJob.SmallerPhotos -> if (n == 1) "A smaller copy of 1 photo" else "Smaller copies of $n photos"
        is ComputerJob.TurnPhotos -> if (n == 1) "A turned copy of 1 photo" else "Turned copies of $n photos"
        is ComputerJob.PhotosTo -> "${count(n, "photo")} as ${job.content.format.uppercase()}"
        is ComputerJob.JoinPdfs -> "One PDF from ${count(n, "PDF")}"
        is ComputerJob.SplitPdf -> job.content.pages.size.let { if (it == 1) "A new PDF from pages ${job.content.pages[0]}" else "$it new PDFs from 1 PDF" }
        is ComputerJob.Zip -> "A zip of ${files(n)}"
        ComputerJob.Unzip -> "Unpack ${count(n, "zip")}"
    }

    /** [named] is the folder of the note. For a folder inside another one the computer gives the name of the one it sorts, and not of the one around it. */
    fun question(card: ComputerOkCard, named: String = ""): Question {
        val place = (card.place as? ComputerPlace.Folder)?.content
        val inside = place?.inside.orEmpty(); val within = "$inside in "
        val root = place?.let { if (it.folder == JobArgs.OWN) JobArgs.OURS else if (inside.isNotEmpty() && named.startsWith(within, ignoreCase = true)) named.drop(within.length) else it.name.takeIf { n -> n != inside.substringAfterLast('/') }.orEmpty() }.orEmpty()
        val folder = inside.ifEmpty { root }
        val around = if (inside.isEmpty() || root.isEmpty()) "" else ", inside $root"
        val rows = card.items.map { it.title }.filter { it.isNotBlank() }
        return when (card.deed) {
            ComputerDeed.Press -> {
                val site = (card.place as? ComputerPlace.Website)?.content
                val means = card.items.firstOrNull()?.title.orEmpty(); val sum = card.items.firstOrNull()?.note
                // The computer names the website that the press leads to, and the page that it is on.
                val on = website(site?.address.orEmpty()).ifEmpty { site?.website.orEmpty() }; val to = site?.website.orEmpty()
                val away = to.isNotEmpty() && !same(on, to)
                Question("Press ${label(card.thing)} on ${if (away) on else to}?", listOf(
                    if (away) "This goes to $to, another website." else "",
                    if (means.isBlank()) "Caboose does not know what it does." else "What it should do: $means",
                    sum?.let { "This page shows $it. $NO_PAYING" }.orEmpty(),
                    "A press cannot be taken back.").filter { it.isNotEmpty() }, emptyList())
            }
            ComputerDeed.Move -> Question("Move ${files(card.count)} into ${count(card.folders ?: 1, "folder")} in $folder$around?", listOf("Nothing is deleted. $UNDO"), some(rows, card.count), "In $folder$around")
            ComputerDeed.Put -> Question("Put ${files(card.count)} into $folder?", listOf("The files that are there stay as they are. $UNDO"), some(rows, card.count), "Into $folder")
            ComputerDeed.Delete -> Question("Delete ${files(card.count)} in $folder?", listOf(UNDO), some(rows, card.count), "In $folder")
            ComputerDeed.Copy, ComputerDeed.Undo -> Question("Go on with ${files(card.count)} in $folder?", listOf(UNDO), some(rows, card.count), "In $folder")
        }
    }

    private const val SHOWN = 5
    private fun some(names: List<String>, all: Int): List<String> {
        val shown = names.take(if (all == SHOWN + 1) all else SHOWN)
        return if (shown.isEmpty() || all <= shown.size) shown else shown + "and ${all - shown.size} more"
    }
    fun names(files: List<ComputerItem>, all: Int) = some(files.map { "${ComputerText.clean(it.name, ComputerText.FILE)}, ${ComputerPageWords.size(it.bytes)}" }, all)
    fun notDone(tried: ComputerTried?) = tried?.takeIf { it.failed > 0 }?.let { t -> some(t.files.map { "${file(it.file)}: ${ComputerWords.notDone(it.why)}" }, t.failed) }.orEmpty()

    /** What the new files will not have. Empty when nothing is lost, or when it is no question. */
    fun loses(note: JobNote): String {
        val job = (note.what as? ComputerWhat.Job)?.content?.job ?: return ""
        val general = when (job) {
            is ComputerJob.JoinPdfs, is ComputerJob.SplitPdf -> ComputerWords.BEFORE_A_PDF
            is ComputerJob.SmallerPhotos, is ComputerJob.TurnPhotos, is ComputerJob.PhotosTo -> ComputerWords.BEFORE_A_PHOTO
            is ComputerJob.Zip, ComputerJob.Unzip -> return ""
        }
        return note.loses?.let { if (it.isEmpty()) "" else left(it) } ?: general
    }

    /** What of the old files is not in the new ones. */
    fun left(words: List<String>?): String {
        val what = LeftBehind.read(words)
        if (what.isEmpty()) return ""
        val names = what.map { when (it) {
            LeftBehind.Chapters -> "chapters"; LeftBehind.Attachments -> "attachments"; LeftBehind.FormFields -> "form fields"; LeftBehind.ReadingMarks -> "marks for reading aloud"
            LeftBehind.Signatures -> "digital signatures"; LeftBehind.Media -> "films and sounds"; LeftBehind.OtherPictures -> "further pictures in one photo"
            LeftBehind.Motion -> "the short film of a photo"; LeftBehind.SomethingElse -> "something else"
        } }
        val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
        return "Not in the new files: $list. The old files still have it."
    }

    /** Empty when it was not taken back. */
    fun undone(note: JobNote) = when (val n = note.undone) { null -> ""; 0 -> "Everything is back."; 1 -> "It was taken back, but 1 file could not go back."; else -> "It was taken back, but $n files could not go back." }

    fun going(at: String) = "$at works on it."

    fun ended(work: ComputerWork, note: JobNote, end: ComputerOutcome, at: String): String = when {
        note.yes == false -> "You said no, so nothing was done."
        note.press != null || work.kind == ComputerWorkKind.Act -> "It was pressed."
        note.what is ComputerWhat.Put -> ComputerWords.put(end)
        note.what is ComputerWhat.Sort -> (end.moved ?: 0).let { if (it == 0) "There was nothing to sort." else "${files(it)} went into ${count(end.folders ?: 1, "folder")}." }
        end.count == 0 -> "No new file was made."
        else -> {
            // The names of the first 20 come with their sizes, so with more nobody knows how large all are.
            val now = end.files.sumOf { it.bytes }.takeIf { end.files.size == end.count }
            val sizes = end.bytesBefore?.let { b -> now?.takeIf { it < b }?.let { " ${ComputerPageWords.size(it)} instead of ${ComputerPageWords.size(b)}." } }.orEmpty()
            "${count(end.count, "new file")} at $at.$sizes Your old files stay as they are."
        }
    }

    fun stopped(note: JobNote, end: ComputerWorkStateStoppedInner, at: String): String = when {
        note.yes == false && end.count == 0 -> "You said no, so nothing was done."
        end.there -> "Somebody stopped it at $at." + soFar(end)
        else -> "You stopped it." + soFar(end)
    }
    private fun soFar(end: ComputerWorkStateStoppedInner) = if (end.count == 0) " Nothing was done." else " ${files(end.count)} ${was(end.count)} done" + if (end.open > 0) ", ${end.open} ${was(end.open)} not." else "."

    fun tried(work: ComputerWork) = work.tried?.takeIf { it.failed > 0 }?.let { "${it.failed} of ${files(it.asked)} did not work." }.orEmpty()

    /** Nothing happened, and that is worth a word. */
    fun nothing(note: JobNote) = when {
        note.press != null -> "Nothing was pressed."
        note.what is ComputerWhat.Job -> "Your files stay as they are."
        else -> "Nothing was moved."
    }

    /** Why it did not begin, or why nothing came of it. */
    fun why(why: ComputerWhy, at: String, website: Boolean = false, /** What the computer runs on, where that is known. */ system: ComputerSystem? = null, /** A job that changes or moves files. */ files: Boolean = false): String = if (website && (why == ComputerWhy.NotAllowed || why == ComputerWhy.NotFound)) "This website is not added for this phone. Add it at $at, under Websites." else when (why) {
        ComputerWhy.NotAllowed, ComputerWhy.NotFound -> "This phone may not see that at $at any more."
        ComputerWhy.TooMany -> "That is too much for one job. It can take 500 files."
        ComputerWhy.EndsNotSeen -> "Too many jobs are open at $at. Try again in a moment."
        ComputerWhy.Paused -> "$at is paused."
        ComputerWhy.Busy, ComputerWhy.GettingReady, ComputerWhy.NoRoom -> "$at is busy right now."
        ComputerWhy.StoppedThere -> "Somebody stopped it at $at."
        ComputerWhy.Expired -> "Nobody answered in time."
        ComputerWhy.UpdateComputer, ComputerWhy.CallNotKnown -> "Caboose on $at is too old for this. Update it there."
        ComputerWhy.UpdatePhone -> "Caboose on this phone is too old for this."
        ComputerWhy.Removed, ComputerWhy.PhoneNotKnown, ComputerWhy.NotLetInYet, ComputerWhy.VisitOver -> "This phone is not connected to $at any more."
        ComputerWhy.Unclear -> when {
            website -> "Nobody knows what came of the press. Look at the page before you press again."
            files -> "Nobody knows whether the files were changed before the computer stopped. Look in the folder before you try again."
            else -> "Nobody knows whether the command ran before the computer stopped. Check before you try again."
        }
        ComputerWhy.NoBrowser -> "${ComputerWebsites.noneAt(at)} ${ComputerWebsites.worksWith(system)}"
        ComputerWhy.Money -> "This is a bank or a payment service. Add it at $at, under Websites, and open it by its address. Caboose only reads there."
        ComputerWhy.HomeNetwork -> "This is in the network at home. Add it at $at, under Websites, and open it by its address."
        ComputerWhy.NoWebsite -> "This is no address of a website."
        ComputerWhy.NoPage -> "There is no page to read."
        ComputerWhy.Unreachable -> "The website did not answer."
        ComputerWhy.Elsewhere -> "It leads to another website. That needs a press, or a new sign-in at $at."
        ComputerWhy.CouldChange -> "Opening it could change something, so it needs a press with your OK."
        ComputerWhy.NoLink -> "This is no link."
        ComputerWhy.NothingOpen -> "The page was closed. It has to be opened again."
        ComputerWhy.NoWayBack -> "There is no page before this one."
        ComputerWhy.TooManyPages -> "Caboose has looked at many pages in a row. Try again in a while."
        ComputerWhy.SignsIn -> "Somebody signs in to a website at $at right now."
        ComputerWhy.Order -> "This step orders or pays. $NO_PAYING You can do it yourself."
        ComputerWhy.Secret -> "Caboose types no password, code or card number by itself. You can do it at $at."
        ComputerWhy.OnlyLooking -> "This is a bank or a payment service. Caboose only reads there, whatever you allow."
        ComputerWhy.NotThisThing -> "This cannot be done with that part of the page."
        ComputerWhy.Changed -> "It changed in the meantime."
        else -> ComputerWords.notDone(why)
    }
}
