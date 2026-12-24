package app.caboose.computer

/** Whether "Your computer" exists in this app. Everything of it asks here and nowhere else. No release has an address, so there it is off for good. */
object ComputerSwitch {
    val on: Boolean get() = ComputerBuild.door != null
}
