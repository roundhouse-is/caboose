package app.caboose.computer

/** Whether "Your computer" exists in this app. Everything of it asks here and nowhere else. */
object ComputerSwitch {
    val on: Boolean get() = ComputerBuild.door != null
}
