package app.caboose.agent

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.util.Locale
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The day an answer says against the day of the call. Shared with the iPhone app. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class DueDayTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/due-day.json")!!.readText()).jsonObject

    @Test fun theDayOfAnAnswerIsTheDayOfTheCall() {
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val got = DueDay.of(c["args"]!!.jsonObject)?.let { DueDay.fix(c["answer"]!!.jsonPrimitive.content, it, LocalDate.parse(v["today"]!!.jsonPrimitive.content), DueDay.names(Locale.forLanguageTag(c["language"]!!.jsonPrimitive.content))) }
            assertEquals("$c", c["fixed"]?.jsonPrimitive?.content, got)
        }
    }
}
