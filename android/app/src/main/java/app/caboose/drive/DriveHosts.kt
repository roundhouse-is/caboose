package app.caboose.drive

import okhttp3.HttpUrl.Companion.toHttpUrl

/** The four addresses Google Drive backup talks to. Which ones a build uses is in `DriveBuild`, which only a debug build can change. */
data class DriveHosts(val auth: String, val token: String, val api: String, val upload: String) {
    /** An upload address comes from a reply, and the access token goes with it, so it has to be on the host the upload was asked of. */
    fun ownsUpload(url: String): Boolean = runCatching { val a = url.toHttpUrl(); val b = upload.toHttpUrl(); a.scheme == b.scheme && a.host == b.host && a.port == b.port }.getOrDefault(false)

    companion object {
        val Google = DriveHosts("https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token", "https://www.googleapis.com/drive/v3", "https://www.googleapis.com/upload/drive/v3")
    }
}
