package app.caboose.computer

/**
 * With it the person picks a file that the computer found: face, finger or PIN are asked for each time, and the computer gets a signature that is
 * good for that file alone. See [ContractRules.pickText].
 */
interface PickKey {
    /** The public half as the computer takes it, made at the first time. Null when this phone has no screen lock. */
    suspend fun public(): String?
    /** Null when the person did not confirm it. [file] and [from] are what they read. */
    suspend fun sign(text: String, file: String, from: String): String?
}
