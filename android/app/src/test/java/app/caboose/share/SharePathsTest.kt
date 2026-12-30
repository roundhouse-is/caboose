package app.caboose.share

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.TempChat
import app.caboose.audio.AudioStore
import app.caboose.folders.FolderFiles
import app.caboose.skills.SkillsVm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** FileProvider keeps the folders it read for the life of the process, and each Robolectric test has a data folder of its own. */
internal fun forgetProviderPaths() {
    val kept = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
    synchronized(kept) { kept.clear() }
}

/**
 * Every folder that the app hands a file from to another app must be in file_paths.xml, or FileProvider throws and the
 * button does nothing. Asking the provider for each one here makes a renamed or new folder fail the build.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SharePathsTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()

    @Before fun fresh() = forgetProviderPaths()

    /** The folders that a file is handed on from, made if they are not there yet. A temporary chat keeps its files under [TempChat]'s root. */
    private fun folders(): List<File> {
        val temp = File(ctx.cacheDir, "temp/c1")
        return listOf(
            ShareFiles.folder(ctx, null),
            ShareFiles.folder(ctx, File(temp, "out")),
            temp,
            File(temp, TempChat.CAMERA),
            File(ctx.cacheDir, "out"),
            AudioStore.file(ctx, "read").parentFile!!,
            File(ctx.cacheDir, "camera"),
            File(ctx.cacheDir, SkillsVm.EXPORT_DIR),
            FolderFiles.dir(ctx),
        ).onEach { it.mkdirs() }
    }

    @Test fun everyFolderThatIsHandedOnHasAPathInTheProvider() {
        val authority = ctx.packageName + ".files"
        for (dir in folders()) {
            val f = File(dir, "a file to hand on.pdf").apply { writeText("x") }
            // It throws IllegalArgumentException for a folder that file_paths.xml does not list.
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, authority, f)
            assertEquals(authority, uri.authority)
        }
    }

    /** Folders and files of the app that no other app ever gets. Hand a file on from one of them and it goes from here into file_paths.xml. */
    private val stay = setOf(
        "cacheDir/bills", "cacheDir/boarding-codes", "cacheDir/computer", "cacheDir/explain-covered", "cacheDir/filing", "cacheDir/folder-pages-", "cacheDir/mail-files",
        "cacheDir/packing", "cacheDir/paper-marks", "cacheDir/pdf", "cacheDir/phone_voice", "cacheDir/restore-media", "cacheDir/restore.cbk",
        "cacheDir/share-", "cacheDir/share-bill-", "cacheDir/share-doc-", "cacheDir/share-form-", "cacheDir/share-full-",
        "filesDir/parcels",
    )

    /**
     * The folders come from the code here, not from a list: each place below cacheDir or filesDir that the source names is one
     * the provider lists, or one named in [stay]. So a folder that is new, renamed or gone from file_paths.xml fails.
     */
    @Test fun everyFolderThatTheCodeNamesIsListedOrStaysInTheApp() {
        val named = foldersInTheSource()
        assertTrue("the search finds the share folder: ${named.keys}", "cacheDir/${ShareFiles.FOLDER}" in named)
        val shut = named.filterKeys { key ->
            val (base, name) = key.split('/', limit = 2)
            val f = File(if (base == "cacheDir") ctx.cacheDir else ctx.filesDir, "$name/a.pdf")
            runCatching { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f) }.isFailure
        }
        assertEquals("not in file_paths.xml: ${shut.filterKeys { it !in stay }}", stay.toSortedSet(), shut.keys.toSortedSet())
    }

    /** Each folder as "cacheDir/name" with the lines that name it. A name that is put together at run time is given up to its first unknown part. */
    private fun foldersInTheSource(): Map<String, List<String>> {
        val sources = File("src").listFiles()!!.filter { it.isDirectory && !it.name.lowercase().contains("test") && it.name != "debug" }
            .flatMap { r -> r.walk().filter { it.extension == "kt" }.map { it to it.readText() } }
        val name = """("[^"\n]*"|[A-Za-z_][\w.]*)"""
        val uses = listOf(Regex("""File\([^(),\n]*\b(cacheDir|filesDir),\s*$name"""), Regex("""\b(cacheDir|filesDir)\)?\.resolve\($name"""))
        fun const(id: String, here: String): String? {
            val own = id.substringBeforeLast('.', "").substringAfterLast('.')
            val value = Regex("""const val ${Regex.escape(id.substringAfterLast('.'))} = "([^"$]*)"""")
            val from = if (own.isEmpty()) listOf(here) else sources.map { it.second }.filter { Regex("""\b(object|class) $own\b""").containsMatchIn(it) }
            return from.firstNotNullOfOrNull { value.find(it)?.groupValues?.get(1) }
        }
        return sources.flatMap { (file, text) -> uses.flatMap { u -> u.findAll(text) }.mapNotNull { m ->
            val (base, said) = m.destructured; val at = "${file.path}:${text.take(m.range.first).count { it == '\n' } + 1}"
            val words = if (said.startsWith('"')) Regex("""\$\{([\w.]+)\}""").replace(said.trim('"')) { t -> const(t.groupValues[1], text) ?: t.value }.substringBefore('$')
                else const(said, text) ?: throw AssertionError("$at: no value found for $said")
            "$base/$words" to at
        } }.groupBy({ it.first }, { it.second })
    }
}
