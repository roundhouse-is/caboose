package app.caboose.ui

import app.caboose.agent.HomeStart
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tri
import app.caboose.data.Address
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings

/**
 * Who answers while somebody's own computer is away. The person is asked once, because the chat then goes to another computer and a
 * service can cost money. Without a yes nothing goes there, and the message waits.
 */
object Spare {
    sealed interface Now { val pick: JobPick; val name: String }
    /** Nobody said yet whether [pick] may answer. [pays]: it is not known to be a program at home, so it may cost money. */
    data class Ask(override val pick: JobPick, override val name: String, val pays: Boolean) : Now
    /** It may, and it can. */
    data class Use(override val pick: JobPick, override val name: String) : Now

    /** The own computer that chats run on, or null when they run anywhere else. */
    fun home(s: Settings, lists: Map<String, SavedList>): ModelServer? = Jobs.use(s, ModelJob.Chat, lists)?.let { u -> u.server.takeIf { HomeStart.program(it, u.model, lists) != null } }

    /** Servers that could stand in. One on the same computer is as far away as the first. */
    private fun others(s: Settings, home: ModelServer) = s.servers.filter { it.ready && it.id != home.id && Address.host(it.url) != Address.host(home.url) }
    /** Null when the computer is there, when the phone has no network, while nobody else can be reached, and after a no to everybody who can. */
    fun now(s: Settings, lists: Map<String, SavedList>, links: Map<String, LinkNote>, network: Boolean): Now? {
        val home = home(s, lists) ?: return null
        if (!network || links[home.id]?.link != Link.Down) return null
        val there = others(s, home).filter { links[it.id]?.link == Link.Ok }.sortedBy { it.id != s.lastAsked.server }.mapNotNull { sv -> model(s, sv, lists[sv.id])?.let { sv to JobPick(sv.id, it) } }
        return there.firstOrNull { (sv, _) -> yes(s, sv) }?.let { (sv, pick) -> Use(pick, sv.name) }
            ?: there.firstOrNull { (sv, _) -> sv.url !in s.spares }?.let { (sv, pick) -> Ask(pick, sv.name, pays = lists[sv.id]?.program == null) }
    }
    private fun yes(s: Settings, sv: ModelServer) = !s.spares[sv.url].isNullOrEmpty()

    /** The servers to look at now: only their answer tells whether there is anything to ask, or to use. After a no they are left alone. */
    fun due(s: Settings, lists: Map<String, SavedList>, links: Map<String, LinkNote>): List<String> {
        val home = home(s, lists)?.takeIf { links[it.id]?.link == Link.Down } ?: return emptyList()
        return others(s, home).filter { sv -> links[sv.id]?.link.let { if (yes(s, sv)) it != Link.Ok else sv.url !in s.spares && it == null } }.map { it.id }
    }

    /** A yes is for the one that was named. Who would rather wait is not asked about the next one either, until there is a new server. */
    fun answer(s: Settings, a: Ask, yes: Boolean, lists: Map<String, SavedList>): Settings {
        val sv = s.server(a.pick.server) ?: return s
        return s.copy(spares = s.spares + if (yes) mapOf(sv.url to a.pick.model) else home(s, lists)?.let { h -> others(s, h).filter { it.url !in s.spares }.associate { it.url to "" } }.orEmpty())
    }

    /** The model that was agreed on, else the one asked last there, else the usual one of that server. */
    private fun model(s: Settings, sv: ModelServer, list: SavedList?): String? {
        val there = ServerLogic.options(sv, list, ModelJob.Chat)
        return listOf(s.spares[sv.url], s.lastAsked.model.takeIf { s.lastAsked.server == sv.id }).firstOrNull { it in there }
            ?: ServerLogic.modelOn(s.copy(jobs = emptyMap()), sv, list, ModelJob.Chat)?.ifEmpty { ModelJob.Chat.usual }?.takeIf { it in there } ?: Jobs.fallback(there, sv.service?.auto)
    }

    /** A message with a photo waits rather than go to a model that cannot see it. */
    fun reads(pick: JobPick, photo: Boolean, lists: Map<String, SavedList>): Boolean = !photo || Router.vision(pick.model, lists[pick.server]) != Tri.No

    fun title(a: Ask) = "Ask ${a.name} while your computer is away?"
    fun body(a: Ask) = "Your chat then goes to ${a.pick.model} on ${a.name}${if (a.pays) ", and that may cost money" else ""}. Caboose remembers your answer."

    /** The switches in Settings: each server that was asked about, and whether it may answer. */
    fun asked(s: Settings, lists: Map<String, SavedList>): List<Pair<ModelServer, Boolean>> = home(s, lists)?.let { h -> others(s, h).filter { it.url in s.spares }.map { it to yes(s, it) } }.orEmpty()
    /** [on] goes back to the model that was last used there, or to the usual one. */
    fun set(s: Settings, sv: ModelServer, on: Boolean, lists: Map<String, SavedList>): Settings = s.copy(spares = s.spares + (sv.url to if (on) model(s, sv, lists[sv.id]) ?: ModelJob.Chat.usual else ""))
}
