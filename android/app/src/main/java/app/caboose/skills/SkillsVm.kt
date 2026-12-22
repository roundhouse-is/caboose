package app.caboose.skills

import app.caboose.net.told
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.caboose.agent.*
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the Skills screen shows next. */
sealed interface SkillScreen {
    data object List : SkillScreen
    /** [improve] opens the Improve sheet at once, after a test run that needs work. */
    data class Detail(val id: String, val improve: Boolean = false) : SkillScreen
    data class Mem(val name: String) : SkillScreen
    /** A test run of [content]. [id] is set only when it is the saved current version, so the run can be logged against it. [back] is where the run was started. */
    data class Test(val content: SkillContent, val id: String?, val v: Int, val source: String, val back: SkillScreen) : SkillScreen
    data class Edit(val form: SkillForm) : SkillScreen
    data class Diff(val id: String) : SkillScreen
}

/** One skill under review: a new draft, an edit, or an import. [raw] is the text as it came in, shown unrendered. */
data class SkillForm(
    val mode: String,             // NEW | DRAFT | EDIT | IMPORT
    val id: String?,
    val content: SkillContent,
    val raw: String? = null,
    val warnings: List<Finding> = emptyList(),
    val exists: Boolean = false,
    val queue: List<ImportedSkill> = emptyList(),
    /** IMPORT, or MEM_COPY for a copy of a Nowledge Mem skill. */
    val source: String = "IMPORT",
)

/** Where other screens ask the Skills screen to open something. */
object SkillsBridge {
    sealed interface Open { data class Draft(val d: SkillOffer.Draft) : Open; data class Skill(val id: String) : Open; /** The import review of a saved skill that is not reviewed. */ data class Review(val id: String) : Open }
    val request = MutableStateFlow<Open?>(null)
}

class SkillsVm(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app
    private val dao = AppDb.get(app).skills()
    val repo = SkillRuntime.repo(app)
    val prefs = SkillPrefs.get(app)
    private val settings = Prefs.get(app)

    data class Item(val row: SkillRow, val content: SkillContent, val version: SkillVersionRow, val suggestion: Boolean, val uses30: Int)

    val items: StateFlow<List<Item>> = combine(dao.skills(), dao.suggestions()) { rows, sug ->
        val since = System.currentTimeMillis() - 30L * 86_400_000L
        rows.mapNotNull { r -> repo.full(r)?.let { f -> Item(r, f.content, f.version, sug.any { it.skillId == r.id }, dao.uses(r.id, SkillLimits.USES).count { it.at >= since && it.via != "TEST" }) } }
            .sortedWith(compareByDescending<Item> { it.row.pinned }.thenBy { it.row.name })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** A Nowledge Mem skill and whether a skill on this phone has its name. Empty while Mem is off. */
    data class MemItem(val row: SkillMemRow, val shadowed: Boolean)
    val memItems: StateFlow<List<MemItem>> = combine(dao.memCacheFlow(), dao.skills(), settings.flow) { mem, rows, s ->
        if (!SkillMem.on(s)) emptyList() else mem.map { m -> MemItem(m, rows.any { it.name == m.name }) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** The open Mem skill, read when it is opened. Null while loading or when Mem did not answer. */
    val memSkill = MutableStateFlow<MemSkill?>(null)

    val screen = MutableStateFlow<SkillScreen>(SkillScreen.List)
    val message = MutableStateFlow("")
    val busy = MutableStateFlow("")

    private val tools = MutableStateFlow<List<ToolDef>>(Builtins.all)
    init { viewModelScope.launch { runCatching { ToolRegistry(ctx).all() }.getOrNull()?.let { tools.value = it } } }

    private fun def(n: String) = tools.value.firstOrNull { it.name == n || it.label == n }
    fun toolState(n: String): ToolState {
        val d = def(n) ?: return ToolState.Missing
        val s = settings.value
        return if (s.toolOn[d.name] == false || (s.toolPerm[d.name] ?: d.defaultPerm) == "off") ToolState.Off else ToolState.Ok
    }
    /** AUTO, ASK or OFF for a tool a skill names, or null when this phone has no such tool. */
    fun level(n: String): String? {
        val d = def(n) ?: return null
        return if (toolState(n) == ToolState.Off) "OFF" else ToolLevels.of(settings.value, d).uppercase()
    }

    fun go(s: SkillScreen) { screen.value = s }
    fun home() { screen.value = SkillScreen.List }
    private fun now() = System.currentTimeMillis()
    private fun say(t: String) { message.value = t }

    /** Opens what another screen asked for. */
    fun consume(r: SkillsBridge.Open) {
        SkillsBridge.request.value = null
        viewModelScope.launch {
            when (r) {
                is SkillsBridge.Open.Skill -> go(SkillScreen.Detail(r.id))
                is SkillsBridge.Open.Review -> repo.byId(r.id)?.let { f -> go(SkillScreen.Edit(SkillForm("IMPORT", r.id, f.content, f.content.skillMd(), SkillRules.check(f.content, ::toolState).second))) } ?: go(SkillScreen.List)
                is SkillsBridge.Open.Draft -> {
                    val ex = repo.byName(r.d.name)
                    if (ex != null && repo.suggestion(ex.row.id) != null) go(SkillScreen.Diff(ex.row.id))
                    else go(SkillScreen.Edit(SkillForm("DRAFT", null, SkillContent(r.d.name, r.d.description, r.d.body))))
                }
            }
        }
    }

    // ---- saving --------------------------------------------------------------------------------

    /** Returns the findings that stopped the save, or empty on success. */
    suspend fun save(form: SkillForm, c: SkillContent, why: String = ""): List<Finding> = try {
        when (form.mode) {
            "EDIT" -> { repo.saveVersion(form.id!!, c, "EDIT", why, now(), reviewed = true, tools = ::toolState); go(SkillScreen.Detail(form.id)) }
            else -> { val s = repo.create(c, "LOCAL", "CREATE", why, now(), ::toolState); say("Skill saved: ${s.row.name} v1."); go(SkillScreen.Detail(s.row.id)) }
        }
        emptyList()
    } catch (e: SkillSaveError) { e.findings }

    /** The import review's Enable button: store, mark reviewed, switch on. [onExists] is keep, replace or skip. */
    suspend fun enable(form: SkillForm, c: SkillContent, onExists: String): List<Finding> = try {
        val existing = repo.byName(c.name)
        val came = if (form.source == "MEM_COPY") "Copied from Mem" else "Imported"
        var id: String? = null
        when {
            existing == null -> id = repo.create(c, form.source, "IMPORT", came, now(), ::toolState).row.id
            onExists == "replace" -> id = repo.saveVersion(existing.row.id, c, "IMPORT", came, now(), reviewed = true, tools = ::toolState).row.id
            onExists == "keep" -> {
                var n = 2; while (repo.byName("${c.name}-$n") != null) n++
                id = repo.create(c.copy(name = "${c.name}-$n"), form.source, "IMPORT", came, now(), ::toolState).row.id
            }
        }
        if (id != null) { repo.review(id, now()); say("Enabled: ${c.name}.") }
        next(form)
        emptyList()
    } catch (e: SkillSaveError) { e.findings }

    fun skip(form: SkillForm) = next(form)

    private fun next(form: SkillForm) {
        val q = form.queue
        if (q.isEmpty()) { home(); return }
        val s = q.first()
        go(SkillScreen.Edit(SkillForm("IMPORT", null, s.content!!, s.raw, s.warnings, s.exists, q.drop(1))))
    }

    // ---- Nowledge Mem ---------------------------------------------------------------------------

    fun refreshMem() = viewModelScope.launch(Dispatchers.IO) { runCatching { SkillMem.refresh(repo, settings.value, now()) } }

    fun openMem(name: String) {
        memSkill.value = null; go(SkillScreen.Mem(name))
        viewModelScope.launch {
            busy.value = "Reading from Mem"
            try { memSkill.value = SkillMem.read(settings.value, name).also { if (it == null) say("Mem did not answer.") } } finally { busy.value = "" }
        }
    }

    /** A copy goes through the same review as an import and starts off until it is enabled there. */
    fun copyMem(m: MemSkill) = viewModelScope.launch {
        go(SkillScreen.Edit(SkillForm("IMPORT", null, m.content, m.content.skillMd(), SkillRules.check(m.content, ::toolState).second, repo.byName(m.content.name) != null, source = "MEM_COPY")))
    }

    // ---- import and export ---------------------------------------------------------------------

    fun importBytes(bytes: ByteArray, kind: String) {
        viewModelScope.launch {
            busy.value = "Checking file"
            val existing = repo.all().map { it.row.name }.toSet()
            val r = withContext(Dispatchers.Default) { if (kind == "md") SkillPack.fromSkillMd(bytes, existing) else SkillPack.fromZip(bytes, existing) }
            busy.value = ""
            show(r)
        }
    }

    fun importFolder(uri: Uri) {
        viewModelScope.launch {
            busy.value = "Checking folder"
            val existing = repo.all().map { it.row.name }.toSet()
            val r = withContext(Dispatchers.IO) {
                val root = DocumentFile.fromTreeUri(ctx, uri)
                val entries = mutableListOf<Pair<String, ByteArray>>()
                var total = 0L
                fun walk(d: DocumentFile, prefix: String, depth: Int) {
                    if (depth > SkillLimits.DEPTH + 2 || entries.size > SkillLimits.ZIP_ENTRIES) return
                    d.listFiles().forEach { f ->
                        val n = f.name ?: return@forEach
                        if (f.isDirectory) walk(f, "$prefix$n/", depth + 1)
                        else if (f.length() <= SkillLimits.FILE_BYTES * 2L && total < SkillLimits.ZIP_BYTES) { ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes() }?.let { total += it.size; entries += "$prefix$n" to it } }
                    }
                }
                // A picked folder is either one skill (has SKILL.md) or a folder of skill folders.
                if (root != null) { if (root.findFile("SKILL.md") != null) walk(root, (root.name ?: "skill") + "/", 0) else walk(root, "", 0) }
                SkillPack.fromFiles(entries, existing)
            }
            busy.value = ""
            show(r)
        }
    }

    private fun show(r: ImportResult) {
        r.rejected?.let { say("Not imported. ${it.message}"); return }
        val ok = r.skills.filter { it.content != null }
        val bad = r.skills.filter { it.content == null }
        if (ok.isEmpty()) { say(bad.firstOrNull()?.errors?.firstOrNull()?.let { "Not imported. ${it.message}" } ?: "No skills found in that file."); return }
        if (bad.isNotEmpty()) say("${bad.size} skipped: " + bad.joinToString("; ") { "${it.folder.ifEmpty { "file" }} (${it.errors.first().message.trimEnd('.')})" })
        next(SkillForm("IMPORT", null, ok.first().content!!, queue = ok))
    }

    /** One zip for the share sheet. Returns the file, or null when nothing was chosen. */
    suspend fun exportFile(ids: List<String>?): File? = withContext(Dispatchers.IO) {
        val all = repo.all().filter { ids == null || it.row.id in ids }
        if (all.isEmpty()) return@withContext null
        val dir = File(ctx.cacheDir, EXPORT_DIR).apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        File(dir, if (all.size == 1) "${all[0].row.name}.zip" else "caboose-skills.zip").also { it.writeBytes(SkillPack.toZip(all.map { f -> f.content })) }
    }

    companion object {
        /** Where an exported skill zip is written, to hand it to another app. */
        const val EXPORT_DIR = "skills"
    }

    // ---- actions on one skill ------------------------------------------------------------------

    fun setEnabled(id: String, on: Boolean) = viewModelScope.launch { repo.setEnabled(id, on) }
    fun setPinned(id: String, on: Boolean) = viewModelScope.launch { repo.setPinned(id, on) }
    fun delete(id: String) = viewModelScope.launch { repo.delete(id); app.caboose.surfaces.SkillIcon.deleted(ctx, id); home() }
    fun restore(id: String, v: Int) = viewModelScope.launch {
        try { val r = repo.rollback(id, v, now(), ::toolState); say("Restored v$v as v${r.row.head}.") } catch (e: SkillSaveError) { say(e.message ?: "Cannot restore.") }
    }
    fun review(id: String) = viewModelScope.launch { repo.review(id, now()) }
    fun clearUsage() = viewModelScope.launch { repo.clearUses(); say("Usage log cleared.") }

    /** Helped or Not quite on the receipt line. */
    fun thumb(name: String, v: Int, up: Boolean, note: String = "") = viewModelScope.launch {
        if (repo.vote(name, v, up, note) && !up) SkillCheckWorker.idle(ctx)
    }

    // ---- improve -------------------------------------------------------------------------------

    fun improveBy(): String {
        val s = settings.value
        val model = Router.pick(Action.Background, s, "").model
        return "$model writes a suggestion. You see it before anything changes."
    }

    fun improve(id: String, ask: String) = viewModelScope.launch {
        busy.value = "Reading recent uses"
        try {
            val f = repo.byId(id) ?: return@launch
            val s = settings.value
            val p = SkillImprove.ask(s, Router.pick(Action.Background, s, ""), f, repo.uses(id, 5), ask)
            if (p == null) say("No change suggested.") else { repo.propose(id, f.row.head, p, now()); go(SkillScreen.Diff(id)) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { say("No suggestion. " + e.told("Something went wrong. Try again.")) }
        finally { busy.value = "" }
    }

    suspend fun approve(id: String, c: SkillContent, baseV: Int, why: String): List<Finding> = try {
        repo.approve(id, c, baseV, why, now(), ::toolState); say("Saved as a new version."); go(SkillScreen.Detail(id)); emptyList()
    } catch (e: SkillSaveError) { if (e.findings.first().code == "proposal.stale") { say(e.message ?: ""); go(SkillScreen.Detail(id)) }; e.findings }

    /** The skill is checked again only after another full count of uses. */
    fun drop(id: String) = viewModelScope.launch { repo.dropSuggestion(id); prefs.setChecked(id, now()); go(SkillScreen.Detail(id)) }
}
