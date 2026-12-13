package app.caboose.skills

import app.caboose.agent.*
import app.caboose.data.Settings
import app.caboose.net.Rh
import kotlinx.coroutines.CancellationException

enum class Verdict { Wait, Fine, Improve }

/** When a skill's use earns an improvement request. Numbers from docs/architecture/skills.md. */
object SuggestRule {
    /** 0 is off. */
    val CHOICES = listOf(0, 5, 10, 20)
    /** On from the start: skills are meant to get better with use, and nothing changes until the user approves it. */
    const val DEFAULT = 10
    /** Requests a day over the whole library, failed ones included. */
    const val DAILY = 3

    /** UNKNOWN means the chat ended before the outcome was known. It counts as a use and never as a failure. */
    fun bad(u: SkillUseRow) = u.outcome == "TOOL_ERROR" || u.outcome == "STOPPED" || u.corrected == "EXPLICIT" || u.thumb == -1

    fun verdict(uses: List<SkillUseRow>, since: Long, every: Int): Verdict {
        val c = uses.filter { it.via != "TEST" && it.at > since }
        return when {
            every <= 0 || c.size < every -> Verdict.Wait
            c.count(::bad) * 10 >= c.size * 3 -> Verdict.Improve
            else -> Verdict.Fine
        }
    }
}

/** What has to outlive the process: when each skill was last checked, and how many requests went out today. */
interface SuggestStore {
    fun checkedAt(id: String): Long
    fun setChecked(id: String, at: Long)
    /** Counts one request. False when today's are used up. */
    fun takeRequest(now: Long): Boolean
}

/** Looks at recorded use and stores at most one proposal per skill. It never writes a version. */
class SkillSuggest(private val repo: SkillRepo, private val store: SuggestStore, private val every: Int, private val now: () -> Long = System::currentTimeMillis) {
    /** Skills that went wrong often enough. One that is going well is marked as checked and costs nothing. */
    suspend fun due(): List<SkillFull> = repo.all().filter { f ->
        if (!f.row.enabled || f.row.trust == "UNREVIEWED" || repo.suggestion(f.row.id) != null) return@filter false
        when (SuggestRule.verdict(repo.uses(f.row.id, SkillLimits.USES), maxOf(f.version.createdAt, store.checkedAt(f.row.id)), every)) {
            Verdict.Wait -> false
            Verdict.Fine -> { store.setChecked(f.row.id, now()); false }
            Verdict.Improve -> true
        }
    }

    /** One request per skill. A failed request ends the pass and leaves the skill due, so the next pass tries again within the daily limit. */
    suspend fun improve(due: List<SkillFull>, ask: suspend (SkillFull, List<SkillUseRow>) -> Proposal?): Int {
        var made = 0
        for (f in due) {
            if (!store.takeRequest(now())) break
            val uses = repo.uses(f.row.id, SkillLimits.USES).filter { it.via != "TEST" }.take(5)
            val p = try { ask(f, uses) } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            store.setChecked(f.row.id, now())
            // A proposal the save check would refuse could only be dismissed, so it is not shown.
            if (p == null || SkillRules.check(SkillRules.sanitize(f.content.copy(description = p.description, body = p.body))).first.isNotEmpty()) continue
            if (repo.proposeIfFree(f.row.id, f.row.head, p, now())) made++
        }
        return made
    }
}

/** The improvement request, shared by the Improve button and the check after use. */
object SkillImprove {
    /** The model for an unattended request, or null. Only a small model or a local one: without either, the pick falls back to the chat's model, which may be a costly one. */
    fun autoPick(s: Settings): Pick? = Router.pick(Action.Background, s, "").takeIf { Catalog.small("").isNotEmpty() || Catalog.find(it.model)?.local == true }

    /** Null when the model suggests nothing usable or nothing new. */
    suspend fun ask(s: Settings, pick: Pick, f: SkillFull, uses: List<SkillUseRow>, want: String): Proposal? =
        usable(f.content, SkillDigest.parse(Rh(s).ask(pick.model, SkillDigest.SYSTEM, SkillDigest.request(SkillDigest.build(f.content, uses), want), "skill-improve", pick.intent, 2_000, Tally(20_000))))

    fun usable(base: SkillContent, p: Proposal?): Proposal? =
        p?.takeIf { it.body.isNotBlank() && (it.description != base.description || it.body != base.body) }
}
