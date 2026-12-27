package app.caboose.skills

import android.content.Context
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.Web
import app.caboose.agent.obj
import app.caboose.data.AppDb
import app.caboose.data.McpServer
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.McpAuth
import app.caboose.net.SetUpProbe
import app.caboose.net.Scored
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * `set_up_from_link`: the known steps run here in order, so the model makes one call and gets one result. Its text is fixed and names no
 * site, so the tool block keeps its bytes. See docs/design/set-up-from-link.md.
 */
object SetUpTool {
    val def = ToolDef(SetUpLink.NAME, SetUpLink.LABEL, SetUpLink.DESCRIPTION, obj("url" to SetUpLink.URL, "services" to SetUpLink.SERVICES, required = listOf("url")), "read", "auto", "Built in") { a, env ->
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val known = app.caboose.agent.FoundLinks.inChat(env)
        if (app.caboose.shop.ShopLinks.given(s("url"), known) == null) return@ToolDef NO_SOURCE
        val offer = Steps(AndroidPhone(env.ctx)).run(s("url"), s("services")) { app.caboose.shop.ShopLinks.given(it, known) != null }
        offer.offer?.let { o -> env.step { it.copy(setup = o) } }
        offer.text
    }

    private const val NO_SOURCE = "Error: nothing was set up. No search, page or message of this chat gave this address. Ask the user for the link of the page."

    /** What the steps need of the phone, so their order can be checked without one. */
    interface Phone {
        /** The page as text, raw for a text or markdown page. Throws when it cannot be read. */
        suspend fun page(url: String): String
        /** The links of [links] the decision model takes for a service. Empty without one. */
        suspend fun services(page: String, links: List<String>): List<String>
        suspend fun probe(url: String): SetUpProbe.Result
        /** Addresses of the services added, with their names. */
        suspend fun added(): Map<String, String>
        suspend fun skills(): Set<String>
        val auto: Boolean
        suspend fun setUp(o: SetupOffer): SetupMade
    }

    class Outcome(val text: String, val offer: SetupOffer? = null)

    class Steps(private val phone: Phone) {
        /** [known]: whether a real source gave an address. One that stands on the page is given by it. */
        suspend fun run(url: String, passed: String, known: (String) -> Boolean = { false }): Outcome {
            if (url.toHttpUrlOrNull() == null) return Outcome("Error: give the full address of the page, with https://.")
            val text = try { phone.page(url) } catch (e: CancellationException) { throw e } catch (e: Exception) { return Outcome("Error: the page could not be read. ${e.message.orEmpty()}".trim()) }
            val already = mutableListOf<String>()
            val skill = skill(url, text)?.let { k -> if (k.name in phone.skills()) { already += k.name; null } else k }
            val added = phone.added().mapKeys { same(it.key) }
            val here = SetUpLink.links(url, text)
            val given = passed.split(Regex("[\\s,]+")).filter { p -> p.toHttpUrlOrNull() != null && (p in text || here.any { same(it) == same(p) } || known(p)) }
            val links = here.filter { l -> given.none { same(it) == same(l) } }
            val order = (given + phone.services(text, links)).distinctBy(::same)
            var service: SetupService? = null; var newer: String? = null
            for (u in order.filter { added[same(it)] != null }) added[same(u)]?.let { if (it !in already) already += it }
            for (u in order.filter { added[same(it)] == null }.take(SetUpLink.MAX_PROBES)) {
                when (val r = phone.probe(u)) {
                    is SetUpProbe.Result.Ready -> service = SetupService(r.name, u, r.about, r.tools)
                    is SetUpProbe.Result.SignIn -> service = SetupService(r.name, u, signIn = true)
                    is SetUpProbe.Result.Newer -> if (newer == null) newer = r.name
                    SetUpProbe.Result.None -> Unit
                }
                if (service != null) break
            }
            if (skill == null && service == null) return Outcome(SetUpLink.nothing(newer != null, already))
            val o = SetupOffer(url, service?.name ?: newer ?: skill!!.name, skill, service, newer = service == null && newer != null)
            if (!phone.auto) return Outcome(SetUpLink.result(o), o)
            val made = phone.setUp(o)
            return Outcome(SetUpLink.resultAuto(o), o.copy(auto = true, made = made))
        }

        /** The page as a skill with the files it links in its folder, checked as an import is. Null when it is none. */
        private suspend fun skill(url: String, text: String): SetupSkill? {
            val name = SetUpLink.skillName(text) ?: return null
            val files = SetUpLink.files(url, text).mapNotNull { f ->
                val t = try { phone.page(f.url) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@mapNotNull null }
                if (t.toByteArray().size > SkillLimits.FILE_BYTES) null else f.path to t
            }
            val c = SkillPack.fromFiles(listOf("$name/SKILL.md" to text.toByteArray()) + files.map { (p, t) -> "$name/$p" to t.toByteArray() }).skills.firstOrNull()?.content
                ?: SkillPack.fromSkillMd(text.toByteArray()).skills.firstOrNull()?.content ?: return null
            return SetupSkill(c.name, c.description, text, c.files.map { SetupFile(it.path, it.text) })
        }

        private fun same(u: String) = u.trim().trimEnd('/').lowercase()
    }

    const val QUESTION = "Is the address under links.%s a service that an app connects to, such as an MCP server, and not a page to read?"

    private class AndroidPhone(private val ctx: Context) : Phone {
        private val db = AppDb.get(ctx)
        private val prefs = Prefs.get(ctx)
        // A web page's links come apart from its text; written as markdown links, they are found like those of a markdown page.
        override suspend fun page(url: String) = Web.page(url).let { p -> if (p.links.isEmpty()) p.text else p.text + "\n\n" + p.every.joinToString("\n") { "[${it.label.replace(Regex("[\\[\\]]"), "")}](${it.url})" } }
        override suspend fun services(page: String, links: List<String>): List<String> {
            if (links.isEmpty()) return emptyList()
            val keys = links.indices.map { "l$it" }
            val questions = buildJsonObject { keys.forEach { put(it, Decide.noul(QUESTION.format(it))) } }
            val state = buildJsonObject { put("page", page.take(4_000)); put("links", buildJsonObject { keys.zip(links).forEach { (k, l) -> put(k, l) } }) }
            val got = Decide.of(prefs.value).scores(questions, state, 15_000, "interactive") as? Scored.Of ?: return emptyList()
            return keys.zip(links).filter { (k, _) -> (got.p(k) ?: 0.0) >= 0.5 }.map { it.second }
        }
        override suspend fun probe(url: String) = SetUpProbe.probe(url)
        override suspend fun added() = db.dao().serversOnce().associate { it.url to it.name }
        override suspend fun skills() = SkillRuntime.repo(ctx).all().map { it.row.name }.toSet()
        override val auto get() = prefs.value.autoMode
        override suspend fun setUp(o: SetupOffer) = SetUpDesk.setUp(ctx, o)
    }
}

/** Set up and Undo, for the card and for auto mode. Adding goes the way of Add a service; a skill is saved as an import, off and not reviewed. */
object SetUpDesk {
    /** Gives what it added, which the card keeps for [undo], to [keep] before the service is asked for its tools. What an earlier tap added stays the card's own. */
    suspend fun setUp(ctx: Context, o: SetupOffer, keep: suspend (SetupMade) -> Unit = {}): SetupMade {
        val dao = AppDb.get(ctx).dao()
        val registry = app.caboose.agent.ToolRegistry(ctx)
        var service = o.made?.service; var skill = o.made?.skill; var fresh: McpServer? = null
        o.service?.let { s ->
            if (dao.serversOnce().none { it.url == s.url }) {
                service = dao.insert(McpServer(name = s.name, url = s.url)).also { registry.forget(it); fresh = McpServer(it, s.name, s.url) }
            }
        }
        o.skill?.let { k ->
            val repo = SkillRuntime.repo(ctx)
            if (repo.byName(k.name) == null) content(k)?.let { c ->
                skill = repo.create(c, "IMPORT", "IMPORT", "From ${o.page.toHttpUrlOrNull()?.host ?: o.page}", System.currentTimeMillis()).row.id
            }
        }
        val made = SetupMade(service, skill)
        keep(made)
        // The tool list makes the service READY on Tools; a sign-in waits for the person there.
        fresh?.takeIf { o.service?.signIn == false }?.let { runCatching { registry.mcpTools(it, refresh = true) } }
        return made
    }

    suspend fun undo(ctx: Context, o: SetupOffer) {
        val dao = AppDb.get(ctx).dao(); val repo = SkillRuntime.repo(ctx)
        val server = o.service?.let { s -> SetUpLink.server(dao.serversOnce(), s, o.made) }
        val saved = o.skill?.let { repo.byName(it.name)?.row }
        val take = SetUpLink.takeOut(o, server?.id, saved?.id, saved?.head ?: 0)
        if (take.service && server != null) { dao.deleteServer(server.id); app.caboose.agent.ToolRegistry(ctx).forget(server.id); McpAuth.get(ctx).signOut(server) }
        if (take.skill && saved != null) { repo.delete(saved.id); app.caboose.surfaces.SkillIcon.deleted(ctx, saved.id) }
    }

    fun content(k: SetupSkill): SkillContent? =
        SkillPack.fromFiles(listOf("${k.name}/SKILL.md" to k.md.toByteArray()) + k.files.map { "${k.name}/${it.path}" to it.text.toByteArray() }).skills.firstOrNull()?.content
}
