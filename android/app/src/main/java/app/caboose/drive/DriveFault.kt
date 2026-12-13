package app.caboose.drive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException

/** Why Drive did not do what was asked. [passing]: worth another try without the user. */
enum class DriveFault(val passing: Boolean = false) { Offline(true), Busy(true), SignIn, ApiOff, Full, Gone, Damaged, Refused }

/** The message is shown to the user, and holds no token, file name or response body. */
class DriveException(val fault: DriveFault, line: String = DriveErrors.line(fault)) : IOException(line)

object DriveErrors {
    fun line(f: DriveFault): String = when (f) {
        DriveFault.Offline -> "Google Drive cannot be reached. Check the network, then try again."
        DriveFault.Busy -> "Google Drive is busy. Try again in a few minutes."
        DriveFault.SignIn -> "Google no longer accepts this sign-in. Sign in again. The backups in your Drive are still there."
        DriveFault.ApiOff -> "The Google Drive API is switched off in the Google Cloud project behind this sign-in. Whoever runs that project has to switch it on. Nothing is wrong with your phone or your account."
        DriveFault.Full -> "Your Google storage is full, so this backup was not saved. Backups already in your Drive are untouched. Free up space in your Google account, or back up without images and files."
        DriveFault.Gone -> "That backup is no longer in your Drive."
        DriveFault.Damaged -> "The file did not arrive whole. Try again."
        DriveFault.Refused -> "Google Drive refused the request."
    }

    const val NO_SCOPE = "This sign-in does not allow Caboose to save files in Drive. Sign in again and leave the Drive permission ticked."

    private val off = setOf("accessNotConfigured", "SERVICE_DISABLED")
    private val full = setOf("storageQuotaExceeded")
    private val busy = setOf("rateLimitExceeded", "userRateLimitExceeded", "dailyLimitExceeded", "quotaExceeded", "backendError", "RATE_LIMIT_EXCEEDED")
    private val scope = setOf("insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT")

    /** Google names the cause in `error.errors[].reason`, in `error.details[].reason`, or in both. */
    fun reasons(body: String): Set<String> {
        val e = runCatching { Json.parseToJsonElement(body).jsonObject["error"] as? JsonObject }.getOrNull() ?: return emptySet()
        fun of(list: JsonElement?) = (list as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("reason")?.let { r -> runCatching { r.jsonPrimitive.contentOrNull }.getOrNull() } }
        return (of(e["errors"]) + of(e["details"])).toSet()
    }

    fun of(code: Int, body: String): DriveException {
        val why = reasons(body)
        return when {
            code == 401 -> DriveException(DriveFault.SignIn)
            why.any { it in off } -> DriveException(DriveFault.ApiOff)
            why.any { it in full } || code == 507 -> DriveException(DriveFault.Full)
            why.any { it in scope } -> DriveException(DriveFault.SignIn, NO_SCOPE)
            "domainPolicy" in why -> DriveException(DriveFault.Refused, "Your organisation does not allow Caboose to use Google Drive. Use another account or a folder.")
            why.any { it in busy } || code == 408 || code == 429 || code >= 500 -> DriveException(DriveFault.Busy)
            code == 404 || code == 410 -> DriveException(DriveFault.Gone)
            else -> DriveException(DriveFault.Refused, "Google Drive refused the request ($code).")
        }
    }
}
