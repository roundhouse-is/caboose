package app.caboose.agent

/** Which approvals may be remembered. Reads and local work can become automatic; anything that touches the phone, sends or writes remotely always asks. */
object GateRule {
    fun canAlways(risk: String): Boolean = risk == "read" || risk == "local"

    /** The one-line reason shown in place of "Always for this tool". */
    fun hint(risk: String): String = when (risk) {
        "phone" -> "Phone actions always ask first."
        "remote" -> "Tools that write to other services always ask first."
        else -> "This tool always asks first."
    }
}
