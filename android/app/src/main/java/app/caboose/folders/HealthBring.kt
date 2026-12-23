package app.caboose.folders

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.DocumentsContract
import java.io.File
import java.security.MessageDigest

/** Pure helpers for bringing multiple health papers into a folder with SHA-256 deduplication and resume tracking. */
object HealthBring {
    data class DedupeResult(val kept: List<Int>, val skipped: Int)

    private const val DRIVE_PACKAGE = "com.google.android.apps.docs"

    fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0f])
        }
        return sb.toString()
    }

    fun sha256(file: File): String = file.inputStream().use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        val digest = md.digest()
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0f])
        }
        sb.toString()
    }

    /** True when the disclosure notice should be shown before opening the file picker. */
    fun needsNotice(seenServer: String, currentServer: String): Boolean {
        val current = currentServer.trim()
        if (current.isEmpty()) return false
        return !seenServer.trim().equals(current, ignoreCase = true)
    }

    /** Returns indices of incoming hashes not seen in [existingHashes] or earlier in [incomingHashes], plus skipped count. */
    fun dedupe(existingHashes: Set<String>, incomingHashes: List<String>): DedupeResult {
        val seen = existingHashes.toMutableSet()
        val kept = ArrayList<Int>()
        var skipped = 0
        incomingHashes.forEachIndexed { idx, hash ->
            if (seen.add(hash)) kept += idx else skipped++
        }
        return DedupeResult(kept, skipped)
    }

    /** Ids of inside paper rows with a file that have not yet been read into [toldHealth]. */
    fun unreadPaperIds(mails: List<FolderMail>, toldHealth: Set<Long>): List<Long> =
        mails.filter { it.isPaper && it.place == FolderMail.IN && it.file != 0L && FolderPapers.terms(it) && it.id !in toldHealth }
            .sortedWith(compareBy({ it.at }, { it.id }))
            .map { it.id }

    /** Best-effort check whether Google Drive's document provider or app is installed on this Android phone. */
    fun hasDriveProvider(ctx: Context): Boolean = runCatching {
        val pm = ctx.packageManager
        val installed = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(DRIVE_PACKAGE, 0)
            true
        }.getOrDefault(false)
        if (installed) return@runCatching true
        val intent = Intent(DocumentsContract.PROVIDER_INTERFACE)
        @Suppress("DEPRECATION")
        val providers = pm.queryIntentContentProviders(intent, PackageManager.MATCH_ALL)
        providers.any { it.providerInfo?.packageName == DRIVE_PACKAGE }
    }.getOrDefault(false)
}
