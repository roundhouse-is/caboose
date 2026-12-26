package app.caboose.surfaces

import app.caboose.agent.ToolStep
import org.junit.Assert.*
import org.junit.Test

class PhoneStartTest {
    private fun step(result: String, status: String = "done") = ToolStep("1", "alarm.set", status = status, result = result)

    @Test fun aRunWithAnActionThatNeedsATapSaysSoFirst() {
        // The agent keeps 400 characters of a result, so the marker has to be at the start.
        val s = step(PhoneStart.pending("set an alarm for 07:30").take(400))
        assertEquals("Not done yet. Tap the notification to set an alarm for 07:30.\n\nYour alarm is set.", PhoneStart.report("Your alarm is set.", listOf(s)))
        assertEquals("Not done yet. Tap the notification to set an alarm for 07:30, and to open https://example.test.", PhoneStart.report("", listOf(s, step(PhoneStart.pending("open https://example.test")))))
    }
    /** "Your timer is set" was heard in Live with the phone in the pocket, and no timer ran. */
    @Test fun aloudOnlyWhatIsTrueIsSaid() {
        val waits = step(PhoneStart.pending("start a timer for 600 seconds")).copy(risk = "act")
        assertEquals("Not done yet. Tap the notification to start a timer for 600 seconds.", PhoneStart.aloud("Your timer is set.", listOf(waits, step("Saturday").copy(risk = "read"))))
        assertEquals("Not done yet. Tap the notification to start a timer for 600 seconds.\n\nThe reminder is set too.", PhoneStart.aloud("The reminder is set too.", listOf(waits, step("Reminder set.").copy(risk = "act"))))
    }
    @Test fun aRunWithNothingWaitingIsLeftAlone() {
        assertEquals("ok", PhoneStart.report("ok", listOf(step("Alarm set for 07:30."), step("Not done.", "failed")))); assertEquals("ok", PhoneStart.report("ok", emptyList()))
    }
    /** A phone tool that starts an activity itself would be dropped in a background run and still report success. */
    @Test fun toolsOpenOtherAppsOnlyThroughHere() {
        for (f in listOf("agent/Tools.kt", "mail/MailHub.kt", "mail/MailOps.kt")) assertFalse(f, java.io.File("src/main/java/app/caboose/$f").readText().contains("startActivity("))
    }
}
