package app.caboose.agent

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** The state card and the report of one part of Caboose, shared by `app_status`, the card in the chat and the shared cases. */
@Serializable
data class FixOpt(
    val action: String,
    val target: String = "",
    val label: String,
    val asks: Boolean = false,
    /** It costs money or downloads, so a tap on its button asks once more. */
    @SerialName("evenInAuto") val confirms: Boolean = false,
) {
    fun confirms(auto: Boolean) = confirms && !auto
}

@Serializable
data class SelfHelpCard(
    val tone: String,
    val head: String,
    val state: String = "",
    val why: String = "",
    val jobs: List<List<String>> = emptyList(),
    val buttons: List<String> = emptyList(),
)

@Serializable
data class SelfHelpState(
    val part: String,
    val title: String,
    val subject: String = "",
    val status: String = "Working",
    val tone: String = "green",
    val why: String = "",
    val rows: List<String> = emptyList(),
    val lastFault: String = "",
    val working: String = "",
    val stateInReport: Boolean = true,
    val fixes: List<FixOpt> = emptyList(),
    val screen: String,
    val screenTitle: String,
    val extraScreen: String = "",
    val cardState: String = "",
    val setup: Boolean = false,
    val jobs: List<List<String>> = emptyList(),
)

@Serializable
data class SelfHelpCase(val name: String, val state: SelfHelpState, val lines: List<String>, val card: SelfHelpCard)

@Serializable
data class ForbiddenCase(val action: String, val target: String = "", val value: String = "", val candidates: List<String> = emptyList())

@Serializable
data class SelfHelpUndo(val action: String, val target: String = "", val old: String = "", /** What it was after the change. Null on a receipt of an older version. */ val now: String? = null)

@Serializable
data class UndoCase(val name: String, val action: String, val result: String, val canUndo: Boolean, val receipt: String)

@Serializable
data class TailCase(val name: String, val before: String, val after: String, val line: String? = null)

@Serializable
data class SelfHelpVectors(
    val cases: List<SelfHelpCase>,
    val forbidden: List<ForbiddenCase> = emptyList(),
    val undo: List<UndoCase> = emptyList(),
    val tail: List<TailCase> = emptyList(),
)

object SelfHelp {
    const val STATUS_NAME = "app_status"
    const val CHANGE_NAME = "app_change"
    const val KIND = "selfhelp"

    val PARTS = listOf("server", "models", "search", "services", "mail", "memory", "runs", "phone", "tools")
    val FIX_ACTIONS = listOf(
        "check_server", "check_service", "check_mail", "check_search",
        "use_builtin_search", "set_model", "switch_service", "switch_mail",
        "allow_again", "turn_run_on", "run_now", "download_ear",
    )
    val READ_FIXES = setOf("check_server", "check_service", "check_mail")
    val FORBIDDEN = setOf(
        "set_key", "paste_key", "type_key", "change_key", "sign_in", "sign_out",
        "remove", "remove_server", "remove_service", "remove_mail", "remove_run",
        "set_auto_mode", "auto_mode", "set_always", "always", "allow_permission",
        "permission", "set_instructions", "instructions", "use_model",
    )

    /** Fixed text. It names the parts and the kinds of fix, never what is set up. */
    const val STATUS_DESCRIPTION = "Read the state of one part of Caboose from the phone: server, models, search, services, mail, memory, runs, phone or tools. " +
        "The report holds the same facts as that screen, its last fault and the fixes the app offers. Answer only from the report. " +
        "Name only the fixes and screens that it lists. Never ask for a key, a token, a password or a client id in the chat: " +
        "say to paste it on the screen the report names. Never guess a cause that the report does not give. " +
        "A scheduled run may read this. It never changes anything."

    const val CHANGE_DESCRIPTION = "Make one fix that the last app_status report offered, by its action and target. " +
        "Only these actions are allowed: check_server, check_service, check_mail, check_search, use_builtin_search, set_model, " +
        "switch_service, switch_mail, allow_again, turn_run_on, run_now, download_ear. " +
        "A check only reads unless the search service bills each search; that asks first. " +
        "Use a model for a job only when the person named it or exactly one model fits by its list, and then it asks first. " +
        "Never ask to type or paste a key, password or client id; never sign in or out; never remove a server, service, mailbox or run; " +
        "never turn auto mode on or set a tool to always; never allow a system permission; never change the person's instructions. " +
        "Those are refused even in auto mode. For those things, open the screen the report names instead."

    val statusSchema: JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("part", buildJsonObject {
                put("type", "string")
                put("enum", JsonArray(PARTS.map { JsonPrimitive(it) }))
                put("description", "The one part to read: ${PARTS.joinToString(", ")}")
            })
        })
        put("required", JsonArray(listOf(JsonPrimitive("part"))))
    }

    val changeSchema: JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("action", buildJsonObject {
                put("type", "string")
                put("enum", JsonArray(FIX_ACTIONS.map { JsonPrimitive(it) }))
                put("description", "The fix action that the report offered")
            })
            put("target", buildJsonObject { put("type", "string"); put("description", "The id, name or group from the report, such as a server or run id or a job:model") })
            put("value", buildJsonObject { put("type", "string"); put("description", "The value the fix takes, if any, such as the model for set_model") })
        })
        put("required", JsonArray(listOf(JsonPrimitive("action"))))
    }

    private fun lowerFirst(s: String) = s.replaceFirstChar { if (it.isUpperCase()) it.lowercaseChar() else it }

    fun fixLine(f: FixOpt): String = f.action + (if (f.target.isNotEmpty()) ":${f.target}" else "") + " (" + (if (f.asks) "asks first" else "no ask") + ")"

    fun lines(s: SelfHelpState): List<String> = buildList {
        add("Part: ${s.part}")
        addAll(s.rows)
        if (s.stateInReport) add("State: ${lowerFirst(s.status)}.")
        if (s.lastFault.isNotBlank()) add("Last fault: ${s.lastFault}")
        add(if (s.fixes.isEmpty()) "Fixes: none." else "Fixes: " + s.fixes.joinToString(", ") { fixLine(it) } + ".")
        add("Screens: ${s.screen}." + if (s.extraScreen.isNotBlank()) " ${s.extraScreen}" else "")
    }

    fun card(s: SelfHelpState): SelfHelpCard {
        val stateLine = when {
            s.cardState.isNotBlank() -> s.cardState
            s.jobs.isNotEmpty() -> ""
            else -> "${s.subject} · ${s.status}"
        }
        val open = if (s.setup && s.fixes.isEmpty()) "Set up ${s.subject}" else "Open ${s.screenTitle}"
        val buttons = buildList {
            s.fixes.firstOrNull()?.let { add(it.label) }
            add(open)
        }.take(2)
        return SelfHelpCard(s.tone, s.title, stateLine, s.why, s.jobs, buttons)
    }

    fun cardJson(s: SelfHelpState): String = Json { encodeDefaults = true }.encodeToString(SelfHelpCard.serializer(), card(s))
    fun readCard(raw: String): SelfHelpCard? = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(SelfHelpCard.serializer(), raw) }.getOrNull()
    fun encodeState(s: SelfHelpState): String = Json { encodeDefaults = true }.encodeToString(SelfHelpState.serializer(), s)
    fun readState(raw: String): SelfHelpState? = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(SelfHelpState.serializer(), raw) }.getOrNull()
    fun encodeUndo(u: SelfHelpUndo): String = Json { encodeDefaults = true }.encodeToString(SelfHelpUndo.serializer(), u)
    fun readUndo(raw: String): SelfHelpUndo? = if (raw.isBlank()) null else runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(SelfHelpUndo.serializer(), raw) }.getOrNull()

    /** The sentence on a receipt after an `app_change`, or why it did not help. */
    fun receipt(result: String): String {
        val t = result.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return "Setting changed."
        return if (t.last() in ".!?") t else "$t."
    }

    /** Whether Undo is offered on the receipt of an `app_change` that returned [result]. */
    fun canUndo(action: String, result: String): Boolean {
        if (result.startsWith("Error:") || result.startsWith("Still not working")) return false
        return when (action) {
            "use_builtin_search" -> result != "The built-in search was already in use."
            "set_model", "switch_service", "switch_mail", "allow_again" -> true
            "turn_run_on" -> result != "It is already on."
            else -> false
        }
    }

    /** One short phrase for the tail line when [part] changed from [before] to [after], in the words of its screen. */
    fun changeSummary(part: String, s: SelfHelpState): String {
        fun clean(t: String) = t.trim().trimEnd('.').replace(Regex("\\s+"), " ")
        return when (part) {
            "search" -> "web search is ${clean(s.subject)}, " + when {
                s.tone == "green" && s.why.startsWith("Last search") -> "it answers"
                s.tone == "green" -> "it is ready"
                else -> s.status.lowercase()
            }
            "server" -> "the server is ${clean(s.subject)}, " + if (s.tone == "green") "it answers" else s.status.lowercase()
            "models" -> "models are ${s.status.lowercase()}"
            "services" -> if (s.tone == "green") "services are ready" else "services: ${clean(s.subject)} is ${s.status.lowercase()}"
            "mail" -> if (s.tone == "green") "mail is working" else "mail: ${clean(s.subject)} is ${s.status.lowercase()}"
            "memory" -> "memory is ${clean(s.subject)}"
            "runs" -> "runs: ${clean(s.subject)} is ${s.status.lowercase()}"
            "phone" -> "phone permissions are ${s.status.lowercase()}"
            "tools" -> if (s.tone == "green") "tools are ready" else "tools: ${clean(s.why)}"
            else -> "${s.title.lowercase()} is ${s.status.lowercase()}"
        }
    }

    /** The single tail line after a change made on a screen opened from the chat, or null when nothing changed. */
    fun changedTail(before: Map<String, SelfHelpState>, after: Map<String, SelfHelpState>): String? {
        val changed = PARTS.filter { p -> before[p] != null && after[p] != null && lines(before[p]!!) != lines(after[p]!!) } +
            (before.keys + after.keys).filter { it !in PARTS }.distinct().sorted()
        val parts = changed.mapNotNull { p -> after[p]?.let { changeSummary(p, it) } }
        return if (parts.isEmpty()) null else "Changed in Settings since your last answer: ${parts.joinToString("; ")}."
    }

    /** What the gate of `app_change` does before it runs. A read fix does not ask, except a billed search check and a download. */
    data class Gate(val refused: String? = null, val asks: Boolean = false)

    fun gate(action: String, target: String = "", value: String = "", billedSearch: Boolean = false, candidates: List<String> = emptyList(), personText: String = ""): Gate {
        if (action in FORBIDDEN) return Gate(refused = refusal(action))
        if (action !in FIX_ACTIONS) return Gate(refused = "There is no such fix: ${action.take(40)}. Only the fixes the report lists can be made.")
        return when (action) {
            "check_server", "check_service", "check_mail" -> Gate()
            "check_search" -> Gate(asks = billedSearch)
            "set_model" -> if (!modelAllowed(value, candidates, personText)) Gate(refused = "Pick a model the person named, or when only one fits by its list. Never by name or size.") else Gate(asks = true)
            "allow_again" -> Gate(asks = true)
            "use_builtin_search", "switch_service", "switch_mail", "turn_run_on", "run_now", "download_ear" -> Gate(asks = true)
            else -> Gate()
        }
    }

    fun refusal(action: String): String = when (action) {
        "set_key", "paste_key", "type_key", "change_key" -> "A key is entered only on the screen that seals it, never in the chat or by the model."
        "sign_in", "sign_out" -> "Only the person signs in or out, on the screen and in the browser."
        "remove", "remove_server", "remove_service", "remove_mail", "remove_run" -> "The model never removes a server, a service, a mailbox or a run."
        "set_auto_mode", "auto_mode", "set_always", "always" -> "Auto mode and Always are the person's own levers, never the model's."
        "allow_permission", "permission" -> "Only the phone can allow a system permission. Open the phone settings instead."
        "set_instructions", "instructions" -> "The person's instructions are their own words and are never changed by the model."
        "use_model" -> "The model never picks a model by name, size or price for a job."
        else -> "That change is not one the model may make."
    }

    /** A model may be picked only when the person named it in their words, or when exactly one model fits by its list. */
    fun modelAllowed(model: String, candidates: List<String>, personText: String): Boolean {
        val m = model.trim()
        if (m.isEmpty()) return false
        if (candidates.map { it.trim() }.filter { it.isNotEmpty() } == listOf(m)) return true
        return m.length >= 2 && Regex("(?<![A-Za-z0-9])" + Regex.escape(m) + "(?![A-Za-z0-9])").containsMatchIn(personText)
    }

    /** `allow_again` only takes an off tool back to ask, never to always. */
    fun allowAgainTarget(level: String): String? = if (level == "off") "ask" else null
}
