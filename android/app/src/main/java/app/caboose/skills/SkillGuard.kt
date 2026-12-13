package app.caboose.skills

/**
 * Keeps a skill's step from being claimed done when its tool never ran. Only the named tool counts: a code_run that prints "Timer set"
 * does not start a timer. Everything here goes into tool results and the end of the answer, never the system prompt or the tool block.
 */
object SkillGuard {
    /**
     * Tools a skill names, by its allowed-tools list or by a whole-word mention in its steps, in first-seen order.
     * A one-word name such as research is also plain English, so only the allowed-tools list counts for it. [tools] maps a tool name to its labels.
     */
    fun named(body: String, allowed: List<String>, tools: Map<String, List<String>>): List<String> =
        tools.filter { (name, labels) ->
            val ids = listOf(name) + labels
            ids.any { it in allowed } || ids.any { id -> id.any { c -> c == '_' || c == '.' } && Regex("(?<![A-Za-z0-9_.])${Regex.escape(id)}(?![A-Za-z0-9_])").containsMatchIn(body) }
        }.keys.toList()

    /** The named tools that have not yet run to a result without error in this turn. */
    fun pending(named: List<String>, succeeded: Set<String>): List<String> = named.filter { it !in succeeded }

    /** Appended to the load result, so the model reads it next to the steps. */
    fun loadNote(pending: List<String>): String =
        if (pending.isEmpty()) "" else "\n[note: a step is done only when its own tool returns ok. Not yet called: ${pending.joinToString(", ")}. Another tool, code_run included, cannot stand in for it.]"

    /** Added after a final answer when a named tool has no good result: never called, declined or failed. The wording holds for all three. */
    fun correction(pending: List<String>): String =
        if (pending.isEmpty()) "" else "\n\nNote: ${pending.joinToString(", ")} did not complete in this reply."
}
