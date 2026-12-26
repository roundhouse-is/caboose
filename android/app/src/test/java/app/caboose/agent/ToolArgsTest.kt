package app.caboose.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ToolArgsTest {
    private val timer = Builtins.all.first { it.name == "timer_set" }
    private val alarm = Builtins.all.first { it.name == "alarm_set" }
    private val mail = app.caboose.mail.MailTools.all.first { it.name == "email_send" }
    private val delegate = Builtins.all.first { it.name == "delegate" }
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun aFieldLeftEmptyIsNotAFault() {
        val def = app.caboose.mail.MailTools.all.first { it.name == "email_search" }
        fun why(s: String) = ToolArgs.error(def, Json.parseToJsonElement(s).jsonObject)
        assertNull(why("""{"text":"Müller","unread":"","has_attachment":"","all":"","limit":""}""")); assertEquals("The unread must be boolean.", why("""{"text":"Müller","unread":"maybe"}"""))
    }
    @Test fun aTimerNeedsItsLength() {
        assertEquals("Missing length.", ToolArgs.error(timer, args("""{"seconds":"0","label":"Tea"}""")))
        assertEquals("Missing length.", ToolArgs.error(timer, args("""{"seconds_n":null}""")))
        assertNull(ToolArgs.error(timer, args("""{"seconds_n":300}""")))
        assertNull(ToolArgs.error(timer, args("""{"seconds_n":"300"}""")))
    }

    @Test fun aTimerLengthMustBeMoreThanZero() {
        assertEquals("The timer length must be more than 0 seconds.", ToolArgs.error(timer, args("""{"seconds_n":0}""")))
        assertEquals("The timer length must be more than 0 seconds.", ToolArgs.error(timer, args("""{"seconds_n":-1}""")))
        assertNull(ToolArgs.error(timer, args("""{"seconds_n":1}""")))
    }

    @Test fun anAlarmChecksHourAndMinute() {
        assertEquals("Missing hour.", ToolArgs.error(alarm, args("""{"minute_n":10}""")))
        assertNotNull(ToolArgs.error(alarm, args("""{"hour_n":24,"minute_n":10}""")))
        assertNotNull(ToolArgs.error(alarm, args("""{"hour_n":7,"minute_n":60}""")))
        assertNull(ToolArgs.error(alarm, args("""{"hour_n":7,"minute_n":30}""")))
    }

    @Test fun everyToolChecksItsRequiredValuesAndArrayTypes() {
        assertEquals("Missing recipient.", ToolArgs.error(mail, args("""{"subject":"Hi","body":"Text"}""")))
        assertEquals("The tasks must be array.", ToolArgs.error(delegate, args("""{"tasks":"do it"}""")))
        assertNull(ToolArgs.error(Builtins.all.first { it.name == "device_info" }, args("{}")))
    }
}
