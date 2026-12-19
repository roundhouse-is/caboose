package app.caboose.speech

import android.content.Intent

/** A release build uses the real fit and the real system recognizer. */
@Suppress("UNUSED_PARAMETER")
object EarBuild {
    fun read(intent: Intent?) {}
    fun unfit(): Boolean = false
    fun fakeWords(): String? = null
}
