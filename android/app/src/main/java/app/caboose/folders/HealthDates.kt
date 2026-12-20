package app.caboose.folders

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Concise folder dates in the app language: Mon 21 Dec and 20 Dec. Pure. */
object HealthDates {
    private val briefFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun brief(d: LocalDate): String = d.format(briefFmt)
    fun day(d: LocalDate): String = d.format(dayFmt)
}
