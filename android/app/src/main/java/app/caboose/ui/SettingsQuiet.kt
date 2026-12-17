package app.caboose.ui

/** Settings says nothing for what is not set up. The row stays; its state is quiet. */
object SettingsQuiet {
    private val unset = setOf("Off", "Not picked", "Not installed", "Not backed up", "None", "Not chosen", "Not set", "No sites", "Not used")

    fun state(raw: String): String = if (raw in unset) "" else raw
}
