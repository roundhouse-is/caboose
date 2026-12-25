package app.caboose.computer

/**
 * With it the person picks a file that the computer found: face, finger or PIN are asked for each time, and the computer gets a signature that is
 * good for that file alone. See [ContractRules.pickText]. Each computer has its own, so no two of them can tell by it that they know the same phone,
 * and it goes with its computer.
 */
interface PickKey {
    /** The public half as the computer takes it, made at the first time. Null when this phone has no screen lock. */
    suspend fun public(computer: ComputerId): String?
    /** Null when the person did not confirm it. [reads] is what they read, see [ComputerPageWords.confirm]. */
    suspend fun sign(text: String, computer: ComputerId, reads: ComputerPageWords.Line): String?
}
