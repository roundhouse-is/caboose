package app.caboose.speech

import android.content.Intent

/** Debug builds only: launch extras that pretend this phone cannot fit Parakeet, and fake its system recognizer. */
object EarBuild {
    @Volatile private var unfit = false
    @Volatile private var words: String? = null

    /** Reads `ear_unfit` and `system_ear_words` from a launch intent. A missing extra clears its earlier value. */
    fun read(intent: Intent?) {
        unfit = intent?.getBooleanExtra("ear_unfit", false) == true
        words = intent?.getStringExtra("system_ear_words")?.takeIf { it.isNotBlank() }
    }

    fun unfit(): Boolean = unfit
    fun fakeWords(): String? = words
}
