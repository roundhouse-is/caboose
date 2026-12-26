package app.caboose.computer

import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.webkit.MimeTypeMap
import app.caboose.data.ChatFiles
import app.caboose.data.StoredFile
import app.caboose.docs.DocOffice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** What holds for a file that comes from a computer. The iPhone app has the same rules, held by `computer/files.json`. */
object ComputerFileRules {
    /** On mobile data a file with more than this is asked about first. */
    const val LARGE = 20L shl 20
    /** What stays free on the phone beside the file. */
    const val SPARE = 20L shl 20
    /** The most of a text that is shown. */
    const val SHOWN = 200_000
    /** In bytes. Most systems end at 255, and a number may come behind the name. */
    private const val LONGEST = 200

    enum class Kind { Picture, Pdf, Text, /** Nothing in the app shows it. */ Other }

    /** The name of a file on this phone: the last part of what the computer said, as it is but for what leads elsewhere, cannot be seen or turns it around. A dot at its beginning stays. */
    fun name(given: String): String {
        // Cleaned first, because a sign that nobody sees can stand between the others.
        val last = ComputerText.clean(given, given.length + 1).split('/', '\\').lastOrNull { it.isNotBlank() }.orEmpty()
        val lead = last.codePoints().toArray().takeWhile { isNothing(it) }.sumOf { Character.charCount(it) }
        val clean = last.drop(lead)
        // Of dots alone a name is a folder, or looks like one.
        if (clean.codePoints().allMatch { it == '.'.code || isNothing(it) }) return "File"
        if (size(clean) <= LONGEST) return clean
        val end = ending(clean)
        val out = StringBuilder(); var room = LONGEST - size(end) - size("…")
        for (c in clean.dropLast(end.length).codePoints()) { val one = String(Character.toChars(c)); room -= size(one); if (room < 0) break; out.append(one) }
        return out.trimEnd().toString() + "…" + end
    }
    private fun isNothing(c: Int) = c == ' '.code || c == 0x200C || c == 0x200D || Character.getType(c) in MARKS
    /** They belong to the letter before them, and at the beginning of a name that is the "/" of its path. */
    private val MARKS = listOf(Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK).map { it.toInt() }
    private fun size(s: String) = s.toByteArray().size

    /** Where [name] lies in [folder]. It throws when that is anywhere else, so nothing is written or deleted there, whatever the name holds. */
    fun place(name: String, folder: File): File {
        val to = File(folder, name)
        if (to.canonicalFile.parentFile != folder.canonicalFile) throw IOException("It leads elsewhere.")
        return to
    }

    /** With its dot, or empty. Counted in signs as on the iPhone, because some take two places here. */
    private fun ending(name: String) = name.lastIndexOf('.').let { i -> if (i > 0 && name.codePointCount(i, name.length) in 2..11) name.substring(i) else "" }

    /** [name] with a number when there is one of that name already. */
    fun unique(name: String, taken: Collection<String>): String {
        val low = taken.map { it.lowercase() }.toSet(); val end = ending(name)
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name.dropLast(end.length)} ($it)$end" }.first { it.lowercase() !in low }
    }

    /** By what is in it, because the ending is only a part of the name. [head] is the beginning of the file. */
    fun kind(head: ByteArray): Kind {
        fun at(i: Int, s: String) = head.size >= i + s.length && s.indices.all { head[i + it].toInt() and 0xff == s[it].code }
        return when {
            at(0, "%PDF-") -> Kind.Pdf
            at(0, "ÿØÿ") || at(0, "\u0089PNG\r\n\u001a\n") || at(0, "GIF8") || at(0, "RIFF") && at(8, "WEBP") -> Kind.Picture
            at(4, "ftyp") && listOf("heic", "heix", "mif1", "msf1", "avif").any { at(8, it) } -> Kind.Picture
            at(0, "{\\rtf") -> Kind.Other
            at(0, "ÿþ") || at(0, "þÿ") -> Kind.Text
            head.none { it in 0..8 || it in 14..31 && it.toInt() != 27 || it.toInt() == 127 } -> Kind.Text
            else -> Kind.Other
        }
    }

    /** The words of a text of which [bytes] are the beginning. When it was [cut], half a letter at the end goes. */
    fun text(bytes: ByteArray, cut: Boolean): String {
        if (!cut) return DocOffice.decode(bytes)
        val wide = bytes.size > 1 && (bytes[0].toInt() and 0xff) + (bytes[1].toInt() and 0xff) == 0x1fd
        if (wide) return DocOffice.decode(bytes.copyOf(bytes.size / 2 * 2))
        var end = bytes.size
        while (end > 0 && bytes.size - end < 3 && bytes[end - 1].toInt() and 0xc0 == 0x80) end--
        if (end > 0 && bytes[end - 1].toInt() and 0xc0 == 0xc0) end--
        return DocOffice.decode(bytes.copyOf(end))
    }
}

/**
 * One file of a computer on its way to this phone, for as long as its page is open. Nothing is shown before all of it is here and fits the sum that
 * the computer named. A part stays while the page is open, and goes on only when the file there is still the same.
 */
class ComputerFetch(
    private val item: ComputerItem,
    private val ask: suspend () -> ComputerDesk.Said,
    private val bytes: suspend (parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit) -> ComputerDesk.Said,
    private val have: suspend (ComputerId) -> Unit,
    /** Of this file alone. It goes with the page. */
    private val dir: File,
    private val free: () -> Long,
    private val mobile: () -> Boolean,
    /** Whether the app can really open the picture. */
    private val opens: (File) -> Boolean = { true },
    /** Whether the computer paused, asked when the bytes end too early. */
    private val paused: suspend () -> ComputerDesk.Said.Paused? = { null },
    /** Whether [ask] may ask the person for face, finger or PIN. It does so only after a tap or a pause, because that alone puts the page to the front again. */
    private val confirms: Boolean = false,
) {
    sealed interface Step {
        data object Asking : Step
        /** It is large, this phone is on mobile data, and the person has not said yes. */
        data class Mobile(val bytes: Long) : Step
        data class Going(val done: Long, val total: Long) : Step
        data class Here(val file: File, val kind: ComputerFileRules.Kind, val bytes: Long) : Step
        data class Not(val why: Why) : Step
    }
    sealed interface Why {
        /** The computer said so, or did not say anything. */
        data class There(val said: ComputerDesk.Said) : Why
        data class BrokeOff(val done: Long, val total: Long) : Why
        data class NoSpaceHere(val bytes: Long) : Why
        data object Damaged : Why
        /** This phone could not write it down, and not for want of space. */
        data object NotWritten : Why
        val again get() = this !is There || said.again
    }

    val name = ComputerFileRules.name(item.name)
    private val steps = MutableStateFlow<Step>(Step.Asking)
    val step: StateFlow<Step> = steps
    private val one = Mutex()
    private var agreed = false
    /** The app came to the front while it runs. */
    @Volatile private var returned = false
    private var parcel: ComputerParcel? = null
    /** The file that the part belongs to. */
    private var sum = ""
    /** The size of that file, and until the computer named it the one in the list. */
    private var total = item.bytes
    private val part = File(dir, "part")
    /** Whether the computer may still be asked for the file, see [confirms]. */
    private var mayAsk = true
    private val goesOn get() = !confirms || parcel != null

    /** Begins, or goes on from where it is. A second tap while it runs does nothing. [mobileToo]: the person said yes to mobile data. */
    suspend fun go(mobileToo: Boolean = false) = run(mobileToo, tapped = true)
    private suspend fun run(mobileToo: Boolean, tapped: Boolean) = withContext(Dispatchers.IO) {
        var asks = tapped || !confirms
        do {
            if (!one.tryLock()) return@withContext
            try { mayAsk = asks; asks = !confirms; once(mobileToo) } finally { one.unlock() }
        } while (returned && lost && goesOn)
    }
    private suspend fun once(mobileToo: Boolean) {
        returned = false
        if (mobileToo) agreed = true
        if (steps.value is Step.Here) return
        steps.value = try { fetch() } catch (e: NotKept) { if (free() < ComputerFileRules.SPARE) Step.Not(Why.NoSpaceHere(parcel?.bytes ?: item.bytes)) else Step.Not(Why.NotWritten) }
        if (steps.value is Step.Here) parcel?.let { have(it.parcel) }
    }
    private val said get() = ((steps.value as? Step.Not)?.why as? Why.There)?.said
    /** It ended with the connection, perhaps before the first byte, while the computer was still reading the file. */
    private val lost get() = (steps.value as? Step.Not)?.why is Why.BrokeOff || said == ComputerDesk.Said.NotReached

    /**
     * The app is in front again, a new line began, or a pause is over. What ended with the connection in the meantime goes on by itself. The phone
     * can hear of the break only after this. The end of a pause comes once, so it may ask for the person, see [confirms].
     */
    suspend fun back(pauseOver: Boolean = false) {
        returned = true
        val paused = said is ComputerDesk.Said.Paused
        if (if (paused) goesOn || pauseOver else goesOn && lost) run(mobileToo = false, tapped = paused && pauseOver)
    }

    /** The page is left. Nothing of it stays, but for what was kept. */
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) { one.withLock { dir.deleteRecursively() } }

    /** The disk of this phone, and never the line. */
    private class NotKept : RuntimeException()
    /** The computer sends more than it said. */
    private class TooMuch : RuntimeException()
    private inline fun <T> disk(f: () -> T): T = try { f() } catch (_: IOException) { throw NotKept() }

    private suspend fun fetch(): Step {
        var anew = true
        while (true) {
            val p = parcel ?: run {
                steps.value = if (part.length() == 0L) Step.Asking else Step.Going(minOf(part.length(), total), total)
                // The computer reads all of a file before it answers, so the size in the list spares a person that wait.
                if (free() < item.bytes - part.length() + ComputerFileRules.SPARE) return Step.Not(Why.NoSpaceHere(item.bytes))
                mayAsk = !confirms
                val said = ask()
                val new = (said as? ComputerDesk.Said.Ready)?.parcel ?: return not(said, total)
                if (new.sha256 != sum) { part.delete(); sum = new.sha256 }
                new.also { parcel = it; total = it.bytes }
            }
            var here = part.length()
            // First, because nobody is asked about a file that has no room here.
            if (free() < p.bytes - here + ComputerFileRules.SPARE) return Step.Not(Why.NoSpaceHere(p.bytes))
            if (p.bytes - here > ComputerFileRules.LARGE && !agreed && mobile()) return Step.Mobile(p.bytes - here)
            steps.value = Step.Going(here, p.bytes)
            disk { dir.mkdirs(); part.createNewFile() }
            if (here < p.bytes) {
                val out = disk { FileOutputStream(part, true) }
                val said = try {
                    bytes(p.parcel, here) { b ->
                        // More than it said is not the file that it named, and nothing of the rest is waited for.
                        if (b.size > p.bytes - here) throw TooMuch()
                        disk { out.write(b) }
                        here += b.size
                        steps.value = Step.Going(here, p.bytes)
                    }
                } catch (_: TooMuch) { null } finally { runCatching { out.close() } }
                if (said == null) return damaged()
                if (said == ComputerDesk.Said.NotThere && anew) { anew = false; parcel = null; if (mayAsk) continue; return not(ComputerDesk.Said.NotReached, p.bytes) }
                if (said != ComputerDesk.Said.Done) return not(said, p.bytes)
                if (here < p.bytes) return not(ComputerDesk.Said.NotReached, p.bytes)
            }
            if (part.length() != p.bytes || !sum(part).equals(p.sha256, ignoreCase = true)) return damaged()
            val file = disk { val own = File(dir, "file"); ComputerFileRules.place(name, own).also { own.mkdirs(); if (!part.renameTo(it)) throw IOException("not moved") } }
            val kind = ComputerFileRules.kind(disk { head(file, 4096) })
            return Step.Here(file, if (kind == ComputerFileRules.Kind.Picture && !opens(file)) ComputerFileRules.Kind.Other else kind, p.bytes)
        }
    }

    private fun damaged(): Step { part.delete(); parcel = null; sum = ""; return Step.Not(Why.Damaged) }

    private suspend fun not(said: ComputerDesk.Said, total: Long): Step {
        val cut = said == ComputerDesk.Said.NotReached && part.length() > 0
        val pause = said as? ComputerDesk.Said.Paused ?: if (cut) paused() else null
        // The computer keeps the parcel over a pause, so what is here stays, as after a lost line. The sum at the end proves that both parts belong together.
        if (pause != null) return Step.Not(Why.There(pause))
        return Step.Not(if (cut) Why.BrokeOff(part.length(), total) else Why.There(said))
    }

    private fun sum(f: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        disk { f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; sha.update(b, 0, n) } } }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private fun folder(ctx: Context) = File(ctx.cacheDir, "computer")
        /** What an app that was ended in the middle left behind. */
        fun clear(ctx: Context) { folder(ctx).deleteRecursively() }

        fun head(f: File, most: Int): ByteArray = f.inputStream().use { i ->
            val b = ByteArray(minOf(f.length(), most.toLong()).toInt()); var n = 0
            while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }
            b.copyOf(n)
        }

        fun of(ctx: Context, desk: ComputerDesk, folder: ComputerId, item: ComputerItem) = of(ctx, desk, item) { desk.open(folder, item.path) }
        /** One that was found anywhere with [words]. Each time that the computer is asked for it, it is signed for anew. */
        fun of(ctx: Context, desk: ComputerDesk, computer: ComputerId, words: String, list: ComputerId, file: ComputerFoundFile, key: PickKey, from: String): ComputerFetch {
            val pick = desk.Pick(words, list, file, { key.public(computer) }) { key.sign(it, computer, ComputerPageWords.confirm(file, from)) }
            return of(ctx, desk, ComputerItem(file.name, file.name, null, file.bytes, file.changed), confirms = true, pick::take)
        }
        private fun of(ctx: Context, desk: ComputerDesk, item: ComputerItem, confirms: Boolean = false, ask: suspend () -> ComputerDesk.Said) = ComputerFetch(item, ask, desk::bytes, desk::have,
            File(folder(ctx), "${System.nanoTime()}"), { ComputerBuild.free ?: ctx.cacheDir.usableSpace }, { ComputerBuild.mobile ?: ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered },
            { f -> BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(f.path, this) }.outWidth > 0 }, desk::paused, confirms)
    }
}

/** A file of a computer that the person kept. It is theirs then, and stays when the computer is disconnected. */
object ComputerKept {
    fun mime(name: String, kind: ComputerFileRules.Kind): String {
        val known = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        return when (kind) {
            ComputerFileRules.Kind.Pdf -> "application/pdf"
            ComputerFileRules.Kind.Picture -> known?.takeIf { it.startsWith("image/") } ?: "image/*"
            ComputerFileRules.Kind.Text -> known?.takeIf { it.startsWith("text/") || it == "application/json" || it == "application/xml" } ?: "text/plain"
            ComputerFileRules.Kind.Other -> known?.takeUnless { it.startsWith("image/") } ?: "application/octet-stream"
        }
    }

    /** Puts a copy into Files. [from] is the line under it there. Nothing of it stays when that fails. */
    suspend fun keep(file: File, name: String, mime: String, from: String, media: File, names: suspend () -> List<String>, add: suspend (StoredFile) -> Unit): Unit = withContext(NonCancellable + Dispatchers.IO) {
        ChatFiles.lock.withLock {
            val end = name.substringAfterLast('.', "").lowercase().takeIf { e -> e.length in 1..10 && e.all { it in 'a'..'z' || it in '0'..'9' } } ?: "bin"
            media.mkdirs()
            val to = File(media, "computer_${System.nanoTime()}.$end")
            try {
                file.copyTo(to)
                add(StoredFile(path = to.path, name = ComputerFileRules.unique(name, names()), mime = mime, size = to.length(), source = from, createdAt = System.currentTimeMillis()))
            } catch (e: Throwable) { to.delete(); throw e }
        }
    }
}
