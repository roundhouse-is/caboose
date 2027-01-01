package app.caboose.computer

import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.agent.StepText

/** What the model is told of a job. The first lines are for both: a step on the screen shows them, and leaves out the rest. The iPhone app says the same, held by `computer/jobs.json`. */
object JobTold {
    /** [text] for both and [model] for the model alone. */
    fun both(text: String, model: String) = if (model.isEmpty()) text else text + StepText.forModel(model)

    /** A model took a call that was not clear for a look at the files, and said that one was missing. */
    const val NOT_BEGUN = "The job did not begin, and nothing was changed. This does not say whether a file is there: only a look with computer_files does."

    private const val ONCE = "and nothing is done twice."
    private fun at(note: JobNote) = ComputerWords.name(note.name)

    fun refused(note: JobNote, now: Long) = both(
        JobFace.of(note, null, here = true, paired = true, now).lines.joinToString(" "),
        when (note.refused) {
            ComputerWhy.Unreachable -> "The same call again asks for the same job, $ONCE"
            ComputerWhy.Unclear -> "It is not known whether it ran. Do not start it again without the user's say-so."
            else -> ""
        },
    )

    fun goesOn(note: JobNote, here: Boolean) = both("It goes on at ${at(note)}" + if (here) "." else ", which cannot be reached now.", "It is work ${note.work}. The card in the chat shows how it ends. Do not start it again.")

    fun waits(note: JobNote) = both("It waits for your OK, on its card in the chat.", "It is work ${note.work} at ${at(note)}. Nothing was done yet. Say so, and do not start it again.")

    /** Somebody said yes, and no answer came back to that. */
    fun lost(note: JobNote) = both("${at(note)} did not answer after the yes. It is not known whether it was done.",
        "It is work ${note.work}. Say that it is not known. Its card in the chat shows it when ${at(note)} answers. " + if (note.press != null) "Look at the page before you press again." else "The same call again asks for the same work, $ONCE")

    /** [files] is the part with names of files, which is text from outside. [before]: it was done before this call. */
    fun over(note: JobNote, work: ComputerWork, before: Boolean, now: Long, files: String = "", put: String = ""): String {
        val unclear = (work.state as? ComputerWorkState.Failed)?.content?.why == ComputerWhy.Unclear
        val again = when {
            unclear && before -> " It was not started again. It is not known whether it ran. Do not start it again without the user's say-so."
            unclear -> " It is not known whether it ran. Do not start it again without the user's say-so."
            before -> " It was done before this call and was not started again. If the user wants it once more all the same, make the same call again."
            else -> ""
        }
        return both(JobFace.of(note, work, here = true, paired = true, now).lines.joinToString(" ") + files,
            "It is work ${note.work} at ${at(note)}.$put$again")
    }

    /** What a computer has for this phone. [own] is what lies in Caboose's own folder, null when that could not be read. */
    fun look(name: String, here: Boolean, folders: List<SharedFolder>, own: ComputerOwnFolder?, inOwn: List<ComputerItem>?): String {
        val shared = folders.map { "- ${it.name}, ${JobWords.files(it.files)}" + if (it.away != null) ", not there now" else "" }.ifEmpty { listOf("No folder is shared. The user adds one at the computer.") } +
            folders.groupBy { it.name.lowercase() }.values.filter { it.size > 1 }.map { StepText.forModel("Several folders are called ${it[0].name}. Name each by its id: ${JobArgs.apart(it)}.").trimStart('\n') }
        val named = inOwn.orEmpty().sortedByDescending { it.changed }.take(NAMED).map { it.name + (it.files?.let { n -> "/ (${JobWords.files(n)})" } ?: "") }
        val ours = own?.let { o ->
            "- ${JobArgs.OURS}, the new files that Caboose made: " + if (o.things == 0) "nothing yet" else if (named.isEmpty()) "${o.things} things" else named.joinToString(", ") + if (o.things > named.size) " and ${o.things - named.size} more" else ""
        }
        return ("$name: ${if (here) "can be reached" else "cannot be reached now"}.\n" + (shared + listOfNotNull(ours)).joinToString("\n"))
    }
    private const val NAMED = 10

    /** After new files were made, for the model. [source] is the one folder that the old files are in. */
    fun made(work: ComputerId, source: String?) = " computer_job with do=put and work=$work puts them into a folder, when the user wants that. " +
        "By \"that folder\" the user means the one they spoke of${source?.let { ", $it" }.orEmpty()}, and only then ${JobArgs.OURS}. When both fit, ask in one short sentence which."

    /** The person took the [other] folder on the card, in place of the one that the call named. */
    fun instead(other: String, named: String) = StepText.forModel("On the card the user chose another folder: this is about $other. Nothing was done in $named.")

    /** For the end of the newest message: what the person took back by a tap after [since]. The start of the prompt stays as it is. */
    fun tail(notes: List<JobNote>, since: Long): String {
        val l = notes.filter { (it.undoneAt ?: 0) > since }
        return if (l.isEmpty()) "" else "\n\n[On its card in this chat the user took back a job at the computer: " + l.joinToString(" ") { "\"${JobWords.title(it)}\". ${JobWords.undone(it)}" } + "]"
    }

    /**
     * Which of [steps], as name and status, failed and are no word for the person: a later step at the computer, or a later one that writes to the
     * calendar, did it in another way, or the answer is still coming ([live]) and may do that.
     */
    fun quiet(steps: List<Pair<String, String>>, live: Boolean): Set<Int> {
        val kind = steps.map { (name, _) -> if (name.startsWith("computer.")) "computer" else if (name == CalendarAdd.LABEL || name == CalendarChange.LABEL) "calendar" else "" }
        return steps.indices.filterTo(mutableSetOf()) { i -> kind[i].isNotEmpty() && steps[i].second == "failed" && kind.lastIndexOf(kind[i]).let { it == i && live || steps[it].second != "failed" } }
    }
}
