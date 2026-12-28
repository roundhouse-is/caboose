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

    /** Red while the answer had the time of the call, and the card had been changed. */
    @Test fun theTimesOfAnAnswerAreThoseOfTheCard() {
        val v = Json.parseToJsonElement(javaClass.getResource("/moved-times.json")!!.readText()).jsonObject
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject })
            assertEquals("$c", c["fixed"]?.jsonPrimitive?.content, MovedTimes.fix(c["answer"]!!.jsonPrimitive.content, MovedTimes.of(c["call"]!!.jsonObject, c["ran"]!!.jsonObject)))
        for (c in v["misheard"]!!.jsonArray.map { it.jsonObject })
            assertEquals("$c", c["told"]?.jsonPrimitive?.content, MovedTimes.misheard(c["asked"]!!.jsonPrimitive.content, c["found"]!!.jsonPrimitive.content))
    }
}
