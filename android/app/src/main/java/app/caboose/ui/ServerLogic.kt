package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.agent.Jobs
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.agent.SendQueue
import app.caboose.agent.Use
import app.caboose.data.Address
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Checked
import app.caboose.net.HomeProgram
import app.caboose.net.NeedsPicture
import app.caboose.net.Service
import app.caboose.speech.EarCan
import app.caboose.speech.EarModel
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import app.caboose.speech.megabytes

/** The words and rules of the server screens, apart from how they are drawn. */
object ServerLogic {
    const val KEY_SHUT = "Its key does not open right now."
    /** For a check with an empty key field while the saved key does not open: the answer would be about no key. */
    val notAsked get() = Card(LampTone.Red, "Not checked", "The saved key does not open right now, so the server was not asked. Try again, or paste the key.")
    fun notSaved(why: String) = Card(LampTone.Red, "Not saved", why)
    data class Card(val tone: LampTone, val title: String, val body: String = "", /** For whoever has to find the cause. */ val fine: String = "")

    private fun count(n: Int) = if (n == 1) "1 model" else "$n models"
    /** "a, b and c". */
    fun join(l: List<String>) = if (l.size < 2) l.firstOrNull().orEmpty() else l.dropLast(1).joinToString(", ") + " and " + l.last()
    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    /** [guessed] is true when no scheme was typed, so only https was tried. [chat] is the model a names-only probe kept. */
    fun card(c: Checked, guessed: Boolean = false, chat: String = "", phoneSpeaks: Boolean = PhoneVoice.ready, ear: EarCan = PhoneEar.can, system: Boolean = SystemEar.available): Card = when (c) {
        is Checked.Listed -> when {
            c.list.state != ListState.Names -> Card(LampTone.Green, "Connected, ${count(c.list.models.size)}", offers(c.list, phoneSpeaks, ear, system))
            chat.isNotBlank() -> Card(LampTone.Green, "Connected, ${count(c.list.models.size)}", "Chats now use $chat.")
            else -> Card(LampTone.Amber, "Trying each model")
        }
        Checked.NoList -> Card(LampTone.Amber, "It answers, but has no model list", "Type the model names yourself.")
        Checked.Empty -> Card(LampTone.Amber, "Connected, no models", "Add a model on the server, then check again.")
        Checked.Refused -> Card(LampTone.Red, "The server refused this key")
        is Checked.NotAllowed -> Card(LampTone.Red, if (c.key) "The server refused this key" else "The server does not allow this", c.said.trim().ifEmpty { "It took the call and said no (403). It gave no reason." })
        Checked.BadKey -> app.caboose.net.ServerKey.BAD.split(". ").let { (what, how) -> Card(LampTone.Red, what, how) }
        Checked.NoPlan -> Card(LampTone.Red, "This key has no plan there", "Make a key in the workspace that has the plan, then paste it.")
        Checked.NeedsKey -> Card(LampTone.Red, "This server needs a key")
        Checked.NotAServer -> Card(LampTone.Red, "No model server at this address", "Something answered, but not with a model list.")
        is Checked.Trouble -> Card(LampTone.Red, "The server has a fault", "It answered with error ${c.code}. Check again in a moment.")
        Checked.NoAnswer -> Card(LampTone.Red, "Cannot reach this address", if (guessed) "Only https was tried. A server at home often uses http." else "")
        Checked.Shut -> Card(LampTone.Red, "The computer is there, but lets nobody in", "No model server is open to other devices at this address. The program may only answer its own computer.")
        Checked.NoName -> Card(LampTone.Red, "Cannot reach this address", "No server has this name. Is this phone on the right network?")
        is Checked.Waits -> Card(LampTone.Red, c.said)
        Checked.BadAddress -> Card(LampTone.Red, "This is not a valid address")
    }

    /** What the server says it has. It is not proof that a model works, so the word is "lists". */
    /** Every chat model can give a second opinion or run research, and realtime voice is picked from realtime models only, so a list says nothing new about those jobs. */
    private val listed = ModelJob.entries - ModelJob.Second - ModelJob.Research - ModelJob.Live

    fun offers(l: SavedList, phoneSpeaks: Boolean = PhoneVoice.ready, ear: EarCan = PhoneEar.can, system: Boolean = SystemEar.available): String {
        if (l.state != ListState.Full) return if (l.state == ListState.None) "It has no model list." else "It gives names but not what each model does."
        val (yes, missing) = listed.partition { l.forJob(it).isNotEmpty() }
        val phoneListens = ear == EarCan.Hear || (ear == EarCan.No && system)
        val loadListens = ear == EarCan.Load
        val coversStt = ModelJob.Stt in missing && (phoneListens || loadListens)
        val coversTts = ModelJob.Tts in missing && phoneSpeaks
        val speech = when {
            coversStt && coversTts && loadListens -> "Speech: this phone speaks, and listens after a download."
            coversStt && coversTts -> "Speech: this phone listens and speaks."
            coversStt && loadListens -> "Speech: this phone listens after a download."
            coversStt -> "Speech: this phone listens."
            coversTts -> "Speech: this phone speaks."
            else -> null
        }
        val no = missing.filterNot { (it == ModelJob.Stt && coversStt) || (it == ModelJob.Tts && coversTts) }
        return listOfNotNull(
            yes.takeIf { it.isNotEmpty() }?.let { "Lists: " + it.joinToString(", ") { j -> j.noun } + "." },
            speech,
            no.takeIf { it.isNotEmpty() }?.let { "Does not list: " + it.joinToString(", ") { j -> j.noun } + "." },
        ).joinToString("\n")
    }

    fun probing(model: String, n: Int, count: Int): Card =
        Card(LampTone.Amber, "Trying each model, $n\u00A0of\u00A0$count", model)

    fun noAnswer(count: Int, model: String): Card = Card(LampTone.Red, "No model answered",
        if (count == 1) "The model $model did not answer. Check that the server runs it, then try again."
        else "None of the $count models answered. Check that the server runs a chat model, then try again.")

    fun noteNameModel(c: Checked, chat: String): String {
        val n = (c as? Checked.Listed)?.list?.models?.size ?: 0
        return "Your server does not say which model makes pictures or speaks. Name one if it has one."
    }

    /** Why a feature is not there: the server has nothing for [job], or only a person can say what it has. */
    fun none(list: SavedList?, job: ModelJob) = if (list?.state == ListState.Names) "Your server does not say which model does this. Name one in Settings, Server, if it has one."
        else if (list?.open(job) == true) "Name a model for it in Settings, if your server has one." else "Not from this server."

    /** The jobs [id] does now. One that falls to it only because nothing was chosen counts when the server can do it. */
    fun jobsOf(s: Settings, id: String, lists: Map<String, SavedList>): List<ModelJob> = ModelJob.entries.filter {
        s.of(it).id == id && (if (it == ModelJob.Live) s.jobs[it] != null && Jobs.use(s, it, lists) != null else Jobs.use(s, it, lists) != null)
    }

    /** "Images need it." */
    fun needs(jobs: List<ModelJob>): String {
        if (jobs.isEmpty()) return ""
        val one = jobs.size == 1 && jobs[0] in setOf(ModelJob.Stt, ModelJob.Tts)
        return cap(join(jobs.map { if (it == ModelJob.Chat) "chats" else it.noun })) + if (one) " needs it." else " need it."
    }

    /** The line under a server's name. */
    fun status(s: Settings, sv: ModelServer, link: LinkNote?, network: Boolean, lists: Map<String, SavedList>): Pair<LampTone, String> {
        val jobs = jobsOf(s, sv.id, lists); val list = lists[sv.id]
        val why = if (s.servers.size > 1 && jobs.isNotEmpty()) " " + needs(jobs) else ""
        return when {
            sv.notNow -> LampTone.Red to "$KEY_SHUT$why"
            (sv.needsKey || link?.link == Link.Refused) && sv.service == Service.OpenRouter -> LampTone.Red to "Signed out.$why"
            sv.login.isNotEmpty() && sv.needsKey -> LampTone.Red to "Signed out.$why"
            sv.login.isNotEmpty() && link?.link == Link.Refused -> LampTone.Red to "ChatGPT said no.$why"
            sv.needsKey -> LampTone.Red to "Needs its key.$why"
            // The chats run there, so it is asked, and its own line says the rest.
            (link == null || link.link == Link.Unknown) && sv.computer != null -> LampTone.Amber to "Checking"
            link == null || link.link == Link.Unknown -> LampTone.Grey to if (jobs.isEmpty()) "Not used" else "Not checked"
            link.link == Link.Checking -> LampTone.Amber to "Checking"
            link.link == Link.Refused -> LampTone.Red to "Refused its key.$why"
            link.link == Link.Down -> LampTone.Red to (if (network) "Not answering." else "No network.") + why
            list == null || list.state == ListState.None -> LampTone.Green to "Connected, no model list"
            else -> LampTone.Green to "Connected, " + if (list.models.isEmpty()) "no models" else count(list.models.size)
        }
    }

    /** What What works calls the server that chats run on. */
    fun connectedName(s: Settings, lists: Map<String, SavedList>): String = serverTitle(s, lists) ?: "your server at ${Address.host(s.main.url)}"

    /** The name of the chat server in the away line: the name the person gave, else Your server, or the host with several such servers. */
    fun chatAwayName(s: Settings): String {
        val sv = s.of(ModelJob.Chat)
        val host = Address.host(sv.url)
        val authority = sv.url.substringAfter("://").substringBefore('/')
        val name = sv.name.trim()
        if (name.isNotEmpty() && !name.equals(host, ignoreCase = true) && !name.equals(authority, ignoreCase = true)) return name
        return if (s.servers.size > 1) host.ifBlank { "Your server" } else "Your server"
    }

    /** The green line keeps the address short; What works names the server in full. */
    fun connectedLineName(s: Settings, lists: Map<String, SavedList>): String = serverTitle(s, lists) ?: Address.host(s.main.url)

    private fun serverTitle(s: Settings, lists: Map<String, SavedList>): String? {
        val sv = s.main
        return if (sv.login.isNotEmpty()) "your ChatGPT plan" else if (sv.service != null || sv.computer != null) sv.name else lists[sv.id]?.program?.let { "${it.label} on ${Address.host(sv.url)}" }
    }

    /** One word for all servers with a job, and whether one of them needs attention. */
    fun summary(s: Settings, links: Map<String, LinkNote>): Pair<String, Boolean> {
        val all = s.inUse.map { (if (it.needsKey) Link.Refused else links[it.id]?.link ?: Link.Unknown) to s.label(it) }
        fun first(l: Link) = all.firstOrNull { it.first == l }?.second
        return first(Link.Refused)?.let { (if (it.isBlank()) "Key refused" else "$it: key refused") to true }
            ?: first(Link.Down)?.let { (if (it.isBlank()) "Unreachable" else "$it: unreachable") to true }
            ?: ((if (all.all { it.first == Link.Ok } && all.isNotEmpty()) "Connected" else "Checking") to false)
    }

    /**
     * The models a server offers for a job, typed ones last. When the list does not say what its models do, chat gets every name that does not
     * speak against it, and another job gets every name, those that speak for it first.
     */
    fun options(sv: ModelServer, list: SavedList?, job: ModelJob): List<String> {
        if (job == ModelJob.Second) return (options(sv, list, ModelJob.Chat).filterNot { borrowed(list, it) } + sv.typedFor(job)).distinct()
        if (job == ModelJob.Research) return (list?.forJob(ModelJob.Research).orEmpty().map { it.id } + sv.typedFor(job)).distinct()
        if (job == ModelJob.Live) return if (sv.login.isNotEmpty() || list == null) emptyList() else list.forJob(ModelJob.Live).map { it.id }
        if (!sv.does(job)) return sv.typedFor(job)
        val listed = when {
            list == null -> emptyList()
            list.state != ListState.Names || job == ModelJob.Decisions -> list.offered(job)
            job == ModelJob.Chat -> list.models.filter { it.modality == job.kind }
            else -> list.models.sortedBy { it.modality != job.kind }
        }.map { it.id }
        return (listed + sv.typedFor(job)).distinct()
    }
    /** Names of Claude models that a server gives to models of its own, so that a program which asks for Claude works with it. Nobody would know who answers. */
    private val claude = setOf("haiku", "sonnet", "opus")
    private fun borrowed(list: SavedList?, id: String) = id in claude && list?.models?.firstOrNull { it.id == id }?.alias == true

    /** Whether a job can be given to a server at all. A list that has not loaded rules nothing out, except Live voice which shows only with a realtime model. */
    fun can(sv: ModelServer, list: SavedList?, job: ModelJob) =
        if (job == ModelJob.Live) sv.login.isEmpty() && options(sv, list, job).isNotEmpty()
        else sv.does(job) && (list == null || list.open(job)) || options(sv, list, job).isNotEmpty()

    /** Whether Settings shows a row for [job]. Research shows only when the server lists more than one text model, or one is chosen. Live voice shows only when a realtime model exists. */
    fun shown(s: Settings, job: ModelJob, lists: Map<String, SavedList>): Boolean = when (job) {
        ModelJob.Chat -> true
        ModelJob.Live -> s.servers.any { can(it, lists[it.id], job) }
        ModelJob.Research -> Jobs.use(s, job, lists) != null || s.servers.flatMap { sv -> options(sv, lists[sv.id], ModelJob.Research).map { sv.id to it } }.distinct().size > 1
        ModelJob.Decisions -> !app.caboose.computer.ComputerAsServer.nobody(s, job) && (s.servers.size > 1 || lists.values.any { it.forJob(job).isNotEmpty() } || Jobs.use(s, job, lists)?.usual == false)
        else -> s.servers.isEmpty() || s.servers.any { can(it, lists[it.id], job) }
    }

    /** Said under a job whose chosen model is gone, or under Live voice when its model did not start. */
    fun gone(s: Settings, job: ModelJob, use: Use?, lists: Map<String, SavedList> = emptyMap()): String = when {
        use == null || use.gone.isEmpty() -> if (job == ModelJob.Live) app.caboose.agent.RtRoutes.refusedLine(s, lists) else ""
        job == ModelJob.Chat -> "${s.label(use.server).ifBlank { "Your server" }} does not list ${use.gone}."
        job == ModelJob.Second -> "${s.label(use.server).ifBlank { "Your server" }} does not list ${use.gone}, so Ask another model shows the list."
        job == ModelJob.Research -> "${s.label(use.server).ifBlank { "Your server" }} does not list ${use.gone}, so research uses your chat model."
        job == ModelJob.Live -> if (use.model.isEmpty()) "${use.gone} is not listed." else {
            val fallback = lists[use.server.id]?.models?.firstOrNull { it.id == use.model }?.let(app.caboose.realtime.RtPicker::displayName) ?: app.caboose.realtime.RtWire.shownName(use.model)
            "${use.gone} is not listed. Using $fallback for now."
        }
        else -> "${use.gone} is not listed. Using ${use.model} for now."
    }

    /** Said under a chosen image model that cannot draw from words. */
    fun onlyChanges(job: ModelJob, use: Use?, lists: Map<String, SavedList>): String = if (job != ModelJob.Images || use == null || lists[use.server.id]?.draws(use.model) != false) "" else NeedsPicture.only(use.model) + "."

    /** Said over a chat that has no model, or one that the server does not list. */
    fun chatGone(s: Settings, lists: Map<String, SavedList>): String? = Jobs.use(s, ModelJob.Chat, lists).let { use ->
        when {
            use?.model?.isEmpty() == true -> "Choose a chat model for ${s.label(use.server).ifBlank { "your server" }}."
            use != null && lists[use.server.id]?.closed(use.model) == true -> "${use.server.name} lets only its own app use ${lists[use.server.id]!!.title(use.model)}. Choose another chat model."
            else -> gone(s, ModelJob.Chat, use).ifBlank { null }
        } }

    /** The model of [job] in a row of Settings. */
    fun shows(job: ModelJob, use: Use?, lists: Map<String, SavedList> = emptyMap()): String {
        if (job == ModelJob.Live) {
            if (use == null || use.model.isEmpty()) return "Not chosen"
            if (use.usual) return app.caboose.realtime.RtPicker.CHOSEN
            return lists[use.server.id]?.models?.firstOrNull { it.id == use.model }?.let(app.caboose.realtime.RtPicker::displayName) ?: app.caboose.realtime.RtWire.shownName(use.model)
        }
        // Which AI that is, the computer says with each answer.
        if (use?.server?.computer != null) return use.server.name
        return use?.let { lists[it.server.id]?.title(it.model) ?: it.model }?.ifEmpty { "Not chosen" } ?: when (job) {
            ModelJob.Second -> "Not set"
            ModelJob.Research -> "Same as chat"
            else -> "Not used"
        }
    }

    /** Said once in Settings when chats run on a plan that can do nothing else, and nobody else does it. Blank when nothing is missing. */
    fun missing(s: Settings, caps: Caps): String {
        if (s.of(ModelJob.Chat).login.isEmpty()) return ""
        val pictures = !caps.image
        val voice = !caps.tts || !caps.stt && !caps.earToLoad
        return if (pictures && voice) "Pictures and voice need another service." else if (pictures) "Pictures need another service." else if (voice) "Voice needs another service." else ""
    }

    /** Why nobody listens, when no server of this phone does. */
    fun deaf(s: Settings): String = if (s.of(ModelJob.Chat).login.isNotEmpty()) "Your ChatGPT plan answers chats. OpenAI does not let other apps use its voice with the plan." else "${s.of(ModelJob.Stt).name} cannot listen."

    /** The server of a job that runs on another one than chats do, else blank. Nobody has a job that says "Same as chat" or that nobody does. */
    fun where(s: Settings, job: ModelJob): String = if (s.of(job).id == s.of(ModelJob.Chat).id || app.caboose.computer.ComputerAsServer.nobody(s, job) ||
        (job == ModelJob.Second || job == ModelJob.Research) && s.pick(job).model.isEmpty()) "" else s.label(job)

    /**
     * The model [job] gets when it moves to [sv]: the chosen one if it is there too, else the usual one, which is blank. Null when somebody has to pick.
     * A list that has not loaded says nothing, so the choice stays.
     */
    fun modelOn(s: Settings, sv: ModelServer, list: SavedList?, job: ModelJob): String? {
        val now = s.pick(job).model
        if (list == null) return if (job == ModelJob.Live) null else now.ifEmpty { if (job == ModelJob.Second || job == ModelJob.Research) null else "" }
        val there = options(sv, list, job)
        return when {
            job == ModelJob.Live -> if (now.isNotEmpty() && now in there) now else if (there.isNotEmpty()) "" else null
            now.isNotEmpty() && (now in there || list.has(job, now)) -> now
            job == ModelJob.Second || job == ModelJob.Research -> null
            job == ModelJob.Chat -> sv.service?.auto?.takeIf { it in there } ?: if (job.usual in there || Jobs.stand(sv, list) != null) "" else there.singleOrNull()
            list.state == ListState.Full && list.forJob(job).isNotEmpty() -> ""
            // One that only speaks too is for a person to pick.
            else -> there.singleOrNull()?.takeIf { id -> job != ModelJob.Tts || list.models.none { it.id == id && it.speaks } }
        }
    }

    /** A name the list does not vouch for is tried before it is kept, where one short request can tell. */
    fun tryFirst(sv: ModelServer, list: SavedList?, job: ModelJob, model: String): Boolean =
        job in setOf(ModelJob.Chat, ModelJob.Second, ModelJob.Research, ModelJob.Decisions) && model.isNotBlank() && list != null && list.forJob(job).none { it.id == model } && model !in sv.typedFor(job.at) && model !in sv.typedFor(job)

    const val BAD_PATH = "This is not a path. It starts with / and has no ? or #. For another address, add a server."
    /** What testing a path does, said before it is done. */
    fun testCost(job: ModelJob): String = when (job) {
        ModelJob.Chat, ModelJob.Second, ModelJob.Research -> "The test sends one short message."; ModelJob.Images -> "The test makes one picture."; ModelJob.Stt -> "The test sends half a second of silence."
        ModelJob.Tts -> "The test speaks one word."; ModelJob.Decisions -> "The test asks one yes or no question."; ModelJob.Live -> "" }

    /** What setup says about speaking and listening. Blank when the server does both. */
    fun speech(caps: Caps, list: SavedList?): String = when {
        caps.earToLoad -> "This phone can listen after a download of ${megabytes(EarModel.bytes)}."
        caps.stt && !caps.serverHears -> if (caps.clips) "This phone listens. Your server speaks." else if (caps.tts) "This phone listens and speaks." else "This phone listens, but nothing speaks."
        caps.stt && caps.clips -> ""
        caps.stt -> if (caps.tts) "Your server listens. This phone speaks." else "It listens, but cannot speak."
        caps.clips -> "It speaks, but cannot listen."
        caps.tts -> "This phone reads answers aloud. Your server cannot listen."
        else -> none(list, ModelJob.Stt)
    }

    /** Live hears, answers and speaks, each on the server of that job. Blank when all of them can be reached. With a voice of the [phone] no server has to speak, and with its [ear] none has to listen. */
    fun liveNeeds(s: Settings, links: Map<String, LinkNote>, phone: Boolean = PhoneVoice.ready, ear: Boolean = PhoneEar.ready || SystemEar.available && !PhoneEar.fits): String =
        listOfNotNull(ModelJob.Stt.takeIf { !ear }, ModelJob.Chat, ModelJob.Tts.takeIf { !phone }).map { s.of(it) }.firstOrNull { links[it.id]?.link == Link.Down }?.let { sv -> s.label(sv).let { if (it.isBlank()) SendQueue.NEEDS else "Live needs $it. It is not answering." } }.orEmpty()

    /** Who does [job] now, for the rows that offer it to another server. */
    fun now(s: Settings, job: ModelJob, lists: Map<String, SavedList>): String = Jobs.use(s, job, lists)?.takeIf { it.model.isNotEmpty() }?.let { if (it.server.computer != null) "Now: ${it.server.name}" else "Now: ${it.model} on ${it.server.name}" } ?: nobody(job)
    fun nobody(job: ModelJob) = if (job == ModelJob.Second) "No model is set" else if (job == ModelJob.Research) "Same as chat" else "No other server lists " + when (job) {
        ModelJob.Images -> "an image model"; ModelJob.Stt -> "a speech to text model"; ModelJob.Tts -> "a text to speech model"; ModelJob.Live -> "a live voice model"; ModelJob.Decisions -> "a decision model"; ModelJob.Chat, ModelJob.Second, ModelJob.Research -> "a chat model" }

    /** The chat model has to be asked for when [list] does not have the one in use: a server without `auto` would fail the first chat. Not when there is only one it can be. */
    fun asksChat(model: String, sv: ModelServer?, list: SavedList?): Boolean =
        list != null && !(model == ModelJob.Chat.usual && Jobs.stand(sv ?: ModelServer.None, list) != null) && (list.models.isNotEmpty() || list.state == ListState.None) && list.models.none { it.id == model && it.modality == ModelJob.Chat.kind } && model !in sv?.typedFor(ModelJob.Chat).orEmpty()

    /** Where a removed server's jobs go: the first other server that lists one, the main one before the rest. Null when there is none. */
    data class Move(val job: ModelJob, val to: JobPick?)
    fun moves(s: Settings, id: String, lists: Map<String, SavedList>): List<Move> {
        val others = s.servers.filter { it.id != id }
        return jobsOf(s, id, lists).map { job ->
            if (job == ModelJob.Second || job == ModelJob.Research) Move(job, null) else Move(job, others.firstNotNullOfOrNull { o -> lists[o.id]?.let { l -> if (l.state == ListState.Full) Jobs.usual(job, l) else Jobs.fallback(o.typedFor(job), o.service?.auto.takeIf { job == ModelJob.Chat }, s.lastAsked.model.takeIf { job == ModelJob.Chat && s.lastAsked.server == o.id }) }?.let { JobPick(o.id, it) } })
        }
    }

    /** Null when [name] will do for a server, else why not. */
    fun nameProblem(name: String, s: Settings, id: String?): String? = when {
        name.isBlank() -> "Give it a name."
        s.servers.any { it.id != id && it.name.equals(name.trim(), true) } -> "Another server has this name."
        else -> null
    }
    /** The program at home, or the host, with its port when another server has that host too. */
    fun nameFor(url: String, s: Settings, program: HomeProgram? = null): String = program?.label?.takeIf { p -> s.servers.none { it.name.equals(p, true) } } ?: Address.host(url).let { h -> if (s.servers.none { it.name.equals(h, true) }) h else url.substringAfter("://").substringBefore('/') }
}
