package app.caboose.folders

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.drive.DriveBackup
import app.caboose.drive.DriveException
import app.caboose.drive.DriveStore
import app.caboose.drive.DriveView
import app.caboose.net.told
import app.caboose.share.ChatPdf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The place for readable copies as the person knows it. [drive] needs a connection. */
data class FilingPlace(val id: String, val name: String, val drive: Boolean) {
    companion object {
        /** Where backups go, as long as it is there: the signed-in Google Drive or the picked folder. Null when there is none. */
        fun of(s: Settings, drive: DriveView?): FilingPlace? =
            if (drive != null && drive.email.isNotEmpty() && (s.backupDrive || s.backupUri.isBlank())) FilingPlace(DriveFiled.id(drive.email), "Google Drive", true)
            else if (s.backupUri.isNotBlank() && !s.backupDrive) FilingPlace("folder:${s.backupUri}", "the folder \"${folder(s.backupUri)}\"", false) else null
        fun folder(uri: String) = runCatching { Uri.decode(Uri.parse(uri).lastPathSegment.orEmpty()).substringAfterLast(':').substringAfterLast('/') }.getOrDefault("").ifBlank { "Chosen folder" }
    }
}

/** Runs the [FolderFiler] as a job of Android, which waits for a connection and goes on when the app is closed. */
object FolderFiling {
    private const val WORK = "folder-filing"
    private const val DRIVE = "drive:"
    /** Why it stopped, when it does not pass by itself. Blank while all is well. */
    val fault = MutableStateFlow("")

    fun place(ctx: Context): FilingPlace? = FilingPlace.of(Prefs.get(ctx).value, DriveStore.get(ctx).view.value)

    /** Files what is new, when there is a folder for it. */
    suspend fun soon(ctx: Context) {
        val p = place(ctx); val dao = AppDb.get(ctx).folders(); val rows = dao.allFiled()
        if (rows.none { it.gone } && (p == null || dao.allOnce().none { it.filed == p.id } && rows.isEmpty())) return
        val m = WorkManager.getInstance(ctx); val busy = withContext(Dispatchers.IO) { m.getWorkInfosForUniqueWork(WORK).get() }.any { it.state == WorkInfo.State.RUNNING }
        // One that waits is started anew, and one that runs is not torn off.
        m.enqueueUniqueWork(WORK, if (busy) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<FilingWorker>()
            .apply { if (p?.drive == true || rows.any { it.gone && it.place.startsWith(DRIVE) }) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()) }.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
    }

    internal suspend fun run(ctx: Context) {
        val p = place(ctx); val dao = AppDb.get(ctx).folders(); val temp = File(ctx.cacheDir, "filing").apply { mkdirs() }; val email = DriveStore.get(ctx).view.value?.email
        fun at(id: String): FiledPlace? = if (!id.startsWith(DRIVE)) PickedFiled(ctx, id.removePrefix("folder:")) else if (id == DRIVE + email) DriveFiled(DriveBackup.api(ctx), id.removePrefix(DRIVE)) else null
        try { withContext(Dispatchers.IO) {
            val job = coroutineContext
            fun filer(to: FiledPlace) = FolderFiler(dao, to, temp, { FolderFiles.file(ctx, it) }) { name, pieces, f -> f.outputStream().use { ChatPdf({ job.ensureActive() }).book(name, pieces, emptyList(), it) } }
            // Copies at a place that backups went to before. One that cannot be reached any more holds up nothing else.
            for (id in dao.allFiled().filter { it.gone && it.place != p?.id }.map { it.place }.distinct()) try { at(id)?.let { filer(it).sweep() } } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            p?.let { at(it.id) }?.let { filer(it).run() }
        } }
        finally { temp.deleteRecursively() }
    }
}

class FilingWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = try { FolderFiling.run(ctx); FolderFiling.fault.value = ""; Result.success() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (e is DriveException && e.fault.passing) Result.retry()
            else { FolderFiling.fault.value = if (e is DriveException) line(e) else e.told("The papers could not be saved there."); Result.failure() }
        }
    private fun line(e: DriveException) = when (e.fault) {
        app.caboose.drive.DriveFault.SignIn -> "Google no longer accepts this sign-in. Sign in again under Backup in the settings."
        app.caboose.drive.DriveFault.Full -> "Your Google storage is full."
        else -> e.message.orEmpty()
    }
}

/** A folder that the person picked for backups, on the phone or of a cloud app. */
internal class PickedFiled(private val ctx: Context, private val tree: String) : FiledPlace {
    override val id = "folder:$tree"
    private class Lost : IOException("Caboose can no longer write to the folder for backups. Choose it again in the settings."), app.caboose.net.Told
    private fun full() = IOException("no file")
    private fun root() = DocumentFile.fromTreeUri(ctx, Uri.parse(tree))?.takeIf { it.isDirectory && it.canWrite() } ?: throw Lost()

    override suspend fun dir(f: Folder, known: String?, taken: Set<String>): String {
        val root = root(); val top = root.findFile(TOP)?.takeIf { it.isDirectory } ?: root.createDirectory(TOP) ?: throw full(); val all = top.listFiles().filter { it.isDirectory }
        all.firstOrNull { it.uri.toString() == known }?.let { return known!! }
        val name = f.shown.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").trim(' ', '.').take(80).ifEmpty { "Folder" }; var n = 1
        while (true) {
            val want = if (n == 1) name else "$name ($n)"; n++
            val d = all.firstOrNull { it.name.equals(want, true) } ?: return (top.createDirectory(want) ?: throw full()).uri.toString()
            if (d.uri.toString() !in taken) return d.uri.toString()
        }
    }
    /** The folder at [ref], which is one below [tree]. */
    private fun open(ref: String): DocumentFile = root().findFile(TOP)?.listFiles()?.firstOrNull { it.uri.toString() == ref } ?: throw Lost()
    override suspend fun there(dir: String, f: Folder) = open(dir).listFiles().filter { it.isFile }.mapNotNull { d -> d.name?.let { FiledCopy(d.uri.toString(), it) } }
    override suspend fun put(dir: String, f: Folder, name: String, mime: String, mark: String, from: File, onto: String?): FiledCopy {
        val d = if (onto != null) DocumentFile.fromSingleUri(ctx, Uri.parse(onto)) else open(dir).createFile(mime, name); d ?: throw full()
        try { (ctx.contentResolver.openOutputStream(d.uri, "wt") ?: throw full()).use { o -> from.inputStream().use { it.copyTo(o) } } } catch (e: IOException) { if (onto == null) d.delete(); throw e }
        return FiledCopy(d.uri.toString(), d.name ?: name)
    }
    override suspend fun same(c: FiledCopy, mark: String, from: File, made: Boolean): Boolean {
        if (made) return true
        val d = DocumentFile.fromSingleUri(ctx, Uri.parse(c.ref)) ?: return false
        return d.length() == from.length() && ctx.contentResolver.openInputStream(d.uri)?.use { i -> FolderFiler.md5(i.readBytes()) } == FolderFiler.md5(from)
    }
    override suspend fun delete(ref: String) { DocumentFile.fromSingleUri(ctx, Uri.parse(ref))?.takeIf { it.exists() }?.delete() }
    private companion object { const val TOP = app.caboose.drive.DriveApi.PAPERS }
}
