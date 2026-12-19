package app.caboose.speech

import android.content.Intent

/** A release build uses the real fit and the real system recognizer, and has no stand-in for the hearing model or the phone. */
@Suppress("UNUSED_PARAMETER")
object EarBuild {
    const val version = 0
    fun read(intent: Intent?) {}
    fun unfit(): Boolean = false
    fun fakeWords(): String? = null
    fun systemEarNone(): Boolean = false
    fun why(real: String?): String? = real
    fun base(real: String): String = real
    fun model(real: List<EarFile>): List<EarFile> = real
    val active get() = false
    val startFails get() = false
    fun heard(): String = ""
}
