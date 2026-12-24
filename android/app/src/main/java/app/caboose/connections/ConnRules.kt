package app.caboose.connections

import app.caboose.data.Opened
import app.caboose.agent.SearchKind
import app.caboose.agent.ToolStep
import app.caboose.agent.WebSearch
import app.caboose.mail.Fault
import app.caboose.mail.MailState
import app.caboose.mem.MemStatus
import app.caboose.net.McpState
import app.caboose.suggestions.SuggestionContext
import app.caboose.suggestions.SuggestionKind
import app.caboose.suggestions.SuggestionLedger
import app.caboose.suggestions.SuggestionRules
import app.caboose.ui.Link
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ConnState(val key: String, val tag: String) {
    On("on", "On"),
    Off("off", "Off"),
    NeedsYou("needs_you", "Needs you"),
    NotWorking("not_working", "Not working"),
    SetUp("set_up", "Set up"),
}

enum class ConnGroup(val key: String, val title: String) {
    Server("server", "Server"),
    WebSearch("web_search", "Web search"),
    Memory("memory", "Memory"),
    Mail("mail", "Mail"),
    OtherServices("other_services", "Other services"),
    ThisPhone("this_phone", "This phone"),
}

enum class SearchStatusKind { Ok, Checking, KeyRefused, Failed }

data class ConnRow(
    val id: String,
    val group: ConnGroup,
    val name: String,
    val line: String,
    val state: ConnState,
    val tag: String = state.tag,
    val action: String? = null,
    val checking: Boolean = false,
    val monoName: Boolean = false,
)

/**
 * Pure state, ordering, heading and offer rules for Connections across Android and iPhone.
 * Tested against connections.json.
 */
object ConnRules {
    private val clockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    fun formatTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        if (epochMs <= 0L) "" else Instant.ofEpochMilli(epochMs).atZone(zone).format(clockFmt)

    fun offlineLine(base: String, checkedAtText: String): String {
        if (checkedAtText.isBlank()) return base
        if (base.isBlank()) return "Not checked since $checkedAtText."
        return if (base.endsWith(".")) "$base Not checked since $checkedAtText." else "$base. Not checked since $checkedAtText."
    }

    fun visibleGroups(platform: String, listLoaded: Boolean, canUseTools: Boolean): List<ConnGroup> {
        val base = if (platform == "ios") {
            listOf(ConnGroup.WebSearch, ConnGroup.Memory, ConnGroup.Mail, ConnGroup.OtherServices, ConnGroup.ThisPhone)
        } else {
            listOf(ConnGroup.Server, ConnGroup.WebSearch, ConnGroup.Memory, ConnGroup.Mail, ConnGroup.OtherServices, ConnGroup.ThisPhone)
        }
        if (!listLoaded || canUseTools) return base
        return base.filter { it != ConnGroup.WebSearch && it != ConnGroup.Mail }
    }

    fun servicesDisabledNote(listLoaded: Boolean, canUseTools: Boolean): String? =
        if (listLoaded && !canUseTools) "Your server's models cannot use tools, so services are not used." else null

    fun needsYouCount(rows: List<ConnRow>): Int = rows.count { it.state == ConnState.NeedsYou }

    fun heading(needsYou: Int): String = when {
        needsYou <= 0 -> "Connections"
        needsYou == 1 -> "Connections · 1 needs you"
        else -> "Connections · $needsYou need you"
    }

    fun settingsPointer(needsYou: Int): Pair<String, Boolean> = when {
        needsYou <= 0 -> "All on" to false
        needsYou == 1 -> "1 needs you" to true
        else -> "$needsYou need you" to true
    }

    fun serverRow(
        id: String,
        name: String,
        link: Link,
        lastLink: Link = link,
        modelCount: Int = 0,
        hasList: Boolean = true,
        needsKey: Boolean = false,
        /** Why its key did not open now, else blank. There is nothing for the person to do. */
        shutLine: String = "",
        oauth: Boolean = false,
        network: Boolean = true,
        checkedAtText: String = "",
    ): ConnRow {
        val checking = link == Link.Checking
        val offline = !network && (link == Link.Down || link == Link.Checking)
        val eff = when {
            link == Link.Refused -> Link.Refused
            checking || offline -> if (lastLink == Link.Checking || lastLink == Link.Down && offline) Link.Ok else lastLink
            else -> link
        }
        return when {
            shutLine.isNotEmpty() -> ConnRow(id = id, group = ConnGroup.Server, name = name, line = shutLine, state = ConnState.NotWorking, checking = checking)
            needsKey || eff == Link.Refused -> ConnRow(
                id = id,
                group = ConnGroup.Server,
                name = name,
                line = if (oauth) "Sign-in expired. Sign in again." else if (needsKey) "Needs its key." else "The server refused the key.",
                state = ConnState.NeedsYou,
                action = if (oauth) "Sign in again" else "Fix the key",
                checking = checking,
            )
            eff == Link.Down -> ConnRow(
                id = id,
                group = ConnGroup.Server,
                name = name,
                line = "Cannot reach the server.",
                state = ConnState.NotWorking,
                checking = checking,
            )
            else -> {
                val base = when {
                    eff == Link.Unknown -> "Not checked"
                    !hasList -> "Connected, no model list"
                    modelCount == 1 -> "1 model"
                    else -> "$modelCount models"
                }
                ConnRow(
                    id = id,
                    group = ConnGroup.Server,
                    name = name,
                    line = if (offline) offlineLine(base, checkedAtText) else base,
                    state = ConnState.On,
                    checking = checking,
                )
            }
        }
    }

    fun searchRow(
        kind: SearchKind,
        hasKey: Boolean,
        status: SearchStatusKind,
        lastStatus: SearchStatusKind = status,
        network: Boolean = true,
        checkedAtText: String = "",
        shut: Opened? = null, shutLine: String = "",
    ): ConnRow {
        if (kind == SearchKind.BuiltIn) {
            return ConnRow(
                id = "web_search",
                group = ConnGroup.WebSearch,
                name = kind.label,
                line = "No account needed",
                state = ConnState.On,
            )
        }
        if (kind.needsKey && !hasKey) {
            return ConnRow(
                id = "web_search",
                group = ConnGroup.WebSearch,
                name = kind.label,
                line = shutLine.ifEmpty { "${kind.label} needs a key." },
                state = if (shut == Opened.NotNow) ConnState.NotWorking else ConnState.NeedsYou,
                action = if (shut == Opened.NotNow) null else "Fix the key",
            )
        }
        val checking = status == SearchStatusKind.Checking
        val offline = !network && (status == SearchStatusKind.Failed || status == SearchStatusKind.Checking)
        val eff = when {
            checking || offline -> if (lastStatus == SearchStatusKind.Checking || lastStatus == SearchStatusKind.Failed && offline) SearchStatusKind.Ok else lastStatus
            else -> status
        }
        return when (eff) {
            SearchStatusKind.KeyRefused -> ConnRow(
                id = "web_search",
                group = ConnGroup.WebSearch,
                name = kind.label,
                line = "${kind.label} refused the key.",
                state = ConnState.NeedsYou,
                action = "Fix the key",
                checking = checking,
            )
            SearchStatusKind.Failed -> ConnRow(
                id = "web_search",
                group = ConnGroup.WebSearch,
                name = kind.label,
                line = "${kind.label} does not answer. Built in answers until it works.",
                state = ConnState.NotWorking,
                checking = checking,
            )
            SearchStatusKind.Ok, SearchStatusKind.Checking -> {
                val base = "Every web search, in chats, runs and research"
                ConnRow(
                    id = "web_search",
                    group = ConnGroup.WebSearch,
                    name = kind.label,
                    line = if (offline) offlineLine(base, checkedAtText) else base,
                    state = ConnState.On,
                    checking = checking,
                )
            }
        }
    }

    fun memoryRow(
        hasUrl: Boolean,
        memOn: Boolean,
        status: MemStatus,
        lastStatus: MemStatus = status,
        spaceName: String = "",
        network: Boolean = true,
        checkedAtText: String = "",
        shut: Opened? = null, shutLine: String = "",
        why: String = "",
    ): ConnRow {
        if (!hasUrl) {
            return ConnRow(
                id = "memory",
                group = ConnGroup.Memory,
                name = "On this phone",
                line = "Use the memory you keep in Nowledge Mem",
                state = ConnState.SetUp,
                action = "Use Nowledge Mem",
            )
        }
        if (!memOn) {
            return ConnRow(
                id = "memory",
                group = ConnGroup.Memory,
                name = "Nowledge Mem",
                line = "Off. Chats use this phone's memory.",
                state = ConnState.Off,
            )
        }
        if (shut != null) {
            return ConnRow(
                id = "memory",
                group = ConnGroup.Memory,
                name = "Nowledge Mem",
                line = shutLine,
                state = if (shut == Opened.NotNow) ConnState.NotWorking else ConnState.NeedsYou,
                action = if (shut == Opened.NotNow) null else "Fix the key",
            )
        }
        val checking = status == MemStatus.Checking
        val offline = !network && (status == MemStatus.Unreachable || status == MemStatus.Checking)
        val eff = when {
            checking || offline -> if (lastStatus == MemStatus.Checking || lastStatus == MemStatus.Unreachable && offline) MemStatus.Connected else lastStatus
            else -> status
        }
        return when (eff) {
            MemStatus.KeyRefused -> ConnRow(
                id = "memory",
                group = ConnGroup.Memory,
                name = "Nowledge Mem",
                line = "Mem refused the key. Chats use this phone's memory.",
                state = ConnState.NeedsYou,
                action = "Fix the key",
                checking = checking,
            )
            MemStatus.Unreachable -> ConnRow(
                id = "memory",
                group = ConnGroup.Memory,
                name = "Nowledge Mem",
                line = why.ifBlank { "Cannot reach Mem." } + " Using this phone's memory.",
                state = ConnState.NotWorking,
                checking = checking,
            )
            MemStatus.Connected, MemStatus.NotChecked, MemStatus.Checking -> {
                val base = if (spaceName.isNotBlank()) "Chats use your Mem, space $spaceName" else "Chats use your Mem"
                ConnRow(
                    id = "memory",
                    group = ConnGroup.Memory,
                    name = "Nowledge Mem",
                    line = if (offline) offlineLine(base, checkedAtText) else base,
                    state = ConnState.On,
                    checking = checking,
                )
            }
        }
    }

    fun mailEmptyRow(): ConnRow = ConnRow(
        id = "mail_empty",
        group = ConnGroup.Mail,
        name = "Mail",
        line = "Codes, reminders and alerts from your mail",
        state = ConnState.SetUp,
        action = "Add mail",
    )

    /** [asks]: a calendar of the mailbox waits for the person's answer, see [app.caboose.calendar.CalendarAsk]. */
    fun mailRow(
        id: String,
        address: String,
        state: MailState,
        lastState: MailState = state,
        detail: String = "",
        network: Boolean = true,
        checkedAtText: String = "",
        asks: Boolean = false,
    ): ConnRow {
        val checking = state == MailState.Checking
        val offline = !network && (state == MailState.Offline || state is MailState.Failed || state == MailState.Checking)
        val eff = when {
            checking || offline -> if (lastState == MailState.Checking || ((lastState == MailState.Offline || lastState is MailState.Failed) && offline)) MailState.Connected else lastState
            else -> state
        }
        val refusedFaults = setOf(Fault.PasswordRefused, Fault.NeedsAppPassword, Fault.AppPasswordsOff)
        return when {
            eff == MailState.Disabled && !asks -> ConnRow(
                id = id,
                group = ConnGroup.Mail,
                name = address,
                line = "Off.",
                state = ConnState.Off,
                monoName = true,
            )
            eff == MailState.NeedsSignIn -> ConnRow(
                id = id,
                group = ConnGroup.Mail,
                name = address,
                line = "Sign-in expired. Sign in again.",
                state = ConnState.NeedsYou,
                action = "Sign in again",
                checking = checking,
                monoName = true,
            )
            eff is MailState.Failed && eff.fault in refusedFaults -> ConnRow(
                id = id,
                group = ConnGroup.Mail,
                name = address,
                line = detail.ifBlank { "The password was refused." },
                state = ConnState.NeedsYou,
                action = "Sign in again",
                checking = checking,
                monoName = true,
            )
            // One refusal is nothing yet: Caboose tries again by itself, see MailDoor.
            eff == MailState.Offline || eff == MailState.Slow || eff is MailState.Failed && eff.fault != Fault.RefusedOnce -> ConnRow(
                id = id,
                group = ConnGroup.Mail,
                name = address,
                line = detail.ifBlank { "Cannot reach mail." },
                state = ConnState.NotWorking,
                checking = checking,
                monoName = true,
            )
            else -> {
                val base = if (asks) "A calendar needs your answer." else detail.ifBlank { "Connected" }
                ConnRow(
                    id = id,
                    group = ConnGroup.Mail,
                    name = address,
                    line = if (offline) offlineLine(base, checkedAtText) else base,
                    state = if (asks) ConnState.NeedsYou else ConnState.On,
                    checking = checking,
                    monoName = true,
                )
            }
        }
    }

    fun serviceRow(
        id: String,
        name: String,
        state: McpState,
        lastState: McpState = state,
        detail: String = "",
        toolCount: Int? = null,
        network: Boolean = true,
        checkedAtText: String = "",
    ): ConnRow {
        val checking = state == McpState.Discovering
        val offline = !network && (state == McpState.Failed || state == McpState.Discovering)
        val eff = when {
            checking || offline -> if (lastState == McpState.Discovering || (lastState == McpState.Failed && offline)) McpState.Connected else lastState
            else -> state
        }
        return when (eff) {
            McpState.Disabled -> ConnRow(
                id = id,
                group = ConnGroup.OtherServices,
                name = name,
                line = "Off. Tools are not offered.",
                state = ConnState.Off,
            )
            McpState.NeedsSignIn -> {
                val expired = "expired" in detail.lowercase()
                ConnRow(
                    id = id,
                    group = ConnGroup.OtherServices,
                    name = name,
                    line = when {
                        expired -> "Sign-in expired. Sign in again."
                        detail.isBlank() || detail == "Sign in" -> "Sign in to use this service"
                        else -> detail
                    },
                    state = ConnState.NeedsYou,
                    action = if (expired) "Sign in again" else "Sign in",
                    checking = checking,
                )
            }
            McpState.Failed -> ConnRow(
                id = id,
                group = ConnGroup.OtherServices,
                name = name,
                line = "Cannot connect. ${detail.ifBlank { "No reason given." }}",
                state = ConnState.NotWorking,
                checking = checking,
            )
            McpState.Degraded -> ConnRow(
                id = id,
                group = ConnGroup.OtherServices,
                name = name,
                line = detail.ifBlank { "Reachable, slow or some tools failed" },
                state = ConnState.On,
                checking = checking,
            )
            McpState.Connected, McpState.Added, McpState.Discovering -> {
                val base = when {
                    toolCount == null -> "Connected"
                    toolCount == 1 -> "1 tool"
                    else -> "$toolCount tools"
                }
                ConnRow(
                    id = id,
                    group = ConnGroup.OtherServices,
                    name = name,
                    line = if (offline) offlineLine(base, checkedAtText) else base,
                    state = ConnState.On,
                    checking = checking,
                )
            }
        }
    }

    fun phonePermissionRow(
        id: String,
        name: String,
        granted: Boolean,
        askedBefore: Boolean,
        canAskAgain: Boolean,
        switchOff: Boolean = false,
        allowedLine: String,
        notAskedLine: String,
        refusedLine: String,
    ): ConnRow = when {
        granted && !switchOff -> ConnRow(
            id = id,
            group = ConnGroup.ThisPhone,
            name = name,
            line = allowedLine,
            state = ConnState.On,
        )
        switchOff || (!granted && askedBefore && !canAskAgain) -> ConnRow(
            id = id,
            group = ConnGroup.ThisPhone,
            name = name,
            line = refusedLine,
            state = ConnState.NeedsYou,
        )
        else -> ConnRow(
            id = id,
            group = ConnGroup.ThisPhone,
            name = name,
            line = notAskedLine,
            state = ConnState.SetUp,
            tag = "Not asked",
        )
    }
}

enum class OfferKind(val id: String) {
    Search("search"),
    Mail("mail"),
    ;

    fun toSuggestionKind(): SuggestionKind = when (this) {
        Search -> SuggestionKind.Search
        Mail -> SuggestionKind.Mail
    }
}

data class ChatOffer(
    val kind: OfferKind,
    val line: String,
    val button: String,
    val declineButton: String = "No thanks",
)

/** Pure rules for missing-connection chat offers backed by [SuggestionRules]. */
object ConnOffers {
    fun copy(kind: OfferKind): ChatOffer = when (kind) {
        OfferKind.Search -> ChatOffer(
            kind = OfferKind.Search,
            line = "The free search was turned away, so only Wikipedia was searched.",
            button = "Set up a search service",
        )
        OfferKind.Mail -> ChatOffer(
            kind = OfferKind.Mail,
            line = "Caboose can look in your mail once a mailbox is added.",
            button = "Add mail",
        )
    }

    fun eligible(
        kind: OfferKind,
        ledger: SuggestionLedger,
        context: SuggestionContext,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ChatOffer? {
        val decision = SuggestionRules.evaluate(ledger, kind.toSuggestionKind(), context, nowMs, zone)
        return if (decision.shown) copy(kind) else null
    }

    fun searchTriggered(steps: List<ToolStep>): Boolean =
        steps.any { it.status == "done" && (it.name == "web.search" || it.name == "web_search") && WebSearch.WIKIPEDIA_ONLY in it.result }

    /** Plain fault line shown when the free search was turned away and no suggestion card is shown. */
    fun searchFactLine(steps: List<ToolStep>, offerShown: Boolean): String? =
        if (!offerShown && searchTriggered(steps)) copy(OfferKind.Search).line else null
}
