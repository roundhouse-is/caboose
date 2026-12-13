package app.caboose.drive

import app.caboose.net.told
import android.content.Context
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.caboose.data.Backup
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Http
import app.caboose.work.BackupWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest

/** Puts one packed file into the Drive and tidies up after it. Needs no Android, so the order of the steps can be tested. */
class DriveKeeper(private val api: DriveApi, private val store: DriveStore, private val device: String) {
    /** Sends [file], goes on with an upload that was begun before, and deletes older backups only once the new one is whole. */
    suspend fun keep(file: File, what: DriveUpload, folder: String, progress: (Long) -> Unit = {}): DriveBackupFile {
        var up = what
        val phone = store.phone()
        suspend fun begin() { up = up.copy(session = api.begin(folder, up.name, up.size, up.at, device, phone)); store.putUpload(up) }
        var fresh = up.session.isEmpty()
        if (fresh) begin()
        val sent = try { api.upload(up.session, file, fresh, progress) } catch (e: DriveException) {
            if (e.fault != DriveFault.Gone || fresh) throw e
            fresh = true; begin(); api.upload(up.session, file, true, progress)
        }
        val there = if (sent.md5.isEmpty() || sent.size == 0L) api.get(sent.id) else sent
        store.putUpload(null)
        if (there.size != up.size || there.md5 != up.md5) { runCatching { api.delete(there.id) }; throw DriveException(DriveFault.Damaged) }
        // The backup is safe. One that could not be deleted now is looked at again next time.
        try { old(api.backups(), there, phone).forEach { api.delete(it.id) } } catch (_: DriveException) {}
        return there
    }

    companion object {
        /** What goes after [kept] was saved: this phone's backups past the newest [Backup.KEEP]. Those of another phone stay. */
        fun old(all: List<DriveBackupFile>, kept: DriveBackupFile, phone: String): List<DriveBackupFile> =
            (all.filter { it.phone == phone && it.id != kept.id }.sortedByDescending { it.at }).drop(Backup.KEEP - 1)
    }
}

/** Backups to Google Drive, started by hand or by the schedule, and the way back. */
object DriveBackup {
    sealed interface Status {
        data object Idle : Status
        /** Asking Google before the work of making a backup. */
        data object Checking : Status
        data object Packing : Status
        data class Sending(val percent: Int) : Status
        data class Failed(val line: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    private val lock = Mutex()

    private const val HOUR = 3_600_000L
    const val PLACE = "Google Drive"

    fun api(ctx: Context): DriveApi {
        val hosts = DriveBuild.hosts(ctx)
        val tokens = DriveTokens(DriveStore.get(ctx), Http.client, hosts)
        return DriveApi(Http.client, hosts, tokens::get)
    }

    private fun packed(ctx: Context) = File(ctx.noBackupFilesDir, "backup/drive.cbk")

    /** The settings a file was made with. One made before a change of passphrase, encryption or account is not sent. */
    fun print(s: Settings, email: String): String =
        MessageDigest.getInstance("SHA-256").digest(listOf(s.backupEncrypt, s.backupMedia, if (s.backupEncrypt) s.backupPass else "", email).joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }

    /** Whether an upload that stopped can go on. By hand the user wants what is on the phone now, so only a try that just failed counts. */
    fun goesOn(u: DriveUpload, length: Long, print: String, byHand: Boolean, now: Long): Boolean =
        u.session.isNotEmpty() && length == u.size && u.print == print && now - u.at in 0..(if (byHand) HOUR else 24 * HOUR)

    /** Starts a backup that goes on when the user leaves the screen. */
    fun now(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("backup-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().setInputData(workDataOf("now" to true)).build())
    }

    suspend fun run(ctx: Context, byHand: Boolean) = lock.withLock {
        try {
            _status.value = Status.Checking
            val prefs = Prefs.get(ctx); val store = DriveStore.get(ctx); val s = prefs.value
            // Before anything is asked of Google: a refusal must not depend on the network.
            Backup.requireKey(s.backupEncrypt, s.backupPass)
            val api = api(ctx)
            val folder = api.folder()
            val email = store.account()?.email.orEmpty()
            val file = packed(ctx)
            val print = print(s, email)
            val going = store.upload()?.takeIf { goesOn(it, file.length(), print, byHand, System.currentTimeMillis()) } ?: run {
                store.putUpload(null); _status.value = Status.Packing
                val at = System.currentTimeMillis()
                val header = Backup.build(ctx, if (s.backupEncrypt) s.backupPass else null, file)
                DriveUpload(name = Backup.name(at), size = file.length(), md5 = DriveApi.md5(file), at = at, counts = header.counts(), print = print)
            }
            _status.value = Status.Sending(0)
            DriveKeeper(api, store, Build.MODEL ?: "").keep(file, going, folder) { _status.value = Status.Sending((it * 100 / going.size.coerceAtLeast(1)).toInt()) }
            file.delete()
            Backup.saved(ctx, Backup.Saved(going.name, going.size, going.counts), PLACE, going.at)
            _status.value = Status.Idle
        } catch (e: kotlinx.coroutines.CancellationException) {
            _status.value = Status.Idle; throw e
        } catch (e: Exception) {
            val store = DriveStore.get(ctx)
            // Only a fault that passes by itself is worth keeping the file for.
            val waits = store.upload() != null && (e as? DriveException)?.fault?.passing == true
            if (!waits) { store.putUpload(null); packed(ctx).delete() }
            _status.value = Status.Failed(e.told("The backup was not saved. Try again.") + if (waits) " What was sent so far is kept, and the next try goes on from there." else "")
            throw e
        }
    }

    fun clearStatus() { if (_status.value is Status.Failed) _status.value = Status.Idle }

    /** Fetches a backup into the place a file to restore waits in. */
    suspend fun fetch(ctx: Context, f: DriveBackupFile, progress: (Int) -> Unit): File =
        Backup.incoming(ctx).also { to -> api(ctx).download(f, to) { progress((it * 100 / f.size.coerceAtLeast(1)).toInt()) } }

    /** Forgets the sign-in on this phone. Nothing is revoked at Google, see [DriveAuth], and the backups stay. */
    fun disconnect(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork("backup-now")
        DriveStore.get(ctx).remove(); packed(ctx).delete(); clearStatus()
        Prefs.get(ctx).update { it.copy(backupDrive = false) }
        app.caboose.work.Scheduler.scheduleBackup(ctx)
    }
}
