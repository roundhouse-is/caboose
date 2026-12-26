package app.caboose.computer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** What the model asks for, as the computer takes it. The iPhone app reads the same, held by `computer/jobs.json`. */
object JobArgs {
    /** The new files of this phone, as the contract calls their folder. */
    const val OWN = "own"
    const val MOST = 500
    private const val SIDE = 1600

    sealed interface Read {
        /** [folder] is the name of the folder that it is put into or sorted. */
        data class What(val what: ComputerWhat, val folder: String = "") : Read
        data class Step(val number: Int, val step: ComputerStep) : Read
        /** The person types it on the phone. What the model gives as text is not even looked at. */
        data class Secret(val number: Int) : Read
        /** For the model, which can ask again. */
        data class Not(val why: String) : Read
    }

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }?.toInt()
    /** The shared folder that a call is about, which can tell which computer is meant. */
    fun root(a: JsonObject): String = (a.texts("files") + a.texts("folder")).firstOrNull().orEmpty().trimStart('/').substringBefore('/')

    private fun JsonObject.texts(k: String) = when (val e = this[k]) { is JsonArray -> e.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }; is JsonPrimitive -> listOf(e.contentOrNull?.trim().orEmpty()); else -> emptyList() }.filter { it.isNotEmpty() }

    /** "Holiday/2024/a.jpg" as the folder and the path in it. A name may have a slash, so the longest one that fits counts. */
    fun pick(ref: String, folders: List<SharedFolder>): ComputerPick? {
        val r = ref.trim().trimStart('/')
        val all = folders.map { it.name to it.id } + (OWN to OWN)
        val (name, id) = all.filter { (n, _) -> r.equals(n, ignoreCase = true) || r.startsWith("$n/", ignoreCase = true) }.maxByOrNull { it.first.length } ?: return null
        return ComputerPick(id, r.drop(name.length).removePrefix("/"))
    }

    /** The other way round, so that the model can send back what it read. */
    fun ref(folder: String, path: String) = if (path.isEmpty()) folder else "$folder/$path"

    private val photos = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "tif", "tiff", "bmp", "gif", "avif")
    private fun fits(job: ComputerJob, name: String): Boolean = name.substringAfterLast('.', "").lowercase().let { when (job) {
        is ComputerJob.SmallerPhotos, is ComputerJob.TurnPhotos, is ComputerJob.PhotosTo -> it in photos
        is ComputerJob.JoinPdfs, is ComputerJob.SplitPdf -> it == "pdf"
        ComputerJob.Unzip -> it == "zip"
        is ComputerJob.Zip -> true
    } }

    /** Null when it does not say which job. */
    private fun job(a: JsonObject): ComputerJob? = when (a.text("do")) {
        "smaller" -> ComputerJob.SmallerPhotos(ComputerJobSmallerPhotosInner(a.number("side")?.takeIf { it > 0 } ?: SIDE))
        "turn" -> a.number("degrees")?.takeIf { it in setOf(90, 180, 270) }?.let { ComputerJob.TurnPhotos(ComputerJobTurnPhotosInner(it)) }
        "jpeg", "png" -> ComputerJob.PhotosTo(ComputerJobPhotosToInner(a.text("do")))
        "join" -> ComputerJob.JoinPdfs(ComputerJobJoinPdfsInner(a.text("name").ifEmpty { "Joined" }))
        "split" -> a.texts("pages").ifEmpty { null }?.let { ComputerJob.SplitPdf(ComputerJobSplitPdfInner(it)) }
        "zip" -> ComputerJob.Zip(ComputerJobZipInner(a.text("name").ifEmpty { "Files" }))
        "unzip" -> ComputerJob.Unzip
        else -> null
    }

    private fun noFolder(ref: String, folders: List<SharedFolder>) = Read.Not("\"$ref\" is in no folder that this phone sees. The folders: ${folders.joinToString(", ") { it.name }}. The user adds a folder at the computer.")

    /** [list] gives the files right in a folder, null when it cannot be read. */
    suspend fun job(a: JsonObject, folders: List<SharedFolder>, list: suspend (ComputerPick) -> List<ComputerItem>?): Read {
        if (a.text("do") == "put") {
            val to = pick(a.text("folder"), folders)?.takeIf { it.folder != OWN } ?: return noFolder(a.text("folder"), folders)
            if (a.text("work").isEmpty()) return Read.Not("To put files into a folder, name the \"work\" that made them.")
            return Read.What(ComputerWhat.Put(ComputerWhatPutInner(a.text("work"), to.folder, to.path.trimEnd('/'))), to.path.trimEnd('/').ifEmpty { folders.first { it.id == to.folder }.name })
        }
        val job = job(a) ?: return Read.Not(when (a.text("do")) { "turn" -> "\"turn\" needs \"degrees\": 90, 180 or 270 to the right."; "split" -> "\"split\" needs \"pages\", such as [\"1-3\", \"7\"]."; else -> "\"do\" is one of smaller, turn, jpeg, png, join, split, zip, unzip, put." })
        val from = mutableListOf<ComputerPick>()
        for (ref in a.texts("files")) {
            val pick = pick(ref, folders) ?: return noFolder(ref, folders)
            // A folder stands for the files right in it that the job can take.
            if (pick.path.isNotEmpty() && !pick.path.endsWith('/') && '.' in pick.path.substringAfterLast('/')) from += pick
            else from += (list(pick.copy(path = pick.path.trimEnd('/'))) ?: return Read.Not("\"$ref\" cannot be read now.")).filter { it.files == null && fits(job, it.name) }.map { ComputerPick(pick.folder, it.path) }
        }
        return when {
            from.isEmpty() -> Read.Not("There is no file for this job. Look with computer_files first.")
            from.size > MOST -> Read.Not("These are ${from.size} files, and one job takes at most $MOST.")
            job is ComputerJob.SplitPdf && from.size > 1 -> Read.Not("\"split\" takes one PDF at a time.")
            else -> Read.What(ComputerWhat.Job(ComputerWhatJobInner(job, from)))
        }
    }

    fun sort(a: JsonObject, folders: List<SharedFolder>): Read {
        val to = pick(a.text("folder"), folders)?.takeIf { it.folder != OWN } ?: return noFolder(a.text("folder"), folders)
        if (to.path.isNotEmpty()) return Read.Not("Only a whole folder can be sorted, and not one inside it.")
        val by = ComputerSortBy.entries.firstOrNull { it.string == a.text("by") } ?: return Read.Not("\"by\" is day, month, year or kind.")
        return Read.What(ComputerWhat.Sort(ComputerWhatSortInner(to.folder, by)), folders.first { it.id == to.folder }.name)
    }

    fun step(a: JsonObject): Read {
        val number = a.number("number") ?: return Read.Not("\"number\" says which part of the page.")
        val text = (a["text"] as? JsonPrimitive)?.contentOrNull
        return when (a.text("do")) {
            "press" -> Read.Step(number, ComputerStep.Press(ComputerStepPressInner(a.text("means").take(200))))
            "type" -> text?.let { Read.Step(number, ComputerStep.Type(ComputerStepTypeInner(it))) } ?: Read.Not("\"type\" needs \"text\".")
            "choose" -> text?.let { Read.Step(number, ComputerStep.Choose(ComputerStepChooseInner(it))) } ?: Read.Not("\"choose\" needs the option as \"text\".")
            "tick" -> Read.Step(number, ComputerStep.Tick(ComputerStepTickInner((a["on"] as? JsonPrimitive)?.booleanOrNull ?: true)))
            "secret" -> Read.Secret(number)
            else -> Read.Not("\"do\" is one of press, type, choose, tick, secret.")
        }
    }

    /** "library.example/loans" as the website that somebody added, and the page on it. */
    fun website(address: String): Pair<String, String?> {
        val bare = address.trim().substringAfter("://")
        val host = bare.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.lowercase() to (if (bare.trimEnd('/') == host) null else if ("://" in address) address.trim() else "https://$bare")
    }
}
