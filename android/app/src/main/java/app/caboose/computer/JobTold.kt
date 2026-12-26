package app.caboose.computer

import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.agent.StepText

/** What the model is told of a job. The first lines are for both: a step on the screen shows them, and leaves out the rest. The iPhone app says the same, held by `computer/jobs.json`. */
object JobTold {
    /** [text] for both and [model] for the model alone. */
    fun both(text: String, model: String) = if (model.isEmpty()) text else text + StepText.forModel(model)

    private const val ONCE = "and nothing is done twice."
    private fun at(note: JobNote) = ComputerWords.name(note.name)

    fun refused(note: JobNote, now: Long) = both(JobFace.of(note, null, here = true, paired = true, now).lines.joinToString(" "), if (note.refused == ComputerWhy.Unreachable) "The same call again asks for the same job, $ONCE" else "")

    fun goesOn(note: JobNote, here: Boolean) = both("It goes on at ${at(note)}" + if (here) "." else ", which cannot be reached now.", "It is work ${note.work}. The card in the chat shows how it ends. Do not start it again.")

    fun waits(note: JobNote) = both("It waits for your OK, on its card in the chat.", "It is work ${note.work} at ${at(note)}. Nothing was done yet. Say so, and do not start it again.")

    /** Somebody said yes, and no answer came back to that. */
    fun lost(note: JobNote) = both("${at(note)} did not answer after the yes. It is not known whether it was done.",
        "It is work ${note.work}. Say that it is not known. Its card in the chat shows it when ${at(note)} answers. " + if (note.press != null) "Look at the page before you press again." else "The same call again asks for the same work, $ONCE")

    /** [files] is the part with names of files, which is text from outside. [before]: it was done before this call. */
    fun over(note: JobNote, work: ComputerWork, before: Boolean, now: Long, files: String = "", put: String = "") =
        both(JobFace.of(note, work, here = true, paired = true, now).lines.joinToString(" ") + files,
            "It is work ${note.work} at ${at(note)}.$put" + if (before) " It was done before this call and was not started again. If the user wants it once more all the same, make the same call again." else "")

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
