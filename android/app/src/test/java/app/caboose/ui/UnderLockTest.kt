package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Whatever opens over a page and can show something of a health folder goes through [AppLockUi.UnderLock]. The sources are read, so a new
 * sheet or viewer that is put beside it fails here, before anybody can leave the app with it open.
 */
class UnderLockTest {
    private val ui = File("src/main/java/app/caboose/ui")

    /** The words of a file without its comments and strings, each as long as before. */
    private fun code(text: String): String {
        val out = StringBuilder(text); var i = 0
        fun blank(from: Int, to: Int) { for (k in from until minOf(to, out.length)) if (out[k] != '\n') out[k] = ' ' }
        while (i < text.length) {
            val end = when {
                text.startsWith("//", i) -> text.indexOf('\n', i).let { if (it < 0) text.length else it }
                text.startsWith("/*", i) -> text.indexOf("*/", i) + 2
                text[i] == '\'' -> if (text.getOrNull(i + 1) == '\\') text.indexOf('\'', i + 3) + 1 else i + 3
                text[i] == '"' -> quoted(text, i)
                else -> { i++; continue }
            }
            blank(i, end); i = end
        }
        return out.toString()
    }
    /** Where the string that starts at [from] ends, over the code that stands in it. */
    private fun quoted(t: String, from: Int): Int {
        var i = from + 1
        while (t[i] != '"') {
            if (t[i] == '\\') i += 2
            else if (t.startsWith("\${", i)) { var deep = 1; i += 2; while (deep > 0) { when (t[i]) { '{' -> deep++; '}' -> deep--; '"' -> { i = quoted(t, i); continue } }; i++ } }
            else i++
        }
        return i + 1
    }
    private fun close(c: String, from: Int, open: Char, shut: Char): Int { var deep = 0; for (i in from until c.length) { if (c[i] == open) deep++; if (c[i] == shut && --deep == 0) return i }; error("not closed at $from") }
    /** Where the content of each gate in [c] stands. */
    private fun gates(c: String): List<IntRange> = Regex("""UnderLock\(""").findAll(c).map { m ->
        val args = close(c, m.range.last, '(', ')'); val body = c.indexOf('{', args)
        if (body < 0 || c.substring(args + 1, body).isNotBlank()) IntRange.EMPTY else body..close(c, body, '{', '}')
    }.toList()
    /** The calls of [names] in the file that stand outside every gate, without the places where they are written. */
    internal fun outside(text: String, names: Regex): List<String> {
        val c = code(text); val gates = gates(c)
        return names.findAll(c).filter { m -> !c.substring(0, m.range.first).endsWith("fun ") && gates.none { m.range.first in it } }.map { it.value.dropLast(1) }.toList()
    }
    private val anything = Regex("""\b[A-Z]\w*(Sheet|Viewer|FileView|Flow|Host|Share|Dialog|DeleteFolder|WhereToLook|MailPage|ConversationPage|TidyPage|WorkAll)\(""")

    /** What the page of a folder may open beside the gate, and why. */
    private val page = mapOf(
        "ChatSheet" to "what the sheet of a question starts with, no picture of its own",
        "BoardingCardHost" to "a part of a trip, on the page itself",
        "TripFrameSheet" to "the days and places of a trip",
        "FolderTidyPage" to "the tidy pages leave health folders out",
        "WatchSheet" to "only asks the shop for its sheet, from Your shopping, which is never a health folder",
    )
    @Test fun everythingOverAFolderPageGoesThroughTheGate() {
        val text = File(ui, "FolderPage.kt").readText(); val from = text.indexOf("fun FolderPage("); val to = text.indexOf("internal class BoardingSlot(")
        assertTrue(from in 1 until to)
        assertEquals("open over the folder page without AppLockUi.UnderLock", emptyList<String>(), outside(text.substring(from, to), anything).filter { it !in page })
    }

    /** What shows the content of a folder, wherever it is opened from. In a file that is here with a reason it stands on a page under the lock. */
    private val shows = Regex("""\b(FolderShare|ReplySheet|BookSheet|FolderFileView|PaperViewer|MailPage|ConversationPage|Pages|MedicineSheet|MedicineAddFlow|OrderNowSheet|DiagnosisSheet|PracticeSheet|DoctorSheet|PersonRoleSheet|FixSheet|ExchangeSheet|LinkMedicineSheet)\(""")
    private val places = mapOf(
        "FolderMany.kt" to "the papers part of a folder page, which is gone from the page while the lock is shut",
    )
    @Test fun whatShowsAFolderElsewhereGoesThroughTheGate() {
        val bad = ui.listFiles()!!.filter { it.extension == "kt" && it.name !in places }.sortedBy { it.name }.flatMap { f -> outside(f.readText(), shows).map { "${f.name}: $it" } }
        assertEquals("opened without AppLockUi.UnderLock", emptyList<String>(), bad)
    }

    /** What is handed a folder, or something out of one. A new sheet is found by that, and needs no line here. */
    private val folderThing = Regex("""\b(Folder|FolderEntry|FolderState|FolderMail|FolderFile|folderId)\b|\bFolderPapers\.""")
    /** The sheets and viewers in [text] that take something of a folder. */
    private fun takesAFolder(text: String): List<String> {
        val c = code(text)
        return Regex("fun (${anything.pattern})").findAll(c).filter { m -> folderThing.containsMatchIn(c.substring(m.range.last, close(c, m.range.last, '(', ')'))) }.map { it.groupValues[1].dropLast(1) }.toList()
    }
    /** What takes something of a folder and may stand beside the gate, and why. */
    private val beside = mapOf(
        "FolderSheet" to "the names of the folders to keep a paper in",
        "CancelSubSheet" to "a subscription, never a medical one",
        "BillPaidMailSheet" to "the mail that says a bill is paid, on the page of a recipe",
        "ReceiptPickSheet" to "the receipts of a trip",
        "ExpenseClaimShareSheet" to "the expenses of a trip",
        "FollowSheet" to "written inside the sheet that the folder page opens through the gate",
        "FolderAddHost" to "adds to a trip",
        "LineSheet" to "one line that the person wrote about somebody, in a folder without a lock",
        "FindMailPage" to "a page of Your bills that is shown in the place of the folder page, whose rows say nothing of a mail under the lock",
    )
    @Test fun whateverTakesAFolderGoesThroughTheGateInEveryFile() {
        val files = ui.listFiles()!!.filter { it.extension == "kt" }.sortedBy { it.name }
        val names = files.flatMap { takesAFolder(it.readText()) }.toSortedSet()
        for (known in listOf("ReplySheet", "RenameFolderSheet", "MedicineSheet", "PaperViewer")) assertTrue("$known is not found any more", known in names)
        val calls = Regex("""\b(${names.joinToString("|")})\(""")
        val bad = files.filter { it.name != "FolderPage.kt" && it.name !in places }.flatMap { f -> outside(f.readText(), calls).filter { it !in beside }.map { "${f.name}: $it" } }
        assertEquals("opened without AppLockUi.UnderLock", emptyList<String>(), bad)
    }
    @Test fun aNewSheetIsFoundByWhatItTakes() {
        assertEquals(listOf("NewSheet"), takesAFolder("fun NewSheet(\n    a: Int, // a line\n    e: FolderEntry?,\n) {}\nfun OtherSheet(n: Int, /* Folder */ s: String) {}"))
    }

    /** What shows a photo, a file or a page of a chat or of Library. [ImageViewer] has the gate in itself, the others stand behind one where they are opened. */
    private val chat = Regex("""\b(SentFile|LibraryViewer|LibraryBody)\(""")
    private val panes = mapOf(
        "LibraryFiles.kt" to "LibraryBody inside the viewer, or in a pane whose parts cover themselves",
        "PaperView.kt: LibraryBody" to "the pictures that LibraryViewer swipes through",
    )
    @Test fun aViewerOfAChatOrOfLibraryGoesThroughTheGate() {
        val bad = ui.listFiles()!!.filter { it.extension == "kt" }.sortedBy { it.name }.flatMap { f -> outside(f.readText(), chat).map { "${f.name}: $it" } }.filter { it !in panes && it.substringBefore(':') !in panes }
        assertEquals("opened without AppLockUi.UnderLock", emptyList<String>(), bad)
        val viewer = code(File(ui, "TilesUi.kt").readText()).substringAfter("fun ImageViewer(").substringBefore("FullScreenDialog(")
        assertTrue("ImageViewer has the gate in itself", "AppLockUi.UnderLock(" in viewer)
        val pages = code(File(ui, "PaperView.kt").readText()).substringAfter("fun PagesViewer(").substringBefore("private fun ")
        assertTrue("the pages of a letter have the gate in themselves", "AppLockUi.UnderLock(" in pages)
        // Every list, card and viewer draws a kept picture with FileImage and the words of a file with FileWords.
        val image = code(File(ui, "Chat.kt").readText()).substringAfter("fun FileImage(").substringBefore("Photo.decode(")
        val words = code(File(ui, "LibraryFiles.kt").readText()).substringAfter("fun FileWords(").substringBefore("DocText.decode(")
        assertTrue("a picture and the words of a file cover themselves", "AppLockUi.hides(" in image && "AppLockUi.hides(" in words)
    }

    /** The sheets of a term show the sentence it was read from, so one out of a private paper stands behind the lock of that paper. */
    @Test fun aTermOutOfAPrivatePaperAsksAsThePaperDoes() {
        val page = code(File(ui, "FolderPage.kt").readText())
        for (sheet in listOf("TermsSourceSheet(", "TermsCompareSheet(")) {
            val at = page.indexOf(sheet); val gate = page.lastIndexOf("UnderLock(", at)
            assertTrue(sheet, "|| under(" in page.substring(gate, close(page, gate + 9, '(', ')')))
        }
        assertEquals("opened past the lock", 0, Regex("""\b(termSource|termCompare) = (?!null|row \}|c \})""").findAll(page.substringAfter("fun compare(")).count())
        val clauses = code(File(ui, "BillPage.kt").readText())
        assertEquals("the sentences of the clauses", 1, Regex("""\bit\.quote\b""").findAll(clauses).count())
        assertTrue("a clause shows its sentence while the lock is shut", "if (words) clauses.map { it.quote }" in clauses && "EndPart(sub, debit, look.words," in clauses)
    }

    @Test fun theGuardSeesASheetBesideTheGate() {
        val text = "fun P() {\n    AppLockUi.UnderLock(isHealth, { a = \"}\" }) {\n        if (a) FixSheet(1) { x() }\n    }\n    // FixSheet(2)\n    if (b) FixSheet(3) {}\n}\nfun FixSheet(n: Int) {}"
        assertEquals(listOf("FixSheet"), outside(text, shows))
    }
}
