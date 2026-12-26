import Foundation

/// What the model is told of a job. The first lines are for both: a step on the screen shows them, and leaves out the rest. The Android app says the
/// same, held by `computer/jobs.json`.
nonisolated enum JobTold {
    /// `text` for both and `model` for the model alone.
    static func both(_ text: String, _ model: String) -> String { model.isEmpty ? text : text + StepText.forModel(model) }

    private static let once = "and nothing is done twice."
    private static func at(_ note: JobNote) -> String { ComputerWords.name(note.name) }

    static func refused(_ note: JobNote, now: Int) -> String {
        both(JobFace.of(note, nil, here: true, paired: true, now: now).lines.joined(separator: " "), note.refused == .unreachable ? "The same call again asks for the same job, \(once)" : "")
    }

    static func goesOn(_ note: JobNote, here: Bool) -> String {
        both("It goes on at \(at(note))\(here ? "." : ", which cannot be reached now.")", "It is work \(note.work). The card in the chat shows how it ends. Do not start it again.")
    }

    static func waits(_ note: JobNote) -> String {
        both("It waits for your OK, on its card in the chat.", "It is work \(note.work) at \(at(note)). Nothing was done yet. Say so, and do not start it again.")
    }

    /// Somebody said yes, and no answer came back to that.
    static func lost(_ note: JobNote) -> String {
        both("\(at(note)) did not answer after the yes. It is not known whether it was done.",
             "It is work \(note.work). Say that it is not known. Its card in the chat shows it when \(at(note)) answers. " + (note.press != nil ? "Look at the page before you press again." : "The same call again asks for the same work, \(once)"))
    }

    /// `files` is the part with names of files, which is text from outside. `before`: it was done before this call.
    static func over(_ note: JobNote, _ work: ComputerWork, before: Bool, now: Int, files: String = "", put: String = "") -> String {
        both(JobFace.of(note, work, here: true, paired: true, now: now).lines.joined(separator: " ") + files,
             "It is work \(note.work) at \(at(note)).\(put)" + (before ? " It was done before this call and was not started again. If the user wants it once more all the same, make the same call again." : ""))
    }

    /// For the end of the newest message: what the person took back by a tap after `since`. The start of the prompt stays as it is.
    static func tail(_ notes: [JobNote], since: Int64) -> String {
        let l = notes.filter { ($0.undoneAt ?? 0) > since }
        return l.isEmpty ? "" : "\n\n[On its card in this chat the user took back a job at the computer: " + l.map { "\"\(JobWords.title($0))\". \(JobWords.undone($0))" }.joined(separator: " ") + "]"
    }

    /// Which of `steps` failed and are no word for the person: a later step at the computer, or a later one that writes to the calendar, did it
    /// in another way, or the answer is still coming (`live`) and may do that. `kind` is empty for every other step.
    static func quiet(_ steps: [(kind: String, failed: Bool)], live: Bool) -> Set<Int> {
        Set(steps.indices.filter { i in
            guard !steps[i].kind.isEmpty, steps[i].failed, let last = steps.lastIndex(where: { $0.kind == steps[i].kind }) else { return false }
            return i == last && live || !steps[last].failed
        })
    }
    /// The ids of those.
    static func quiet(_ steps: [Step], live: Bool) -> Set<String> {
        Set(quiet(steps.map { (ComputerTools.names.contains($0.tool) ? "computer" : [EventPlan.name, CalendarChange.name].contains($0.tool) ? "calendar" : "", $0.state == .failed) }, live: live).map { steps[$0].id })
    }
}
