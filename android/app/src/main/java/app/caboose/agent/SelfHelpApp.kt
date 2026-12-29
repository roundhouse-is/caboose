package app.caboose.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat
import app.caboose.data.searchWords
import app.caboose.data.Opened
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelJob.*
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.RunHistory
import app.caboose.data.needsYou
import app.caboose.data.Settings
import app.caboose.mail.Fault
import app.caboose.mail.MailException
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.mem.MemHub
import app.caboose.mem.MemStatus
import app.caboose.net.Checked
import app.caboose.net.McpState
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.Service
import app.caboose.speech.EarCan
import app.caboose.speech.EarModel
import app.caboose.speech.PhoneEar
import app.caboose.speech.megabytes
import app.caboose.ui.AskAnother
import app.caboose.ui.ConnectionsLogic
import app.caboose.ui.GatewayLink
import app.caboose.ui.LampTone
import app.caboose.ui.Link
import app.caboose.ui.ServerLogic
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Turns the live app state into the report of one part, and runs the fixes that `app_change` is allowed to make. */
object SelfHelpApp {
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val dayClock = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

    private fun at(ms: Long, now: Long = System.currentTimeMillis()): String {
        if (ms <= 0) return "never"
        val z = ZoneId.systemDefault(); val t = Instant.ofEpochMilli(ms).atZone(z)
        val today = Instant.ofEpochMilli(now).atZone(z).toLocalDate()
        return (if (t.toLocalDate() == today) "today " else "") + t.format(if (t.toLocalDate() == today) clock else dayClock)
    }

    private fun tone(t: LampTone) = when (t) { LampTone.Green -> "green"; LampTone.Amber -> "amber"; LampTone.Red -> "red"; LampTone.Grey -> "grey" }

    fun partFor(action: String): String = when (action) {
        "check_server" -> "server"
        "check_search", "use_builtin_search" -> "search"
        "set_model", "download_ear" -> "models"
        "check_service", "switch_service" -> "services"
        "check_mail", "switch_mail" -> "mail"
        "allow_again" -> "tools"
        "turn_run_on", "run_now" -> "runs"
        else -> "tools"
    }

    suspend fun status(ctx: Context, part: String): SelfHelpState? = when (part) {
        "server" -> server(ctx)
        "models" -> models(ctx)
        "search" -> search(ctx)
        "services" -> services(ctx)
        "mail" -> mail(ctx)
        "memory" -> memory(ctx)
        "runs" -> runs(ctx)
        "phone" -> phone(ctx)
        "tools" -> tools(ctx)
        else -> null
    }

    suspend fun report(ctx: Context, part: String): String? = status(ctx, part)?.let { SelfHelp.lines(it).joinToString("\n") }
    suspend fun card(ctx: Context, part: String): String? = status(ctx, part)?.let { SelfHelp.encodeState(it) }

    private fun serverName(s: Settings, sv: ModelServer) = sv.name.ifBlank { s.label(sv) }.ifBlank { "Server" }

    private suspend fun server(ctx: Context): SelfHelpState {
        val s = Prefs.get(ctx).value; val lists = Catalog.lists.value; val notes = GatewayLink.all.value; val net = GatewayLink.network.value
        val book = SelfHelpFaults.of(ctx)
        val servers = s.servers.ifEmpty { listOf(s.main) }.filter { it.id.isNotEmpty() || s.servers.isEmpty() }
        if (servers.isEmpty()) return SelfHelpState("server", "Server", "Server", "Not set up", "amber", "No server is set up yet.", listOf("No model server is set up."), fixes = listOf(FixOpt("check_server", "first", "Check again")), screen = "server:first", screenTitle = "Server", setup = true)
        val rows = mutableListOf<String>(); var worst = 0; var primary: ModelServer = servers.first(); var primaryWhy = ""; var primaryTone = "grey"
        for (sv in servers) {
            val name = serverName(s, sv); val list = lists[sv.id]; val note = notes[sv.id]
            val (tone, text) = ServerLogic.status(s, sv, note, net, lists)
            val jobs = ServerLogic.jobsOf(s, sv.id, lists).joinToString(", ") { it.noun }
            val stateText = text.trim().trimEnd('.').replaceFirstChar { it.lowercase() }
            rows += "$name: $stateText. At ${sv.url}." + (if (jobs.isNotEmpty()) " Jobs: $jobs." else "")
            val rank = when (tone) { LampTone.Red -> 3; LampTone.Amber -> 2; LampTone.Green -> 1; LampTone.Grey -> 0 }
            if (rank > worst || primary === servers.first()) { worst = rank; primary = sv; primaryTone = tone(tone); primaryWhy = "${s.label(sv).ifBlank { name }}: $stateText." }
        }
        // The fault is recorded by the chat and by a check, and cleared when the server answers.
        val rec = book.get("server", primary.id)
        val fault = if (rec != null && worst >= 2) "${at(rec.at)}, ${rec.code.lowercase().replace('_', ' ')}." else ""
        if (rec != null && worst >= 2) primaryWhy = "${s.label(primary).ifBlank { serverName(s, primary) }} did not answer since ${clock.format(Instant.ofEpochMilli(rec.at).atZone(ZoneId.systemDefault()))}."
        val statusWord = when { worst >= 3 -> "Not working"; worst == 2 -> "Needs you"; worst == 1 -> "Working"; else -> "Not checked" }
        val name = serverName(s, primary)
        return SelfHelpState("server", "Server", s.label(primary).ifBlank { name }, statusWord, if (worst >= 3) "red" else if (worst == 2) "amber" else if (worst == 1) "green" else "grey",
            primaryWhy.ifBlank { "The server answered." }, rows, fault, fixes = listOf(FixOpt("check_server", primary.id, "Check again")), screen = "server:${primary.id}", screenTitle = "Server")
    }

    private val jobName = mapOf(Chat to "Chat", Images to "Pictures", Stt to "Hearing", Tts to "Voice", Decisions to "Short jobs", Research to "Research", Second to "Second opinion")

    private fun says(list: SavedList?, model: String): String = when (list?.models?.firstOrNull { it.id == model }?.vision) {
        true -> "the list says it takes images"
        false -> "the list says it does not take images"
        null -> "the list does not say whether it takes images"
    }

    private suspend fun models(ctx: Context): SelfHelpState {
        val s = Prefs.get(ctx).value; val lists = Catalog.lists.value
        val rows = mutableListOf<String>(); val jobs = mutableListOf<List<String>>(); val fixes = mutableListOf<FixOpt>()
        val list = lists[s.of(ModelJob.Chat).id]
        if (list == null || list.models.isEmpty() && list.state != ListState.Full) rows += "The server has not answered yet."
        for (job in listOf(Chat, Images, Stt, Tts, Decisions) + listOfNotNull(ModelJob.Research.takeIf { s.pick(it).model.isNotEmpty() }, ModelJob.Second.takeIf { s.pick(it).model.isNotEmpty() })) {
            val use = Jobs.use(s, job, lists)
            val model = use?.model.orEmpty()
            val label = jobName[job] ?: job.title
            if (model.isEmpty()) {
                val choices = if (job == Stt && PhoneEar.can == EarCan.Hear) emptyList() else if (job == Stt) list?.forJob(job)?.map { it.id }.orEmpty() else list?.forJob(job)?.map { it.id }.orEmpty()
                var text = "not chosen"
                if (job == Stt && PhoneEar.can == EarCan.Load) {
                    val size = megabytes(EarModel.bytes)
                    text = "not chosen. This phone can listen after a download of $size."
                    fixes += FixOpt("download_ear", "stt", "Download $size", asks = true, confirms = true)
                }
                rows += "$label: $text."
                jobs += listOf(label, if (job == Stt && PhoneEar.can == EarCan.Load) "Not set up" else "Not chosen")
                if (choices.size == 1) {
                    val only = choices[0]
                    fixes += FixOpt("set_model", "${job.key}:$only", "Use $only for ${job.noun}", asks = true)
                }
            } else {
                val list = lists[use!!.server.id]
                val called = AskAnother.named(model, use.server.name)
                val check = list?.check(model)
                val cardLine = if (check != null) {
                    rows += "$label: $called. Checked: ${check.summary()}"
                    "$called · checked: ${check.summary()}"
                } else {
                    val says = says(list, model)
                    rows += "$label: $called. The list says: $says."
                    "$called · " + when (list?.models?.firstOrNull { it.id == model }?.vision) {
                        true -> "the list says it takes images"; false -> "the list says it does not take images"; null -> "the list does not say about images"
                    }
                }
                jobs += listOf(label, cardLine)
            }
        }
        val onlyDownload = fixes.size == 1 && fixes[0].action == "download_ear"
        if (onlyDownload) {
            val size = fixes[0].label.removePrefix("Download ")
            return SelfHelpState("models", "Models", "Hearing", "Not set up", "amber", "This phone can listen after a download of $size.",
                listOf("Hearing: not chosen. This phone can listen after a download of $size."), fixes = fixes, screen = "models", screenTitle = "Models", cardState = "Hearing · Not set up")
        }
        if (list == null) return SelfHelpState("models", "Models", "Models", "Not checked", "grey", "The server has not answered yet.", rows, screen = "models", screenTitle = "Models", jobs = jobs)
        val status = if (fixes.isNotEmpty()) "Needs you" else "Working"
        val reason = if (fixes.isNotEmpty()) fixes[0].label.replaceFirstChar { it.uppercase() } + "." else ""
        return SelfHelpState("models", "Models", "Models", status, if (fixes.isNotEmpty()) "amber" else "green", reason, rows, fixes = fixes,
            screen = "models", screenTitle = "Models", cardState = "", jobs = if (fixes.isEmpty()) jobs else emptyList())
    }

    private suspend fun search(ctx: Context): SelfHelpState {
        val s = Prefs.get(ctx).value; val kind = s.searchKind; val login = s.searchLogin(kind)
        val kagiSignedIn = kind == SearchKind.Kagi && app.caboose.net.KagiSignIn.isSignedIn()
        val hasKey = !kind.needsKey || login.key.isNotEmpty() || kagiSignedIn
        val st = SearchHub.status.value; val book = SelfHelpFaults.of(ctx)
        val now = System.currentTimeMillis()
        val builtinRec = book.get("search", "builtin")
        val rec = if (kind == SearchKind.BuiltIn) builtinRec else book.get("search", kind.id)
        val chosen = "Chosen: ${kind.label}. " + if (kind == SearchKind.BuiltIn) "No account needed." else if (!kind.needsKey) "Key: not needed." else if (kagiSignedIn && login.key.isEmpty()) "Signed in on this phone." else if (hasKey) "Key: saved on this phone." else "Key: missing."
        val rows = mutableListOf(chosen)
        val extra = if (kind != SearchKind.BuiltIn && kind.billed) "Credit is added on the ${kind.label} website." else ""
        val shut = if (hasKey) null else s.searchWords() ?: if (kind == SearchKind.Kagi) app.caboose.net.KagiSignIn.words() else null
        if (shut != null) return SelfHelpState("search", "Web search", kind.label, if (s.searchShut == Opened.Gone) "Needs you" else "Not working", "amber", shut, listOf("Chosen: ${kind.label}. Key: saved, and it did not open."),
            screen = "search", screenTitle = "Web search", extraScreen = extra)
        if (kind.needsKey && !hasKey) {
            val why = "${kind.label} needs a key from your ${kind.label} account." + if (kind.billed) " Each search is billed there." else ""
            return SelfHelpState("search", "Web search", kind.label, "Not set up", "amber", why, listOf("Chosen: Built in. ${kind.label} needs a key from your ${kind.label} account."),
                fixes = emptyList(), screen = "search", screenTitle = "Web search", extraScreen = extra, cardState = "Built in · ${kind.label} not set up", setup = true)
        }
        val failed = kind == SearchKind.BuiltIn && builtinRec != null || kind != SearchKind.BuiltIn && (st.state == app.caboose.connections.SearchStatusKind.Failed || st.state == app.caboose.connections.SearchStatusKind.KeyRefused || (rec != null && st.state != app.caboose.connections.SearchStatusKind.Ok))
        val fixes = mutableListOf<FixOpt>()
        if (failed) {
            val reason = rec?.code ?: if (st.state == app.caboose.connections.SearchStatusKind.KeyRefused) "it did not accept the key" else "it gave an error"
            val whenTxt = at(rec?.at ?: st.checkedAt.takeIf { it > 0 } ?: now, now)
            val times = if (rec != null) ", ${rec.count} times since" else ""
            val fault = if (kind == SearchKind.BuiltIn) "$whenTxt, the built-in search was turned away. Its reason: $reason$times."
                else "$whenTxt, ${kind.label} could not be used: $reason. The built-in search answered instead$times."
            val why = when {
                reason.contains("credit", true) -> "No credit left on your ${kind.label} account since ${clock.format(Instant.ofEpochMilli(rec?.at ?: now).atZone(ZoneId.systemDefault()))}. The built-in search answered instead" + (rec?.let { ", ${it.count} times." } ?: ".")
                kind == SearchKind.BuiltIn -> "The built-in search is turned away, so searches use Wikipedia only."
                else -> "${kind.label} is not working: $reason."
            }
            rows += if (kind == SearchKind.BuiltIn) "State: not working." else "Built in answered instead."
            if (kind != SearchKind.BuiltIn && kind.needsKey) fixes += FixOpt("check_search", kind.id, "Check ${kind.label} again", asks = kind.billed, confirms = kind.billed)
            if (kind != SearchKind.BuiltIn) fixes += FixOpt("use_builtin_search", "", "Use the built-in search", asks = true)
            return SelfHelpState("search", "Web search", kind.label, "Not working", "red", why, rows, fault, fixes = fixes, screen = "search", screenTitle = "Web search", extraScreen = extra)
        }
        val last = st.checkedAt.takeIf { it > 0 } ?: rec?.at?.takeIf { kind == SearchKind.BuiltIn }
        if (last != null) {
            rows += "Last search: ${at(last, now)}, it answered."
            val why = "Last search ${clock.format(Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()))}."
            return SelfHelpState("search", "Web search", kind.label, "Working", "green", why, rows, fixes = fixes, screen = "search", screenTitle = "Web search", extraScreen = extra)
        }
        val why = if (kind == SearchKind.BuiltIn) "The built-in search answers." else "Every web search, in chats, runs and research."
        return SelfHelpState("search", "Web search", kind.label, "Working", "green", why, rows, fixes = fixes, screen = "search", screenTitle = "Web search", extraScreen = extra)
    }

    private suspend fun services(ctx: Context): SelfHelpState {
        val s = Prefs.get(ctx).value; val dao = AppDb.get(ctx).dao(); val auth = app.caboose.net.McpAuth.get(ctx)
        val servers = dao.serversOnce(); val book = SelfHelpFaults.of(ctx)
        if (servers.isEmpty()) return SelfHelpState("services", "Services", "Services", "Working", "green", "No services are added.", listOf("No services are added."), screen = "services", screenTitle = "Services", cardState = "No services")
        val rows = mutableListOf<String>(); val fixes = mutableListOf<FixOpt>()
        var primary = servers.first(); var tone = "green"; var why = ""; var worst = 0; var status = "Working"
        for (sv in servers) {
            val st = auth.status(sv); val view = ConnectionsLogic.rowView(st, ToolRegistry(ctx).cachedTools(sv.id)?.size)
            val tools = ToolRegistry(ctx).cachedTools(sv.id).orEmpty().map { ToolLevels.toolName(sv.name, it.name) }
            val level = if (tools.isEmpty()) sv.permission else ToolLevels.uniform(s, tools, sv.permission) ?: "mixed"
            rows += "${sv.name}: ${view.tag.lowercase()}, ${view.line.trimEnd('.')}. ${tools.size} tools, level $level."
            val rank = when (view.tone) { LampTone.Red -> 3; LampTone.Amber -> 2; LampTone.Green -> 1; LampTone.Grey -> 0 }
            if (rank > worst) { worst = rank; primary = sv; tone = tone(view.tone); why = "${sv.name} is ${view.tag.lowercase()}: ${view.line.trimEnd('.').replaceFirstChar { it.lowercase() }}."; status = when (view.tone) { LampTone.Red -> "Not working"; LampTone.Amber -> "Needs you"; else -> "Working" } }
            val rec = book.get("services", auth.key(sv.url))
            val fault = if (rec != null && rank >= 2) "${at(rec.at)}, ${sv.name} failed: ${rec.code}." else ""
            if (rank >= 2) {
                if (st.state != McpState.NeedsSignIn && st.state != McpState.Disabled) fixes += FixOpt("check_service", sv.id.toString(), "Check ${sv.name} again")
                if (sv.enabled && sv.permission != "off") fixes += FixOpt("switch_service", "${sv.id}:off", "Switch ${sv.name} off", asks = true)
                if (!sv.enabled || sv.permission == "off") fixes += FixOpt("switch_service", "${sv.id}:on", "Switch ${sv.name} on", asks = true)
            }
            if (rank >= 2 && fixes.any { it.target == "check_service" }) { }
            if (rank >= 2) return SelfHelpState("services", "Services", sv.name, status, tone, why, rows, fault, fixes = fixes, screen = "services", screenTitle = "Services")
        }
        return SelfHelpState("services", "Services", "Services", "Working", "green", "Every service is ready or off.", rows, screen = "services", screenTitle = "Services", cardState = "Services")
    }

    private suspend fun mail(ctx: Context): SelfHelpState {
        val accounts = MailHub.accounts(ctx).all; val now = System.currentTimeMillis(); val book = SelfHelpFaults.of(ctx)
        if (accounts.isEmpty()) return SelfHelpState("mail", "Mail", "Mail", "Not set up", "amber", "No mailbox is added yet.", listOf("No mailbox is added."), screen = "mail", screenTitle = "mail", setup = true, cardState = "No mailbox")
        val rows = mutableListOf<String>(); val fixes = mutableListOf<FixOpt>()
        var primary = accounts.first(); var status = "Working"; var tone = "green"; var why = ""; var worst = 0; var fault = ""
        for (core in accounts) {
            val prefs = core.store.value; val st = core.state() ?: MailState.NeedsSignIn; val who = core.auth.who()
            val view = app.caboose.ui.MailLogic.rowView(core, now)
            val name = if (accounts.size == 1 && who?.address.isNullOrBlank()) "Mail" else (who?.address ?: "Mail account")
            val label = who?.label ?: "Mail"
            rows += "$name: ${view.tag.lowercase()}, ${view.line.trimEnd('.')}. Last checked ${at(prefs.checkedAt, now)}."
            val rec = book.get("mail", core.id)
            val rank = when (view.tone) { LampTone.Red -> 3; LampTone.Amber -> 2; LampTone.Green -> 1; LampTone.Grey -> 0 }
            if (rank > worst) {
                worst = rank; primary = core; tone = tone(view.tone); status = when { st == MailState.NeedsSignIn -> "Needs you"; rank >= 3 -> "Not working"; rank == 2 -> "Needs you"; else -> "Working" }
                why = when {
                    core.lost() || st is MailState.Failed -> view.line
                    st == MailState.NeedsSignIn -> "$label needs you to sign in again."
                    else -> "$label: ${view.line.trimEnd('.').replaceFirstChar { it.lowercase() }}."
                }
                fault = rec?.let { "${at(it.at, now)}, $label failed: ${it.code}." }.orEmpty()
            }
            if (worst >= 2 && primary.id == core.id) {
                if (st == MailState.Disabled) fixes += FixOpt("switch_mail", "${core.id}:on", "Switch mail on", asks = true)
                else if (st != MailState.NeedsSignIn && st != MailState.Disabled) fixes += FixOpt("check_mail", core.id, "Check mail again")
            }
        }
        return SelfHelpState("mail", "Mail", if (accounts.size == 1) (who(primary)?.address?.takeIf { it.isNotBlank() } ?: "Mail") else "Mail", status, tone, why, rows, fault,
            fixes = fixes, screen = "mail:${primary.id}", screenTitle = "the mailbox")
    }

    private fun who(core: app.caboose.mail.MailCore) = core.auth.who()

    private suspend fun memory(ctx: Context): SelfHelpState {
        val s = Prefs.get(ctx).value; val status = MemHub.status.value
        if (s.memUrl.isBlank() || !s.memOn) {
            val on = s.memUrl.isNotBlank() && !s.memOn
            return SelfHelpState("memory", "Memory", if (on) "Nowledge Mem" else "On this phone", "Working", "green",
                if (on) "Off. Chats use About me." else "Chats use About me on this phone.",
                listOf(if (on) "Nowledge Mem: off. Chats use About me." else "About me: on this phone. Nowledge Mem is off."), screen = "memory", screenTitle = "Memory")
        }
        return when (status) {
            MemStatus.Connected -> SelfHelpState("memory", "Memory", "Nowledge Mem", "Working", "green", "Nowledge Mem is connected.", listOf("Nowledge Mem: connected."), screen = "memory", screenTitle = "Memory")
            MemStatus.KeyRefused -> SelfHelpState("memory", "Memory", "Nowledge Mem", "Needs you", "amber", "Mem refused the key. Chats use About me.", listOf("Nowledge Mem: the key was refused. Chats use About me."), screen = "memory", screenTitle = "Memory")
            MemStatus.Unreachable -> SelfHelpState("memory", "Memory", "Nowledge Mem", "Not working", "red", MemHub.why.ifBlank { "Cannot reach Mem." } + " Using About me.", listOf("Nowledge Mem: " + (if (MemHub.why.isBlank()) "cannot reach it." else "it answers, but not as it should.") + " Chats use About me."), screen = "memory", screenTitle = "Memory")
            else -> SelfHelpState("memory", "Memory", "Nowledge Mem", "Not checked", "grey", "Nowledge Mem has not been checked yet.", listOf("Nowledge Mem: not checked."), screen = "memory", screenTitle = "Memory")
        }
    }

    private fun rhythm(a: app.caboose.data.Automation): String = when (a.kind) {
        "weekdays" -> "every weekday at %02d:%02d".format(a.hour, a.minute)
        "once" -> "once at " + dayClock.format(Instant.ofEpochMilli(a.onceAt).atZone(ZoneId.systemDefault()))
        else -> "every day at %02d:%02d".format(a.hour, a.minute)
    }

    private suspend fun runs(ctx: Context): SelfHelpState {
        val dao = AppDb.get(ctx).dao(); val autos = dao.automationsOnce(); val latest = AppDb.get(ctx).runs().latestPerAutomationOnce().associateBy { it.automationId }; val runs = latest
        if (autos.isEmpty()) return SelfHelpState("runs", "Runs", "Timetable", "Working", "green", "No runs are scheduled.", listOf("No runs are scheduled."), screen = "timetable", screenTitle = "Timetable", cardState = "No runs")
        val now = ZonedDateTime.now(); val rows = mutableListOf<String>(); val fixes = mutableListOf<FixOpt>()
        var primary = autos.first(); var worst = 0; var status = "Working"; var tone = "green"; var why = ""; var cardState = ""; var lastLine = ""
        for (a in autos) {
            val next = app.caboose.ui.nextRuns(a, now).firstOrNull()?.let { dayClock.format(it) }
            rows += "${a.name}: ${if (a.enabled) "on" else "off"}, ${rhythm(a)}. Next: ${next ?: "none"}."
            val r = runs[a.id]
            if (r != null) {
                val word = when (r.status) { "fault" -> "failed"; "open" -> "stopped"; RunHistory.ASKS, RunHistory.UNSURE -> "needs you"; else -> "done" }
                val reason = when (r.status) {
                    "open" -> "It waited for your OK, and nobody answered in 5 minutes."
                    RunHistory.ASKS -> RunCheck.WAITS
                    RunHistory.UNSURE -> CutStep.WAITS
                    "fault" -> "The run reported a fault."
                    else -> "It finished."
                }
                lastLine = "Last: ${at(r.at, System.currentTimeMillis())}, $word. $reason"
                rows += lastLine
                val rank = if (r.status == "fault") 3 else if (r.needsYou) 2 else 0
                if (rank > worst) {
                    worst = rank; primary = a; tone = if (r.status == "fault") "red" else "amber"; status = word.replaceFirstChar { it.uppercase() }; why = reason
                    cardState = "${status} ${at(r.at, System.currentTimeMillis())}"
                }
            }
            if (!a.enabled && worst < 2) { worst = 2; primary = a; tone = "amber"; status = "Off"; why = "${a.name} is off."; cardState = "Off" }
        }
        if (worst >= 2) {
            if (!primary.enabled) fixes += FixOpt("turn_run_on", primary.id.toString(), "Turn it on", asks = true)
            else fixes += FixOpt("run_now", primary.id.toString(), "Run it now", asks = true)
        }
        return SelfHelpState("runs", "Run · ${primary.name}", primary.name, status, tone, why, rows, fixes = fixes, screen = "run:${primary.id}", screenTitle = "the run", cardState = cardState.ifBlank { status })
    }

    private suspend fun phone(ctx: Context): SelfHelpState {
        val notif = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val loc = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val exact = Scheduler.canExact(ctx)
        val rows = listOf(
            "Notifications: ${if (notif) "allowed" else "not allowed"}.",
            "Microphone: ${if (mic) "allowed" else "not allowed"}.",
            "Location: ${if (loc) "allowed" else "not allowed"}.",
            "Exact alarms: ${if (exact) "allowed" else "not allowed"}.",
        )
        val missing = listOfNotNull("Notifications" to notif, "Microphone" to mic, "Location" to loc, "Exact alarms" to exact).firstOrNull { !it.second }
        if (missing == null) return SelfHelpState("phone", "Phone", "Phone", "Working", "green", "All phone permissions are allowed.", rows, screen = "phone", screenTitle = "phone settings")
        return SelfHelpState("phone", "Phone", "Phone", "Needs you", "amber", "${missing.first} is blocked in phone settings.", rows, screen = "phone", screenTitle = "phone settings")
    }

    private fun toolGroups() = ToolGroups.builtin + ToolGroups.mail

    private suspend fun tools(ctx: Context): SelfHelpState {
        val s = Prefs.get(ctx).value
        val rows = mutableListOf<String>(); val fixes = mutableListOf<FixOpt>(); var firstOff: String? = null
        val defs = Builtins.all
        for (g in toolGroups()) {
            val names = g.tools.filter { n -> defs.any { it.name == n } }
            if (names.isEmpty()) continue
            val level = ToolLevels.uniform(s, names) ?: "mixed"
            rows += "${g.name}: $level."
            if (level == "off" && firstOff == null) firstOff = g.name
            if (level == "off") fixes += FixOpt("allow_again", g.name, "Let this ask again", asks = true)
        }
        rows += "Auto mode: ${if (s.autoMode) "on" else "off"}."
        return if (firstOff != null) SelfHelpState("tools", "Tools", "Tools", "Working", "amber", "$firstOff is off.", rows, fixes = fixes, screen = "tools", screenTitle = "Tools")
        else SelfHelpState("tools", "Tools", "Tools", "Working", "green", "Auto mode is ${if (s.autoMode) "on" else "off"}.", rows, screen = "tools", screenTitle = "Tools")
    }

    // ---- changes ----

    private fun arg(o: JsonObject, k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    suspend fun change(ctx: Context, args: JsonObject, env: ToolEnv): String {
        val action = arg(args, "action"); val target = arg(args, "target"); val value = arg(args, "value")
        val s = Prefs.get(ctx).value
        if (action in SelfHelp.FORBIDDEN) return "Error: " + SelfHelp.refusal(action)
        if (action !in SelfHelp.FIX_ACTIONS) return "Error: There is no such fix: ${action.take(40)}."
        val book = SelfHelpFaults.of(ctx)
        suspend fun done(part: String, receipt: String, undo: SelfHelpUndo? = null): String {
            if (undo != null) env.undo = SelfHelp.encodeUndo(undo)
            SelfHelpApp.card(ctx, part)?.let { env.show(AgentEvent.SelfHelp(it)) }
            return receipt
        }
        return when (action) {
            "use_builtin_search" -> {
                val was = s.searchKind
                Prefs.get(ctx).update { it.copy(searchBy = "") }
                SearchHub.reset()
                done("search", if (was == SearchKind.BuiltIn) "The built-in search was already in use." else "Built-in search in use. ${was.label} and its key stay saved.",
                    if (was == SearchKind.BuiltIn) null else SelfHelpUndo("use_builtin_search", old = was.id, now = SearchKind.BuiltIn.id))
            }
            "check_search" -> {
                val kind = s.searchKind
                if (kind == SearchKind.BuiltIn) {
                    Searching.of(s).hits("railway turntable")
                    book.clear("search", "builtin")
                    done("search", "Checked the free search chain: it answers.")
                } else {
                    val login = s.searchLogin(kind)
                    val kagiBearer = if (kind == SearchKind.Kagi && login.key.isEmpty()) app.caboose.net.KagiSignIn.bearerIfSignedIn() else null
                    if (kind.needsKey && login.key.isEmpty() && kagiBearer == null) return "Error: " + (s.searchWords() ?: "${kind.label} needs its key on the Web search screen.")
                    try {
                        val n = app.caboose.agent.SearchProvider(kind, login, bearer = kagiBearer).hits("railway turntable").size
                        SearchHub.record(app.caboose.connections.SearchStatusKind.Ok)
                        book.clear("search", kind.id)
                        done("search", "Checked ${kind.label}: it answers" + if (n == 0) " with no results for the test." else ".")
                    } catch (e: SearchFault) {
                        val state = if (e.refused) app.caboose.connections.SearchStatusKind.KeyRefused else app.caboose.connections.SearchStatusKind.Failed
                        SearchHub.record(state)
                        book.record("search", kind.id, e.why)
                        "Still not working: ${kind.label} said: ${e.why}."
                    }
                }
            }
            "check_server" -> {
                val sv = s.servers.firstOrNull { it.id == target } ?: s.servers.firstOrNull() ?: return "Error: There is no server to check."
                val found = try { Rh(sv).look() } catch (e: Exception) { return "Still not working: ${e.message}" }
                val partName = serverName(s, sv)
                when (found) {
                    is Checked.Listed -> { Catalog.put(sv.id, found.list.copy(url = sv.url, at = System.currentTimeMillis())); GatewayLink.set(sv.id, Link.Ok, "${found.list.models.size} models"); book.clear("server", sv.id); done("server", "Checked $partName: connected, ${found.list.models.size} models.") }
                    Checked.NoList -> { Catalog.put(sv.id, SavedList(state = ListState.None).copy(url = sv.url, at = System.currentTimeMillis())); GatewayLink.set(sv.id, Link.Ok, "No model list"); book.clear("server", sv.id); done("server", "Checked $partName: it answers, with no model list.") }
                    Checked.Empty -> { Catalog.put(sv.id, SavedList().copy(url = sv.url, at = System.currentTimeMillis())); GatewayLink.set(sv.id, Link.Ok, "No models"); book.clear("server", sv.id); done("server", "Checked $partName: connected, no models.") }
                    Checked.Refused, Checked.NeedsKey -> { GatewayLink.set(sv.id, Link.Refused); book.record("server", sv.id, "refused_key"); "Still not working: $partName refused the key." }
                    Checked.BadKey -> { GatewayLink.set(sv.id, Link.Refused); book.record("server", sv.id, "refused_key"); "Still not working: ${app.caboose.net.ServerKey.BAD}" }
                    Checked.NoPlan -> { GatewayLink.set(sv.id, Link.Refused); book.record("server", sv.id, "no_plan"); "Still not working: $partName says this key has no plan." }
                    is Checked.NotAllowed -> ("$partName " + (if (found.key) "refused the key." else "does not allow this.") + found.said).let { GatewayLink.set(sv.id, if (found.key) Link.Refused else Link.Ok, it); book.record("server", sv.id, if (found.key) "refused_key" else "not_allowed"); "Still not working: $it" }
                    else -> { GatewayLink.set(sv.id, Link.Down, "Cannot reach this address."); book.record("server", sv.id, "not_answering"); "Still not working: $partName did not answer." }
                }
            }
            "check_service" -> {
                val sv = AppDb.get(ctx).dao().serversOnce().firstOrNull { it.id.toString() == target } ?: return "Error: There is no such service."
                return try {
                    val tools = ToolRegistry(ctx).mcpTools(sv, refresh = true)
                    book.clear("services", app.caboose.net.McpAuth.get(ctx).key(sv.url))
                    done("services", "Checked ${sv.name}: ready, ${tools.size} tools.")
                } catch (e: Exception) { "Still not working: ${sv.name} said: ${e.message}" }
            }
            "check_mail" -> {
                val core = MailHub.accounts(ctx).get(target) ?: return "Error: There is no such mailbox."
                return try {
                    val n = MailHub.check(core) { MailHub.sync(ctx) }
                    book.clear("mail", core.id)
                    done("mail", "Checked mail: connected, $n messages in the inbox.")
                } catch (e: MailException) { "Still not working: ${e.message}" }
            }
            "set_model" -> {
                val (jobKey, model) = if (':' in target) target.substringBefore(':') to target.substringAfter(':').ifBlank { value } else target to value
                val job = ModelJob.of(jobKey) ?: return "Error: There is no such job."
                val list = Catalog.lists.value[s.of(job).id]
                val candidates = list?.offered(job)?.map { it.id }.orEmpty()
                if (!SelfHelp.modelAllowed(model, candidates, env.userText)) return "Error: " + SelfHelp.refusal("use_model")
                val old = s.pick(job).model
                Prefs.get(ctx).update { it.choose(job, model.trim()) }
                done("models", "${job.title} now uses ${model.trim()}.", SelfHelpUndo("set_model", target = job.key, old = old, now = Prefs.get(ctx).value.pick(job).let { "${it.server}\n${it.model}" }))
            }
            "switch_service" -> {
                val id = target.substringBefore(':'); val on = target.substringAfter(':', "on") != "off"
                val sv = AppDb.get(ctx).dao().serversOnce().firstOrNull { it.id.toString() == id } ?: return "Error: There is no such service."
                val old = (if (sv.enabled) "on" else "off") + ":" + sv.permission
                val new = sv.copy(enabled = on, permission = if (on && sv.permission == "off") "ask" else sv.permission)
                AppDb.get(ctx).dao().update(new)
                ToolRegistry(ctx).forget(sv.id)
                done("services", "${sv.name} is ${if (on) "on" else "off"}.", SelfHelpUndo("switch_service", target = sv.id.toString(), old = old, now = (if (on) "on" else "off") + ":" + new.permission))
            }
            "switch_mail" -> {
                val id = target.substringBefore(':'); val on = target.substringAfter(':', "on") != "off"
                val core = MailHub.accounts(ctx).get(id) ?: return "Error: There is no such mailbox."
                val old = if (core.state() == MailState.Disabled) "off" else "on"
                core.setState(if (on) MailState.Added else MailState.Disabled, System.currentTimeMillis())
                MailHub.sync(ctx)
                done("mail", "Mail is ${if (on) "on" else "off"}.", SelfHelpUndo("switch_mail", target = id, old = old, now = if (on) "on" else "off"))
            }
            "allow_again" -> {
                val group = toolGroups().firstOrNull { it.name == target }
                val names = if (group != null) group.tools.filter { n -> Builtins.all.any { it.name == n } } else listOf(target).filter { n -> Builtins.all.any { it.name == n } }
                if (names.isEmpty()) return "Error: There is no such tool or group."
                if (names.any { ToolLevels.level(s, it) != "off" }) return "Error: Only a tool that is off can be set to ask again."
                Prefs.get(ctx).update { st -> names.fold(st) { acc, n -> ToolLevels.set(acc, n, SelfHelp.allowAgainTarget("off")!!) } }
                done("tools", "$target asks again.", SelfHelpUndo("allow_again", target = target))
            }
            "turn_run_on" -> {
                val dao = AppDb.get(ctx).dao(); val a = dao.automationsOnce().firstOrNull { it.id.toString() == target || it.name == target } ?: return "Error: There is no such run."
                if (a.enabled) return "It is already on."
                dao.update(a.copy(enabled = true)); Scheduler.schedule(ctx, a.copy(enabled = true))
                done("runs", "${a.name} is on.", SelfHelpUndo("turn_run_on", target = a.id.toString()))
            }
            "run_now" -> {
                val dao = AppDb.get(ctx).dao(); val a = dao.automationsOnce().firstOrNull { it.id.toString() == target || it.name == target } ?: return "Error: There is no such run."
                Scheduler.runNow(ctx, a)
                done("runs", "Started ${a.name} now.")
            }
            "download_ear" -> {
                PhoneEar.attach(ctx); PhoneEar.load(mobile = false)
                done("models", "The download of ${megabytes(EarModel.bytes)} for listening started.")
            }
            else -> "Error: That fix is not allowed."
        }
    }
    // ---- undo ----

    /** Whether what [u] changed is another one by now: a later change or the person set it. What it was before the change counts as taken back. */
    private fun SelfHelpUndo.over(at: String, before: String = old) = now != null && at != now && at != before

    /** Takes back one app_change. Returns what changed back in a sentence, or null when it can no longer be done, also when it was changed since. */
    suspend fun undo(ctx: Context, u: SelfHelpUndo): String? {
        app.caboose.notforme.NotForMeTool.undo(ctx, u)?.let { return it }
        return try {
        when (u.action) {
            "use_builtin_search" -> {
                // Every version of this change ends with the built-in search.
                if (u.copy(now = SearchKind.BuiltIn.id).over(Prefs.get(ctx).value.searchKind.id)) return null
                Prefs.get(ctx).update { it.copy(searchBy = u.old) }
                SearchHub.reset()
                "${SearchKind.of(u.old).label} is in use again."
            }
            "set_model" -> {
                val job = ModelJob.of(u.target) ?: return null; val at = Prefs.get(ctx).value.pick(job)
                if (u.over("${at.server}\n${at.model}", "${at.server}\n${u.old}")) return null
                Prefs.get(ctx).update { it.choose(job, u.old, it.pick(job).server) }
                "${job.title} uses ${u.old.ifBlank { "its usual model" }} again."
            }
            "switch_service" -> {
                val sv = AppDb.get(ctx).dao().serversOnce().firstOrNull { it.id.toString() == u.target } ?: return null
                if (u.over((if (sv.enabled) "on" else "off") + ":" + sv.permission)) return null
                val parts = u.old.split(':')
                val on = parts.getOrNull(0) == "on"; val perm = parts.getOrNull(1) ?: sv.permission
                AppDb.get(ctx).dao().update(sv.copy(enabled = on, permission = perm))
                ToolRegistry(ctx).forget(sv.id)
                "${sv.name} is back ${if (on) "on" else "off"}."
            }
            "switch_mail" -> {
                val core = MailHub.accounts(ctx).get(u.target) ?: return null
                if (u.over(if (core.state() == MailState.Disabled) "off" else "on")) return null
                val on = u.old == "on"
                core.setState(if (on) MailState.Added else MailState.Disabled, System.currentTimeMillis())
                MailHub.sync(ctx)
                "Mail is back ${if (on) "on" else "off"}."
            }
            "allow_again" -> {
                val group = toolGroups().firstOrNull { it.name == u.target }
                val names = if (group != null) group.tools.filter { n -> Builtins.all.any { it.name == n } } else listOf(u.target).filter { n -> Builtins.all.any { it.name == n } }
                if (names.isEmpty() || names.any { ToolLevels.level(Prefs.get(ctx).value, it) !in setOf("ask", "off") }) return null
                Prefs.get(ctx).update { st -> names.fold(st) { acc, n -> ToolLevels.set(acc, n, "off") } }
                "${u.target} is off again."
            }
            "turn_run_on" -> {
                val dao = AppDb.get(ctx).dao(); val a = dao.automationsOnce().firstOrNull { it.id.toString() == u.target || it.name == u.target } ?: return null
                val off = a.copy(enabled = false); dao.update(off); Scheduler.schedule(ctx, off)
                "${a.name} is off again."
            }
            else -> null
        }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { null }
    }
}
