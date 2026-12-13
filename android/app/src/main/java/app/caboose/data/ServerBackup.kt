package app.caboose.data

import kotlinx.serialization.Serializable

/** A model server in a backup. Its key never is: [keyed] only says that it had one. */
@Serializable
data class ServerCopy(val id: String, val name: String, val url: String, val keyed: Boolean = false, val typed: List<TypedModel> = emptyList(), val paths: Map<String, String> = emptyMap())

fun Settings.serverCopies() = servers.map { ServerCopy(it.id, it.name, Address.clean(it.url)?.url ?: it.url, it.key.isNotEmpty() || it.needsKey, it.typed, it.paths) }

/**
 * The servers and jobs of a backup joined with those on this phone, whose keys stay. A server is the same one when its address is.
 * The main server of the file becomes the main one here, also at another address. The others are added and ask for their key. A file from before there could be several brings model names only.
 */
fun Settings.withServersFrom(d: BackupDoc, newId: () -> String = { java.util.UUID.randomUUID().toString().take(8) }): Settings {
    val home = main.id.ifEmpty { ModelServer.FIRST }
    val copies = d.modelServers.filter { it.url.isNotBlank() && it.id.isNotBlank() }.distinctBy { it.id }
    if (copies.isEmpty()) {
        fun m(job: ModelJob, name: String) = job to JobPick("", if (name == job.usual) "" else name)
        return copy(jobs = mapOf(ModelJob.Chat to JobPick("", d.chatModel), m(ModelJob.Images, d.imageModel), m(ModelJob.Stt, d.sttModel), m(ModelJob.Tts, d.ttsModel)))
    }
    val ran = copies.first().id
    // Not when the main server here is another one of the file: then the file's main server is added like the rest.
    val swap = copies.none { it.id != ran && Address.same(it.url, main.url) }
    val ids = HashMap<String, String>()
    var out = this
    copies.forEach { c ->
        val here = servers.firstOrNull { Address.same(it.url, c.url) } ?: if (c.id == ran && swap) server(home) else null
        if (here != null) {
            ids[c.id] = here.id
            // What was typed is about the server at that address, not about the one that takes its place.
            if (Address.same(here.url, c.url)) out = out.put(c.typed.fold(out.server(here.id)!!) { s, t -> ModelJob.of(t.job)?.let { s.type(t.model, it) } ?: s }.let { s ->
                // A name somebody gave wins over the host name, which is only the default.
                val name = if (s.name == Address.host(s.url) && c.name.isNotBlank() && out.servers.none { it.id != s.id && it.name.equals(c.name, true) }) c.name else s.name
                s.copy(paths = c.goodPaths() + s.paths, name = name)
            })
        } else {
            val id = if (c.id == ran && swap) home else c.id.takeIf { it != home && out.server(it) == null } ?: newId()
            val name = c.name.ifBlank { Address.host(c.url) }
            ids[c.id] = id
            out = out.put(ModelServer(id, c.url, if (out.servers.none { it.name.equals(name, true) }) name else "$name 2", needsKey = c.keyed, typed = c.typed, paths = c.goodPaths()))
        }
    }
    out = out.copy(jobs = emptyMap(), servers = out.servers.sortedBy { it.id != ids[ran] }).choose(ModelJob.Chat, d.chatModel, out.main.id)
    d.jobs.forEach { (k, p) -> ModelJob.of(k)?.let { out = out.choose(it, p.model, ids[p.server] ?: out.main.id) } }
    return out
}

/** A backup can be edited by hand, so its paths are held to what the form would take. */
private fun ServerCopy.goodPaths() = paths.mapNotNull { (k, v) -> if (ModelJob.of(k) == null && k != ModelServer.EDITS) null else Address.path(v, "")?.let { p -> k to p } }.toMap()
