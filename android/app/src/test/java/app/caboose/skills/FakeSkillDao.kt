package app.caboose.skills

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** An in-memory stand-in for the Room DAO, so the library logic runs on the JVM. Keeps the same rules: unique name, replace on conflict. */
class FakeSkillDao : SkillDao {
    val rows = LinkedHashMap<String, SkillRow>()
    val vers = LinkedHashMap<Pair<String, Int>, SkillVersionRow>()
    val fls = LinkedHashMap<Triple<String, Int, String>, SkillFileRow>()
    val useRows = LinkedHashMap<Long, SkillUseRow>()
    val sugg = LinkedHashMap<String, SkillSuggestionRow>()
    private var next = 1L

    override fun skills(): Flow<List<SkillRow>> = flowOf(rows.values.toList())
    override suspend fun skillsOnce() = rows.values.sortedBy { it.name }
    override suspend fun byName(n: String) = rows.values.firstOrNull { it.name == n }
    override suspend fun byId(id: String) = rows[id]
    override fun byIdFlow(id: String) = flowOf(rows[id])
    override suspend fun insert(s: SkillRow) { check(byName(s.name) == null) { "unique name" }; rows[s.id] = s }
    override suspend fun update(s: SkillRow) { rows[s.id] = s }
    override suspend fun delete(id: String) { rows.remove(id) }

    override suspend fun version(id: String, v: Int) = vers[id to v]
    override suspend fun versions(id: String) = vers.values.filter { it.skillId == id }.sortedByDescending { it.v }
    override fun versionsFlow(id: String) = flowOf(vers.values.filter { it.skillId == id }.sortedByDescending { it.v })
    override suspend fun insertVersion(v: SkillVersionRow) { vers[v.skillId to v.v] = v }
    override suspend fun deleteVersion(id: String, v: Int) { vers.remove(id to v) }
    override suspend fun deleteVersions(id: String) { vers.keys.removeAll { it.first == id } }
    override suspend fun allVersions() = vers.values.toList()

    override suspend fun files(id: String, v: Int) = fls.values.filter { it.skillId == id && it.v == v }.sortedBy { it.path }
    override suspend fun insertFiles(f: List<SkillFileRow>) { f.forEach { fls[Triple(it.skillId, it.v, it.path)] = it } }
    override suspend fun deleteFiles(id: String, v: Int) { fls.keys.removeAll { it.first == id && it.second == v } }
    override suspend fun deleteAllFiles(id: String) { fls.keys.removeAll { it.first == id } }
    override suspend fun allFiles() = fls.values.toList()

    override suspend fun insertUse(u: SkillUseRow): Long { val id = next++; useRows[id] = u.copy(id = id); return id }
    override suspend fun updateUse(u: SkillUseRow) { useRows[u.id] = u }
    override suspend fun use(id: Long) = useRows[id]
    override suspend fun uses(id: String, n: Int) = useRows.values.filter { it.skillId == id }.sortedWith(compareByDescending<SkillUseRow> { it.at }.thenByDescending { it.id }).take(n)
    override fun usesFlow(id: String, n: Int) = flowOf(useRows.values.filter { it.skillId == id }.take(n))
    override suspend fun usesOfVersion(id: String, v: Int, n: Int) = useRows.values.filter { it.skillId == id && it.v == v }.sortedWith(compareByDescending<SkillUseRow> { it.at }.thenByDescending { it.id }).take(n)
    override suspend fun allUses() = useRows.values.toList()
    override fun recentCount(id: String, since: Long) = flowOf(useRows.values.count { it.skillId == id && it.at >= since && it.via != "TEST" })
    override suspend fun deleteUse(id: Long) { useRows.remove(id) }
    override suspend fun deleteUses(id: String) { useRows.values.removeAll { it.skillId == id } }
    override suspend fun clearUses() { useRows.clear() }

    override suspend fun upsertSuggestion(s: SkillSuggestionRow) { sugg[s.skillId] = s }
    override suspend fun suggestion(id: String) = sugg[id]
    override fun suggestionFlow(id: String) = flowOf(sugg[id])
    override fun suggestions() = flowOf(sugg.values.toList())
    override suspend fun deleteSuggestion(id: String) { sugg.remove(id) }
    val memRows = LinkedHashMap<String, SkillMemRow>()
    override suspend fun memCache() = memRows.values.sortedBy { it.name }
    override fun memCacheFlow() = flowOf(memRows.values.sortedBy { it.name })
    override suspend fun putMem(r: List<SkillMemRow>) { r.forEach { memRows[it.name] = it } }
    override suspend fun clearMem() { memRows.clear() }
    override suspend fun putSkills(r: List<SkillRow>) { r.forEach { rows[it.id] = it } }
    override suspend fun putVersions(r: List<SkillVersionRow>) { r.forEach { vers[it.skillId to it.v] = it } }
    override suspend fun clearSkills() { rows.clear() }
    override suspend fun clearVersions() { vers.clear() }
    override suspend fun clearFiles() { fls.clear() }
    override suspend fun clearSuggestions() { sugg.clear() }
}

/** The five skills from the test vectors. All enabled and MINE, none pinned. updated_at, newest first: recipe-scaler, trip-packing, invoice-chaser, weekly-report, email-triage. */
object Vectors {
    val skills = listOf(
        "email-triage" to "Sort the inbox into reply today, later and ignore.",
        "weekly-report" to "Build the weekly status report from calendar and notes. Use when asked for a weekly update or status summary.",
        "invoice-chaser" to "Draft a polite payment reminder for an overdue invoice.",
        "trip-packing" to "Make a packing list for a trip based on weather and length.",
        "recipe-scaler" to "Scale a recipe to a different number of servings.",
    )
    fun entries(without: Set<String> = emptySet()) = skills.mapIndexed { i, (n, d) -> SkillEntry(n, d, false, 1000L + i) }.filter { it.name !in without }

    suspend fun seed(repo: SkillRepo, body: (String) -> String = { "Steps for $it." }): SkillRepo {
        skills.forEachIndexed { i, (n, d) -> repo.create(SkillContent(n, d, body(n)), "LOCAL", "CREATE", "", 1000L + i) }
        return repo
    }
}
