package app.caboose.speech

import android.content.Intent
import java.security.MessageDigest

/**
 * Debug builds only: launch extras that stand in for the hearing model and the phone it runs on, for tests and screens on an emulator.
 * `ear_fit` is `ok`, `memory` or `chip`, `ear_unfit` pretends the phone is below memory, `ear_url` is the folder of a stand-in model
 * with one file, `words.txt`, whose content is [words], `ear_fail_start` makes the stand-in fail to start after its download, and
 * `system_ear_words` fakes the phone's own speech recognizer, and `system_ear_none` fakes that it has none.
 */
object EarBuild {
    const val words = "How long is the platform?"
    private val bytes = words.toByteArray()
    private val sha = EarFiles.hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    @Volatile var version = 0; private set
    @Volatile private var unfitFlag = false
    @Volatile private var wordsFake: String? = null
    @Volatile private var noSystem = false
    @Volatile private var fitMode: String? = null
    @Volatile private var modelBase: String? = null
    @Volatile private var fail = false

    fun read(intent: Intent?) {
        val nextUnfit = intent?.getBooleanExtra("ear_unfit", false) == true
        val nextWords = intent?.getStringExtra("system_ear_words")?.takeIf { it.isNotBlank() }
        val nextNoSystem = intent?.getBooleanExtra("system_ear_none", false) == true || intent?.getStringExtra("system_ear_none") == "true"
        val nextFit = intent?.getStringExtra("ear_fit")?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val nextBase = intent?.getStringExtra("ear_url")?.trim()?.takeIf { it.isNotBlank() }?.let { if (it.endsWith("/")) it else "$it/" }
        val nextFail = intent?.getBooleanExtra("ear_fail_start", false) == true || intent?.getStringExtra("ear_fail_start") == "true"
        unfitFlag = nextUnfit
        wordsFake = nextWords
        noSystem = nextNoSystem
        if (fitMode == nextFit && modelBase == nextBase && fail == nextFail) return
        fitMode = nextFit; modelBase = nextBase; fail = nextFail
        version++
    }

    fun unfit(): Boolean = unfitFlag || fitMode == "memory"
    fun fakeWords(): String? = wordsFake
    fun systemEarNone(): Boolean = noSystem
    fun why(real: String?): String? = when (fitMode) {
        "ok" -> null
        "memory" -> EarFit.MEMORY
        "chip" -> EarFit.CHIP
        else -> if (unfitFlag) EarFit.MEMORY else real
    }
    fun base(real: String): String = modelBase ?: real
    fun model(real: List<EarFile>): List<EarFile> = modelBase?.let { listOf(EarFile("words.txt", bytes.size.toLong(), sha)) } ?: real
    val active get() = modelBase != null
    val startFails get() = fail
    fun heard(): String = words
}
