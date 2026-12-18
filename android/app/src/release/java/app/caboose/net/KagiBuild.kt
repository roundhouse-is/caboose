package app.caboose.net

/** Release builds keep Kagi OAuth sign-in and spike diagnostics off until Kagi approves store distribution. */
object KagiBuild {
    const val signInEnabled = false
    const val spikeEnabled = false
}
