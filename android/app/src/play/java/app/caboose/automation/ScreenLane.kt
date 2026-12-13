package app.caboose.automation

import androidx.compose.runtime.Composable

/** The play flavor has no screen lane: nothing is declared, shown or mentioned. */
object ScreenLane {
    const val available = false

    @Composable
    fun SettingsRow() {}
}
