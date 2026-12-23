package app.caboose.agent

import android.content.Context
import android.content.Intent
import java.time.Instant
import java.time.LocalDate

/** Release builds have no seed. */
object TripBuild {
    const val OUTSIDE = "outside"
    const val BOARDING_ONE = "boarding_one"
    const val BOARDING_TWO = "boarding_two"
    fun today(): LocalDate = LocalDate.now()
    fun now(): Instant = Instant.now()
    fun travel(ctx: Context): String = app.caboose.place.Transitous.BASE
    fun read(intent: Intent): Pair<String, String?>? = null
    fun apply(ctx: Context, mode: String, theme: String?): Long = 0L
}
