package app.caboose.agent

/** Any tool may be remembered as always allowed. The user decides per tool, or turns on auto mode for everything. */
object GateRule {
    fun canAlways(@Suppress("UNUSED_PARAMETER") risk: String): Boolean = true
}
