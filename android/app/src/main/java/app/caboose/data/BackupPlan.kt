package app.caboose.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** When backups are made by themselves, and what is said about it. Pure, so the rules can be tested. */
object BackupPlan {
    const val OFF = "off"
    /** What holds for somebody who never chose, as soon as there is a place to write to. */
    private const val USUAL = "weekly"

    /** off, daily, weekly or monthly. */
    fun every(s: Settings): String = s.backupFreq.ifEmpty { USUAL }

    /**
     * Earlier versions wrote "off" for everybody. It was a choice only where there has been a place for backups, because the choice was not shown
     * before that. Where it could be one, it stays.
     */
    fun chosen(old: String?, hadPlace: Boolean): String = if (old == null || (old == OFF && !hadPlace)) "" else old

    /** A locked backup is never written without its key, so there is nothing to make until there is one. One that only does not open now is there. */
    fun needsKey(s: Settings): Boolean = s.backupEncrypt && s.backupPass.isEmpty() && s.passShut != Opened.NotNow

    /** Whether the phone makes them by itself. One that worked before is still tried without its key, so that the person is told that it fails. */
    fun runs(s: Settings): Boolean = s.backupPlace && every(s) != OFF && !(needsKey(s) && s.lastBackup == 0L)

    /** In one line, when they are made. */
    fun line(s: Settings): String = when (val e = every(s)) {
        OFF -> "Only when you tap Back up now."
        else -> (when (e) { "daily" -> "Every day"; "monthly" -> "Every month"; else -> "Every week" }) + (if (s.backupWifiOnly) ", on Wi-Fi and while the phone is charging." else ", while the phone is charging.")
    }

    fun day(at: Long): String = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(at))

    /** Whether the last ones that should have been made by themselves were not. */
    fun fails(s: Settings): Boolean = s.backupFailedAt > 0 && s.backupPlace && every(s) != OFF

    /** What keeps them from being made, null when nothing does. */
    fun trouble(s: Settings): String? = when {
        fails(s) -> "Backups have failed since ${day(s.backupFailedAt)}. ${s.backupFault}".trim()
        s.backupPlace && s.backupEncrypt && s.passShut != null -> s.passWords()
        s.backupPlace && every(s) != OFF && needsKey(s) -> "Set a passphrase, and Caboose makes the first one by itself."
        else -> null
    }

    /** [trouble] in a word or two, for the head of the section. */
    fun state(s: Settings): String? = when { fails(s) || trouble(s) != null && !needsKey(s) -> "Not working"; trouble(s) != null -> "Needs a passphrase"; else -> null }

    /** Which files of a folder go: those this phone wrote, past the newest [keep]. Another phone may keep its own there, and an old one may hold what is not on this phone yet. */
    fun old(there: List<String>, mine: Collection<String>, keep: Int): List<String> = there.filter { it in mine }.sortedDescending().drop(keep)
}
