package app.caboose.skills

import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.security.SecureRandom

class SkillSaveError(val findings: List<Finding>) : Exception(findings.firstOrNull()?.message ?: "Cannot save."), app.caboose.net.Told

/** A skill with the content of one version. */
data class SkillFull(val row: SkillRow, val version: SkillVersionRow, val content: SkillContent)

/** Proposed text for an existing skill. The name is never changed by a proposal. */
data class Proposal(val description: String, val body: String, val why: String)

object SkillIds {
    private const val ABC = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val rnd = SecureRandom()
    fun ulid(now: Long): String = buildString {
        var t = now
        val ts = CharArray(10) { ' ' }
        for (i in 9 downTo 0) { ts[i] = ABC[(t and 31).toInt()]; t = t shr 5 }
        append(ts); repeat(16) { append(ABC[rnd.nextInt(32)]) }
    }
    fun chatHash(chat: String): String = MessageDigest.getInstance("SHA-256").digest(chat.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
}

object SkillVersions {
    const val MERGE_MS = 2 * 60_000L

    /** At most 20 stay: v1 and the newest 19 of the rest. Older ones go. */
    fun toDelete(all: List<Int>): List<Int> {
        if (all.size <= SkillLimits.VERSIONS) return emptyList()
        val sorted = all.sorted()
        val keep = (listOf(sorted.first()) + sorted.takeLast(SkillLimits.VERSIONS - 1)).toSet()
        return sorted.filter { it !in keep }
    }

    fun shouldMerge(headOrigin: String, headAt: Long, origin: String, now: Long) = origin == "EDIT" && headOrigin == "EDIT" && now - headAt <= MERGE_MS
}

/**
 * The library: skills, versions, files, telemetry and proposals. Logic only; [tx] makes a block atomic (a Room transaction in the app,
 * a plain call in tests). Every write path runs the save check. [memOn] says whether cached Nowledge Mem skills may be offered.
 */
class SkillRepo(private val dao: SkillDao, private val memOn: () -> Boolean = { false }, private val tx: suspend (suspend () -> Any?) -> Any? = { it() }) {
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> atomic(block: suspend () -> T): T = tx { block() } as T

    // ---- reading -------------------------------------------------------------------------------

    suspend fun full(row: SkillRow, v: Int = row.head): SkillFull? {
        val ver = dao.version(row.id, v) ?: return null
        return SkillFull(row, ver, toContent(row.name, ver, dao.files(row.id, v)))
    }
    suspend fun byName(name: String): SkillFull? = dao.byName(name)?.let { full(it) }
    suspend fun byId(id: String): SkillFull? = dao.byId(id)?.let { full(it) }
    suspend fun all(): List<SkillFull> = dao.skillsOnce().mapNotNull { full(it) }
    suspend fun versions(id: String) = dao.versions(id)

    /** What the index and `list` may offer: on, and not waiting for a review. */
    suspend fun pool(): List<SkillEntry> = all().filter { it.row.enabled && it.row.trust != "UNREVIEWED" }
        .map { SkillEntry(it.row.name, it.content.description, it.row.pinned, it.row.updatedAt) } + mem()

    /** Cached Mem skills that no local skill of the same name shadows. They carry no date, so a local skill wins a tie. */
    suspend fun mem(): List<SkillEntry> {
        if (!memOn()) return emptyList()
        val local = dao.skillsOnce().map { it.name }.toSet()
        return dao.memCache().filter { it.name !in local }.map { SkillEntry(it.name, it.description) }
    }
    suspend fun setMem(rows: List<SkillMemRow>) = atomic { dao.clearMem(); dao.putMem(rows) }

    private fun toContent(name: String, v: SkillVersionRow, files: List<SkillFileRow>): SkillContent {
        val extra = (runCatching { Json.parseToJsonElement(v.extra).jsonObject }.getOrNull() ?: JsonObject(emptyMap())).map { it.key to it.value.jsonPrimitive.content }
        val tools = runCatching { Json.parseToJsonElement(v.allowedTools).jsonArray.map { it.jsonPrimitive.content } }.getOrDefault(emptyList())
        return SkillContent(name, v.description, v.body, tools, extra, files.map { SkillFileData(it.path, it.kind, it.text) })
    }

    // ---- writing -------------------------------------------------------------------------------

    private fun clean(c: SkillContent, tools: (String) -> ToolState): SkillContent {
        val s = SkillRules.sanitize(c)
        val (err, _) = SkillRules.check(s, tools)
        if (err.isNotEmpty()) throw SkillSaveError(err)
        return s
    }

    private suspend fun writeVersion(id: String, v: Int, c: SkillContent, origin: String, why: String, now: Long) {
        dao.insertVersion(SkillVersionRow(id, v, c.description, c.body, JsonArray(c.allowedTools.map { JsonPrimitive(it) }).toString(),
            JsonObject(c.extra.associate { it.first to JsonPrimitive(it.second) }).toString(), c.hash(), origin, why.take(SkillLimits.WHY), now))
        dao.deleteFiles(id, v)
        dao.insertFiles(c.files.map { SkillFileRow(id, v, it.path, it.kind, it.text, it.bytes) })
    }

    /** First save. [source] is LOCAL for the user's own text and IMPORT or MEM_COPY for text from outside, which starts off and unreviewed. */
    suspend fun create(content: SkillContent, source: String, origin: String, why: String, now: Long, tools: (String) -> ToolState = { ToolState.Ok }): SkillFull = atomic {
        val c = clean(content, tools)
        if (dao.byName(c.name) != null) throw SkillSaveError(listOf(Finding("name.exists", "name", "A skill named ${c.name} exists.")))
        if (dao.skillsOnce().size >= SkillLimits.SKILLS) throw SkillSaveError(listOf(Finding("skill.count", "name", "At most ${SkillLimits.SKILLS} skills.")))
        val id = SkillIds.ulid(now)
        val local = source == "LOCAL"
        dao.insert(SkillRow(id, c.name, 1, local, false, source, if (local) "MINE" else "UNREVIEWED", null, now, now))
        writeVersion(id, 1, c, origin, why, now)
        byId(id)!!
    }

    /**
     * Writes the next version. [reviewed] says the user read this text on a review screen (an edit or an approved proposal).
     * A non-local skill whose text is not reviewed goes back to off and unreviewed. Two quick edits merge into one version.
     */
    suspend fun saveVersion(id: String, content: SkillContent, origin: String, why: String, now: Long, reviewed: Boolean = false, tools: (String) -> ToolState = { ToolState.Ok }): SkillFull = atomic {
        val row = dao.byId(id) ?: throw SkillSaveError(listOf(Finding("skill.missing", "name", "That skill is gone.")))
        val c = clean(content.copy(name = row.name), tools)
        val head = dao.version(id, row.head)!!
        if (head.contentHash == c.hash()) return@atomic full(row)!!
        val merge = SkillVersions.shouldMerge(head.origin, head.createdAt, origin, now)
        val v = if (merge) row.head else row.head + 1
        writeVersion(id, v, c, origin, why.ifBlank { head.rationale }, now)
        if (!merge) SkillVersions.toDelete(dao.versions(id).map { it.v }).forEach { dao.deleteVersion(id, it); dao.deleteFiles(id, it) }
        val ok = row.source == "LOCAL" || reviewed || c.hash() == row.reviewedHash
        val upd = if (row.source == "LOCAL") row.copy(head = v, updatedAt = now)
            else if (ok) row.copy(head = v, updatedAt = now, trust = "REVIEWED", reviewedHash = c.hash())
            else row.copy(head = v, updatedAt = now, trust = "UNREVIEWED", enabled = false)
        dao.update(upd)
        dao.uses(id, SkillLimits.USES).filter { now - it.at <= 86_400_000L && !it.editedAfter }.forEach { dao.updateUse(it.copy(editedAfter = true)) }
        full(upd)!!
    }

    /** Restore writes a new version with the old content. History stays in order and nothing is rewritten. */
    suspend fun rollback(id: String, toV: Int, now: Long, tools: (String) -> ToolState = { ToolState.Ok }): SkillFull = atomic {
        val row = dao.byId(id) ?: throw SkillSaveError(listOf(Finding("skill.missing", "name", "That skill is gone.")))
        val old = full(row, toV) ?: throw SkillSaveError(listOf(Finding("version.missing", "version", "v$toV is gone.")))
        saveVersion(id, old.content, "ROLLBACK", "Restored v$toV", now, reviewed = false, tools = tools)
    }

    suspend fun setEnabled(id: String, on: Boolean) = atomic {
        val r = dao.byId(id) ?: return@atomic
        // An unreviewed skill is switched on only by the review screen.
        if (!on || r.trust != "UNREVIEWED") dao.update(r.copy(enabled = on))
    }
    suspend fun setPinned(id: String, on: Boolean) = atomic { dao.byId(id)?.let { dao.update(it.copy(pinned = on)) } ?: Unit }

    /** The user read the current version and tapped Enable. */
    suspend fun review(id: String, now: Long) = atomic {
        val r = dao.byId(id) ?: return@atomic
        val f = full(r)!!
        dao.update(r.copy(trust = "REVIEWED", reviewedHash = f.version.contentHash, enabled = true, updatedAt = now))
    }

    suspend fun delete(id: String) = atomic {
        dao.deleteUses(id); dao.deleteSuggestion(id); dao.deleteAllFiles(id); dao.deleteVersions(id); dao.delete(id)
    }

    /** After a backup restore: a skill whose text is not the text the user reviewed goes back to unreviewed and off. */
    suspend fun recheckTrust() = atomic {
        dao.skillsOnce().filter { it.source != "LOCAL" }.forEach { r ->
            val h = dao.version(r.id, r.head)?.contentHash
            if (r.trust == "REVIEWED" && h != r.reviewedHash) dao.update(r.copy(trust = "UNREVIEWED", enabled = false))
        }
    }

    // ---- backup --------------------------------------------------------------------------------

    /** The library as a backup carries it. Usage, proposals and the Mem cache stay on the phone. */
    suspend fun snapshot(): Triple<List<SkillRow>, List<SkillVersionRow>, List<SkillFileRow>> = Triple(dao.skillsOnce(), dao.allVersions(), dao.allFiles())

    /** Replaces the library. A restored skill whose text is not the text the user reviewed goes back to off and unreviewed. */
    suspend fun replaceAll(rows: List<SkillRow>, versions: List<SkillVersionRow>, files: List<SkillFileRow>) = atomic {
        dao.clearUses(); dao.clearSuggestions(); dao.clearFiles(); dao.clearVersions(); dao.clearSkills()
        dao.putSkills(rows); dao.putVersions(versions); dao.insertFiles(files)
        recheckTrust()
    }

    // ---- proposals -----------------------------------------------------------------------------

    suspend fun propose(id: String, baseV: Int, p: Proposal, now: Long) = atomic {
        dao.upsertSuggestion(SkillSuggestionRow(id, baseV, JsonObject(mapOf("description" to JsonPrimitive(p.description), "body" to JsonPrimitive(p.body))).toString(), p.why.take(SkillLimits.WHY), now))
    }
    /** Stores a proposal nobody asked for. It gives way to one already waiting and to a version written since it was requested. */
    suspend fun proposeIfFree(id: String, baseV: Int, p: Proposal, now: Long): Boolean = atomic {
        if (dao.byId(id)?.head != baseV || dao.suggestion(id) != null) false else { propose(id, baseV, p, now); true }
    }
    suspend fun suggestion(id: String): Pair<SkillSuggestionRow, Proposal>? = dao.suggestion(id)?.let { s -> read(s)?.let { s to it } }
    companion object {
        fun read(s: SkillSuggestionRow): Proposal? {
            val o = runCatching { Json.parseToJsonElement(s.proposal).jsonObject }.getOrNull() ?: return null
            return Proposal(o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(), s.rationale)
        }
    }
    suspend fun dropSuggestion(id: String) = dao.deleteSuggestion(id)

    /** Approve writes [content], the base text with the hunks the user kept. A proposal made against an older head is refused and dropped. */
    suspend fun approve(id: String, content: SkillContent, baseV: Int, why: String, now: Long, tools: (String) -> ToolState = { ToolState.Ok }): SkillFull = atomic {
        val row = dao.byId(id) ?: throw SkillSaveError(listOf(Finding("skill.missing", "name", "That skill is gone.")))
        if (row.head != baseV) { dao.deleteSuggestion(id); throw SkillSaveError(listOf(Finding("proposal.stale", "version", "Skill changed since this was proposed"))) }
        val r = saveVersion(id, content, "IMPROVE", why, now, reviewed = true, tools = tools)
        dao.deleteSuggestion(id)
        r
    }

    // ---- telemetry -----------------------------------------------------------------------------

    suspend fun logUse(skillId: String, v: Int, chat: String, via: String, tier: String, tokens: Int, now: Long): Long = atomic {
        val id = dao.insertUse(SkillUseRow(skillId = skillId, v = v, chat = SkillIds.chatHash(chat), at = now, via = via, tier = tier, tokens = tokens))
        val rows = dao.uses(skillId, 10_000)
        rows.filterIndexed { i, u -> i >= SkillLimits.USES || now - u.at > SkillLimits.USE_DAYS * 86_400_000L }.forEach { dao.deleteUse(it.id) }
        id
    }
    suspend fun updateUse(id: Long, f: (SkillUseRow) -> SkillUseRow) { dao.use(id)?.let { dao.updateUse(f(it)) } }
    /** The vote under an answer. It belongs to the newest use in a chat, never to a test run made since. */
    suspend fun vote(name: String, v: Int, up: Boolean, note: String): Boolean {
        val f = dao.byName(name) ?: return false
        val u = dao.usesOfVersion(f.id, v, SkillLimits.USES).firstOrNull { it.via != "TEST" } ?: return false
        dao.updateUse(u.copy(thumb = if (up) 1 else -1, corrected = if (up) u.corrected else "EXPLICIT", note = note.trim().take(200).ifBlank { u.note }))
        return true
    }
    suspend fun clearUses() = dao.clearUses()
    suspend fun clearUses(id: String) = dao.deleteUses(id)
    suspend fun uses(id: String, n: Int) = dao.uses(id, n)
}
