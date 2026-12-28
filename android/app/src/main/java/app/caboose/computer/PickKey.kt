package app.caboose.computer

/**
 * With it the person picks a file that the computer found: each one gets a signature that is good for that file alone and only once,
 * and face, finger or PIN hold for a few minutes, see [PickUnlock]. See [ContractRules.pickText]. Each computer has its own, so no two of them can tell by it that they know the same phone,
 * and it goes with its computer.
 */
interface PickKey {
    /** The public half as the computer takes it, made at the first time. Null when this phone has no screen lock. */
    suspend fun public(computer: ComputerId): String?
    /** What there is of it already, and none is made. Null when that cannot be told now. */
    suspend fun kept(computer: ComputerId): Kept?
    /** [key] is null when there is none. */
    data class Kept(val key: String?)
    /** Null when the person did not confirm it. [reads] is what they read, see [ComputerPageWords.confirm]. */
    suspend fun sign(text: String, computer: ComputerId, reads: ComputerPageWords.Line): String?
}

/** One unlock holds for some minutes, whichever file or computer it was for. The key itself opens no longer than that. */
class PickUnlock(private val now: () -> Long) {
    private var at: Long? = null
    /** [ask] asks the person. [sign] is null when the key does not open. */
    suspend fun sign(ask: suspend () -> Boolean, sign: suspend () -> String?): String? {
        if (at?.let { now() - it in 0 until HOLDS_MS } == true) sign()?.let { return it }
        at = null
        if (!ask()) return null
        at = now()
        return sign()
    }
    companion object { const val HOLDS_MS = 5 * 60_000L }
}
