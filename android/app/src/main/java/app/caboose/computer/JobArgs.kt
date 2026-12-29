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
    /** The same folder for the person and the model, as the page of the computer calls it. */
    const val OURS = ComputerPageWords.OWN
    const val MOST = 500
    private const val SIDE = 1600

    sealed interface Read {
        /** [folder] is the name of the folder that it is put into or sorted. */
        data class What(val what: ComputerWhat, val folder: String = "") : Read
        data class Step(val number: Int, val step: ComputerStep) : Read
        /** The person types it on the phone. What the model gives as text is not even looked at. */
        data class Secret(val number: Int) : Read
        /** [why] is for the model, which can ask again. [said] is for the person too, blank when only the call was unclear. */
        data class Not(val why: String, val said: String = "") : Read
    }

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }?.toInt()
    /** The shared folder that a call is about, which can tell which computer is meant. */
    fun root(a: JsonObject): String = (a.texts("files") + a.texts("folder")).firstOrNull().orEmpty().trimStart('/').substringBefore('/')

    private fun JsonObject.texts(k: String) = when (val e = this[k]) { is JsonArray -> e.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }; is JsonPrimitive -> listOf(e.contentOrNull?.trim().orEmpty()); else -> emptyList() }.filter { it.isNotEmpty() }

    /** "Holiday/2024/a.jpg" as the folder and the path in it. A name may have a slash, so the longest one that fits counts, and of two that differ in capitals the one spelled so. */
    fun pick(ref: String, folders: List<SharedFolder>): ComputerPick? {
        val r = ref.trim().trimStart('/').let { if (it.startsWith("Caboose’s")) it.replaceFirst('’', '\'') else it }
        // An older chat still has the word of the contract.
        // Of two folders of one name, the one that is asked about by its id, see [twice].
        val all = folders.map { it.name to it.id } + folders.map { it.id to it.id } + (OURS to OWN) + (OWN to OWN)
        val (name, id) = all.filter { (n, _) -> r.equals(n, ignoreCase = true) || r.startsWith("$n/", ignoreCase = true) }.maxWithOrNull(compareBy({ it.first.length }, { r.startsWith(it.first) })) ?: return null
        return ComputerPick(id, r.drop(name.length).removePrefix("/"))
    }

    /**
     * What tells a folder from another of its name, for the person. The desktop will send an optional `place` of a folder later, the name of the
     * folder that it lies in: it is shown first, here and nowhere else. [names] are some of its files, for two that hold the same.
     */
    private fun holds(f: SharedFolder, names: List<String> = emptyList()) = JobWords.files(f.files) +
        (if (names.isEmpty()) "" else " (${names.take(FILE_NAMES).joinToString(", ") { "\"$it\"" }})") + if (f.away != null) ", not there now" else ""
    /** At most so many files of a folder are named. */
    const val FILE_NAMES = 2
    /** Those of [same] that only their files tell apart: another has the same count and state. */
    private fun likes(same: List<SharedFolder>) = same.filter { f -> same.count { holds(it) == holds(f) } > 1 }
    private fun said(f: SharedFolder, same: List<SharedFolder>, names: Map<ComputerId, List<String>>) = holds(f, if (f in likes(same)) names[f.id].orEmpty() else emptyList())
    /** How the model names each of [same], which have one name: by the id. [names]: some files of each, see [alike]. */
    fun apart(same: List<SharedFolder>, names: Map<ComputerId, List<String>> = emptyMap()) = same.joinToString("; ") { "${it.id} is the one with ${said(it, same, names)}" }

    /** The names of the folders that a job speaks of, in the order that it looks at them. */
    fun refs(a: JsonObject): List<String> = if (a.text("do") == "put") listOf(a.text("folder")) else a.texts("files")

    /** The folders of one name that [ref] names equally well, none where it means one folder, also when it is an id. */
    fun twins(ref: String, folders: List<SharedFolder>): List<SharedFolder> {
        val r = ref.trim().trimStart('/')
        if (folders.any { r.equals(it.id, ignoreCase = true) || r.startsWith("${it.id}/", ignoreCase = true) }) return emptyList()
        fun key(f: SharedFolder) = f.name.length * 2 + if (r.startsWith(f.name)) 1 else 0
        val fits = folders.filter { f -> f.name.isNotEmpty() && (r.equals(f.name, ignoreCase = true) || r.startsWith("${f.name}/", ignoreCase = true)) }
        return fits.filter { key(it) == fits.maxOf(::key) }.takeIf { it.size > 1 }.orEmpty()
    }
    /** The twins of [ref] that only some of their files can tell apart, see [twice]: the caller looks for those. */
    fun alike(ref: String, folders: List<SharedFolder>) = likes(twins(ref, folders))

    /**
     * Two folders of one name, which [ref] names equally well: the first is not taken without a word. One short question shows both. The contract
     * gives no place of a folder, so each is shown by what it holds, and by up to [FILE_NAMES] of its files where another holds the same ([names], by
     * the id, for those of [alike]). The person's answer is what picks one: the model then names it by its id.
     * Null where [ref] means one folder, also when it is an id.
     */
    fun twice(ref: String, folders: List<SharedFolder>, names: Map<ComputerId, List<String>> = emptyMap()): Read.Not? {
        val same = twins(ref, folders).ifEmpty { return null }
        val which = same.joinToString(if (same.size == 2) " and " else ", ") { "one with ${said(it, same, names)}" }
        return Read.Not("Ask the user which one, in one short question. Take none of them without the answer. Then call again with its id in place of the name, and a path after a slash as usual: ${apart(same, names)}.",
            "${when (same.size) { 2 -> "Two"; 3 -> "Three"; else -> "${same.size}" }} folders are called ${same[0].name}: $which.")
    }

    /** "Best" as "Holiday/Best", for a name alone, which is what people say. Null when no folder in [places] has it, or more than one. */
    fun within(ref: String, places: List<Pair<String, List<ComputerItem>>>): String? =
        places.flatMap { (at, items) -> items.filter { it.files != null && it.name.equals(ref.trim().trim('/'), ignoreCase = true) }.map { ref(at, it.path) } }.singleOrNull()

    /** [name] as it is spelled among [items]. A disk may tell capitals apart, and a model or a person does not. */
    fun spelled(name: String, items: List<ComputerItem>): String =
        if (items.any { it.name == name }) name else items.filter { it.name.equals(name, ignoreCase = true) }.map { it.name }.singleOrNull() ?: name

    /** The other way round, so that the model can send back what it read. */
    fun ref(folder: String, path: String) = if (path.isEmpty()) folder else "$folder/$path"

    /** A folder id as the computer makes it: "f-" and hex. */
    private val idShape = Regex("f-[0-9a-f]+", RegexOption.IGNORE_CASE)
    private val seen = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Where a step is written the names of the folders are known: its title says the name of a folder, see [shown], and never its id. */
    fun remember(folders: List<SharedFolder>) { for (f in folders) if (f.name.isNotEmpty()) seen[f.id.lowercase()] = f.name }

    /** A name that a model gave, with the word of the contract put into that of the person, and an id put into the name of its folder, or "a folder" where nobody can name it. */
    fun shown(ref: String): String {
        val first = ref.substringBefore('/')
        return when {
            ref == OWN || ref.startsWith("$OWN/") -> OURS + ref.removePrefix(OWN)
            idShape.matches(first) -> JobArgs.ref(seen[first.lowercase()] ?: "a folder", ref.removePrefix(first).removePrefix("/"))
            else -> ref
        }
    }

    private fun name(id: ComputerId, folders: List<SharedFolder>) = if (id == OWN) OURS else folders.firstOrNull { it.id == id }?.name.orEmpty()
    private fun names(folders: List<SharedFolder>) = (folders.map { it.name } + OURS).joinToString(", ")

    /** The one folder that the files of a job came from, null when there are several. */
    fun source(from: List<ComputerPick>, folders: List<SharedFolder>): String? = from.map { it.folder to it.path.substringBeforeLast('/', "") }.distinct().singleOrNull()?.let { (id, path) -> name(id, folders).ifEmpty { null }?.let { ref(it, path) } }

    /** What a person reads of a call that did not say all of it. */
    private fun unclear(what: String) = "It was not clear $what, so nothing was done."
    private fun takes(job: ComputerJob) = when (job) { is ComputerJob.JoinPdfs, is ComputerJob.SplitPdf -> "PDFs"; ComputerJob.Unzip -> "zip files"; is ComputerJob.Zip -> "files"; else -> "photos" }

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

    private fun noFolder(ref: String, folders: List<SharedFolder>) = Read.Not("\"$ref\" is in no folder that this phone sees. The folders: ${names(folders)}. Look with computer_files where it is, and take no other folder in its place. The user adds a folder at the computer.", unclear(if (ref.isEmpty()) "which folder is meant" else "in which folder \"$ref\" is"))

    /** [list] gives the files right in a folder, null when it cannot be read. */
    suspend fun job(a: JsonObject, folders: List<SharedFolder>, list: suspend (ComputerPick) -> List<ComputerItem>?): Read {
        if (a.text("do") == "put") {
            twice(a.text("folder"), folders)?.let { return it }
            val to = pick(a.text("folder"), folders) ?: return noFolder(a.text("folder"), folders)
            if (to.folder == OWN) return Read.Not("The folders of the user: ${folders.joinToString(", ") { it.name }}. Ask which one, when it is not clear.", "New files are in $OURS already. I can put them into one of your folders.")
            if (a.text("work").isEmpty()) return Read.Not("To put files into a folder, name the \"work\" that made them.", unclear("which new files are meant"))
            return Read.What(ComputerWhat.Put(ComputerWhatPutInner(a.text("work"), to.folder, to.path.trimEnd('/'))), to.path.trimEnd('/').ifEmpty { name(to.folder, folders) })
        }
        val job = job(a) ?: return when (a.text("do")) {
            "turn" -> Read.Not("\"turn\" needs \"degrees\": 90, 180 or 270 to the right.", unclear("how far to turn the photos"))
            "split" -> Read.Not("\"split\" needs \"pages\", such as [\"1-3\", \"7\"].", unclear("which pages go into which PDF"))
            else -> Read.Not("\"do\" is one of smaller, turn, jpeg, png, join, split, zip, unzip, put.", unclear("what to do with the files"))
        }
        if (a.texts("files").isEmpty()) return Read.Not("\"files\" names them, as folder/path. Look with computer_files first.", unclear("which files are meant"))
        val from = mutableListOf<ComputerPick>()
        for (ref in a.texts("files")) {
            twice(ref, folders)?.let { return it }
            val pick = pick(ref, folders) ?: return noFolder(ref, folders)
            // A folder stands for the files right in it that the job can take.
            if (pick.path.isNotEmpty() && !pick.path.endsWith('/') && '.' in pick.path.substringAfterLast('/')) from += pick
            else from += (list(pick.copy(path = pick.path.trimEnd('/'))) ?: return Read.Not("Look with computer_files.", "\"$ref\" cannot be read now, so nothing was done.")).filter { it.files == null && fits(job, it.name) }.map { ComputerPick(pick.folder, it.path) }
        }
        return when {
            from.isEmpty() -> Read.Not("This job takes ${takes(job)}. Look with computer_files first.", "No file there fits this job, so nothing was done.")
            from.size > MOST -> Read.Not("Ask which of them, or do it in parts.", "These are ${from.size} files, and one job takes at most $MOST. So nothing was done.")
            job is ComputerJob.SplitPdf && from.size > 1 -> Read.Not("\"split\" takes one PDF at a time.", unclear("which PDF to split"))
            else -> Read.What(ComputerWhat.Job(ComputerWhatJobInner(job, from)))
        }
    }

    /** The folder with the old files and the one with the new ones of the job that the chat did last. Null when that was something else, or it was not one folder each. */
    fun made(notes: List<JobNote>): Pair<ComputerPick, ComputerPick>? {
        fun one(l: List<ComputerPick>) = l.map { it.copy(path = it.path.substringBeforeLast('/', "")) }.distinct().singleOrNull()
        val note = notes.lastOrNull(); val from = (note?.what as? ComputerWhat.Job)?.content?.from ?: return null
        val new = (note.last?.state as? ComputerWorkState.Ended)?.content?.files.orEmpty().map { ComputerPick(OWN, it.path) }
        return (one(from) ?: return null) to (one(new)?.takeIf { it.path.isNotEmpty() } ?: return null)
    }

    /** "That folder" can be the one with the old files or the one with the new ones. When [sort] takes one of the two of [made] and the person, who [said] it, named neither, the card offers the other. */
    fun other(sort: Read, made: Pair<ComputerPick, ComputerPick>?, said: String, folders: List<SharedFolder>): Read.What? {
        val s = ((sort as? Read.What)?.what as? ComputerWhat.Sort)?.content ?: return null
        val (old, new) = made ?: return null
        val it = when (ComputerPick(s.folder, s.inside.orEmpty())) { old -> new; new -> old; else -> return null }
        if (listOf(old, new).any { p -> last(p, folders).let { n -> n.isEmpty() || said.contains(n, ignoreCase = true) } }) return null
        return Read.What(ComputerWhat.Sort(s.copy(folder = it.folder, inside = it.path.ifEmpty { null })), if (it.path.isEmpty()) name(it.folder, folders) else "${it.path} in ${name(it.folder, folders)}")
    }
    private fun last(p: ComputerPick, folders: List<SharedFolder>) = name(p.folder, folders).let { root -> if (root.isEmpty()) "" else p.path.substringAfterLast('/').ifEmpty { root } }
    /** The words on the card for [other]. */
    fun instead(other: Read.What): String = "Sort ${other.folder.let { f -> (other.what as? ComputerWhat.Sort)?.content?.inside?.substringAfterLast('/') ?: f }} instead"

    /**
     * [inside]: this computer, called [at], sorts more than whole folders that were added. An older one leaves out what it does not know, and would
     * sort all of the folder. [made]: see there, so that the person hears which folder they may have meant.
     */
    fun sort(a: JsonObject, folders: List<SharedFolder>, inside: Boolean, at: String, made: Pair<ComputerPick, ComputerPick>? = null): Read {
        twice(a.text("folder"), folders)?.let { return it }
        val to = pick(a.text("folder"), folders) ?: return noFolder(a.text("folder"), folders)
        val path = to.path.trimEnd('/'); val root = name(to.folder, folders)
        if (!inside && to.folder == OWN) return Read.Not("Sort no other folder in its place without a yes. The user may mean the folder that the old files are in: ask in the same short answer if that one is to be sorted. computer_job with do=put and the work that made the files puts them into a folder, when the user wants that.",
            "These are new files from a job, in $OURS. $at sorts only a whole folder that was added to it, so they can't be sorted here. I can ${made?.first?.takeIf { it.folder != OWN && it.path.isEmpty() }?.let { name(it.folder, folders) }?.ifEmpty { null }?.let { "sort $it, where the old ones are, or " }.orEmpty()}put them into one of your folders.")
        if (!inside && path.isNotEmpty()) return Read.Not("Do not sort $root in its place, that would move other files. The user can add $path as a folder of its own at the computer.",
            "$at sorts only a whole folder that was added to it. $path is inside $root, so nothing was sorted.")
        val by = ComputerSortBy.entries.firstOrNull { it.string == a.text("by") } ?: return Read.Not("\"by\" is day, month, year or kind.", unclear("whether to sort by day, month, year or kind"))
        return Read.What(ComputerWhat.Sort(ComputerWhatSortInner(to.folder, path.ifEmpty { null }, by)), if (path.isEmpty()) root else "$path in $root")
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

    /**
     * Which of the computers called [names] a call means that [asked] for one, by their places: the one of that name.
     * With one computer it is that one, whatever the call says. A blank name or one that fits none counts when the person's own words, [said], name
     * exactly one. Else a blank name means all of them, and with a wrong one the list is empty: ask.
     */
    fun which(asked: String, names: List<String>, said: String): List<Int> {
        if (names.size == 1) return listOf(0)
        names.indices.filter { names[it].equals(asked, ignoreCase = true) }.let { if (it.isNotEmpty()) return it }
        // The longest first, and what it took is gone: "Studio 2" does not name "Studio" too.
        var left = said
        val found = names.indices.sortedByDescending { names[it].length }.filter { i ->
            val name = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(names[i])}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            (name in left).also { left = name.replace(left, " ") }
        }
        return found.singleOrNull()?.let(::listOf) ?: if (asked.isEmpty()) names.indices.toList() else emptyList()
    }

    /** "library.example/loans" as the website that somebody added, and the page on it. */
    fun website(address: String): Pair<String, String?> {
        val bare = address.trim().substringAfter("://")
        val host = bare.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.lowercase() to (if (bare.trimEnd('/') == host) null else if ("://" in address) address.trim() else "https://$bare")
    }
}
