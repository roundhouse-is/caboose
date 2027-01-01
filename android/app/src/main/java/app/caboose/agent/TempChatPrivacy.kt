package app.caboose.agent

import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.NetworkProxyConfig
import app.caboose.net.PrivacyHeaders
import app.caboose.net.ProxyState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** Whether an on-device chat model is ready on this phone. Default is unavailable (Invariant 2). */
data class OnDeviceModelState(
    val available: Boolean = false,
    val label: String = "",
    val reason: String = "No on-device chat model is installed on this phone.",
)

/**
 * Per-chat privacy switches for one temporary chat.
 * Defaults follow the owner-approved design:
 *  - web search starts ON and remembers the last choice per person
 *  - page reading starts OFF
 *  - research and external tools start OFF (allowed local tools stay on)
 *  - automatic redaction starts ON for message text and search queries
 *  - per-attachment redaction toggle defaults to OFF
 *  - free page reader fallbacks start OFF
 *  - local-only mode is available only when an on-device chat model is installed
 */
@Serializable
data class TempChatSwitches(
    val webSearch: Boolean = true,
    val pageReading: Boolean = false,
    val researchAndTools: Boolean = false,
    val localOnly: Boolean = false,
    val redact: Boolean = true,
    val readerFallbacks: Boolean = false,
    val attachmentRedact: Map<String, Boolean> = emptyMap(),
    val localOnlyAvailable: Boolean = false,
    val localOnlyReason: String = "No on-device chat model is installed on this phone.",
) {
    val allowsNetwork: Boolean get() = !localOnly
    val effectiveWebSearch: Boolean get() = webSearch && !localOnly
    val effectivePageReading: Boolean get() = pageReading && !localOnly
    val effectiveResearch: Boolean get() = researchAndTools && webSearch && !localOnly
    val effectiveTools: Boolean get() = researchAndTools && !localOnly
    val allowsReaderFallbacks: Boolean get() = readerFallbacks && effectivePageReading

    fun shouldRedactAttachment(attachmentId: String): Boolean = attachmentRedact[attachmentId] == true

    fun withAttachmentRedact(attachmentId: String, on: Boolean): TempChatSwitches {
        if (attachmentId.isBlank()) return this
        val next = if (on) attachmentRedact + (attachmentId to true) else attachmentRedact - attachmentId
        return copy(attachmentRedact = next)
    }

    fun withoutAttachment(attachmentId: String): TempChatSwitches =
        if (attachmentId in attachmentRedact) copy(attachmentRedact = attachmentRedact - attachmentId) else this
}

/** Provider retention and training facts exposed to the search provider card. Terms must be verified before shipping live promises. */
data class SearchProviderPrivacy(
    val kind: SearchKind,
    val label: String,
    val recommended: Boolean,
    val isPrivate: Boolean,
    val freeReader: Boolean,
    val retentionLine: String,
    val trainingLine: String,
    val termsVerified: Boolean = false,
    val termsNote: String,
)

/** Catalog of privacy facts per [SearchKind], reusing [SearchKind.keeps] where available. */
object SearchPrivacyCatalog {
    val recommended: SearchKind = SearchKind.Searxng
    val freePageReaders: List<String> = listOf(SearchKind.Parallel.label, SearchKind.Firecrawl.label, SearchKind.Exa.label)
    const val TERMS_WARNING = "Retention and training depend on provider terms. Verify before use."

    fun of(kind: SearchKind): SearchProviderPrivacy = when (kind) {
        SearchKind.Searxng -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = true,
            isPrivate = true,
            freeReader = false,
            retentionLine = "Runs on your server. Retention follows your settings.",
            trainingLine = "No provider training on your own instance.",
            termsVerified = false,
            termsNote = "Check your server logs.",
        )
        SearchKind.BuiltIn -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = false,
            retentionLine = "Uses the free search chain. Terms depend on the service that answers.",
            trainingLine = "Some free services may keep or train on queries.",
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Parallel -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = true,
            retentionLine = kind.keeps,
            trainingLine = "May train on queries.",
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Tavily -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = "May train on queries.",
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Firecrawl -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = true,
            retentionLine = kind.keeps,
            trainingLine = TERMS_WARNING,
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Exa -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = true,
            retentionLine = kind.keeps,
            trainingLine = "May train on queries.",
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.DuckDuckGo -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = TERMS_WARNING,
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Wikipedia -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = true,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = "Does not train on search queries.",
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Brave -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = TERMS_WARNING,
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Mojeek -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = true,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = "No training reported. Up to 90 days for fault logs.",
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Kagi -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = TERMS_WARNING,
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
        SearchKind.Staan -> SearchProviderPrivacy(
            kind = kind,
            label = kind.label,
            recommended = false,
            isPrivate = false,
            freeReader = false,
            retentionLine = kind.keeps,
            trainingLine = TERMS_WARNING,
            termsVerified = false,
            termsNote = TERMS_WARNING,
        )
    }

    fun all(): List<SearchProviderPrivacy> = SearchKind.entries.map(::of)
}

/** Data for the compact search provider card shown when web search is enabled. */
data class SearchCardState(
    val visible: Boolean,
    val selected: SearchProviderPrivacy,
    val recommended: SearchProviderPrivacy,
    val freePageReadersOff: Boolean,
    val freePageReaderNames: List<String>,
    val ipNote: String,
    val ephemeralHeadersNote: String,
    val proxy: ProxyState,
)

/** Observable snapshot backing the temporary chat header, status line, privacy sheet, and switch sheet. */
data class TempChatPrivacySnapshot(
    val headerLabel: String = TempChatPrivacy.HEADER_LABEL,
    val headerContentDescription: String = TempChatPrivacy.HEADER_A11Y,
    val statusLine: String,
    val switches: TempChatSwitches,
    val staysOnPhone: List<String>,
    val canLeavePhone: List<String>,
    val stillLimited: List<String>,
    val searchCard: SearchCardState,
    val proxy: ProxyState,
    val ipVisibilityNote: String,
    val ephemeralHeadersNote: String,
    val privateModeActive: Boolean,
    val copyWarningTitle: String = TempChatPrivacy.COPY_WARNING_TITLE,
    val copyWarningBody: String = TempChatPrivacy.COPY_WARNING_BODY,
    val platformLimitNote: String = TempChatPrivacy.PLATFORM_LIMIT_NOTE,
    val metadataNote: String = TempChatPrivacy.METADATA_NOTE,
)

/** Rules and copy helpers for temporary chat privacy state. Pure apart from the pluggable [onDeviceModel] probe. */
object TempChatPrivacy {
    const val HEADER_LABEL = "Privacy"
    const val HEADER_A11Y = "Privacy and limits for this temporary chat"
    const val COPY_WARNING_TITLE = "Copy outside chat?"
    const val COPY_WARNING_BODY = "Other apps and your clipboard may keep this text after this chat closes."
    const val PLATFORM_LIMIT_NOTE = "OS crash logs follow platform rules, not Caboose."
    const val METADATA_NOTE = "Photos and files lose location and hidden data before sending."

    /** Hook for an on-device chat model runtime. Returns unavailable until a real runtime registers one. */
    @Volatile var onDeviceModel: () -> OnDeviceModelState = { OnDeviceModelState() }

    /** Initial switches for a newly opened temporary chat. */
    fun forChat(settings: Settings, onDevice: OnDeviceModelState = onDeviceModel()): TempChatSwitches =
        TempChatSwitches(
            webSearch = settings.tempWebSearch,
            pageReading = false,
            researchAndTools = false,
            localOnly = false,
            redact = true,
            readerFallbacks = false,
            attachmentRedact = emptyMap(),
            localOnlyAvailable = onDevice.available,
            localOnlyReason = if (onDevice.available) "" else onDevice.reason,
        )

    /** Applies the one-tap Private mode preset to ordinary-chat defaults. Does not delete saved facts or keys. */
    fun applyPrivateMode(settings: Settings): Settings = settings.copy(
        aboutOff = true,
        aboutCount = false,
        memOn = false,
        memSync = false,
        memCard = false,
        suggestionsOn = false,
        privateBrowser = true,
        resolveMerchantsAuto = false,
        toolOn = settings.toolOn + (PastChats.NAME to false),
        searchFreeFallback = if (settings.searchKind == SearchKind.Searxng) false else settings.searchFreeFallback,
    )

    fun isPrivateModeActive(settings: Settings): Boolean =
        settings.aboutOff &&
            !settings.aboutCount &&
            !settings.memOn &&
            !settings.memSync &&
            !settings.suggestionsOn &&
            settings.privateBrowser &&
            !settings.resolveMerchantsAuto &&
            settings.toolOn[PastChats.NAME] == false

    /** One short status line shown under the temporary chat header. Updates live when switches change. */
    fun statusLine(switches: TempChatSwitches, searchKind: SearchKind): String = buildList {
        add("No save")
        if (switches.localOnly) {
            add("Local only")
        } else {
            add(
                when {
                    !switches.webSearch -> "Web off"
                    searchKind != SearchKind.BuiltIn -> "Web on (${searchKind.label})"
                    else -> "Web on"
                },
            )
            if (switches.pageReading) add("Pages on")
            if (switches.webSearch && !switches.readerFallbacks) add("Readers off")
            add(if (switches.researchAndTools) "Tools on" else "Tools off")
        }
        add(if (switches.redact) "Redact on" else "Redact off")
    }.joinToString(" · ")

    fun searchCard(switches: TempChatSwitches, settings: Settings, proxy: ProxyState = NetworkProxyConfig.parse(settings.tempProxyUrl)): SearchCardState =
        SearchCardState(
            visible = switches.effectiveWebSearch,
            selected = SearchPrivacyCatalog.of(settings.searchKind),
            recommended = SearchPrivacyCatalog.of(SearchPrivacyCatalog.recommended),
            freePageReadersOff = !switches.readerFallbacks,
            freePageReaderNames = SearchPrivacyCatalog.freePageReaders,
            ipNote = proxy.ipNote,
            ephemeralHeadersNote = PrivacyHeaders.NOTE,
            proxy = proxy,
        )

    fun snapshot(
        switches: TempChatSwitches,
        settings: Settings,
        proxy: ProxyState = NetworkProxyConfig.parse(settings.tempProxyUrl),
    ): TempChatPrivacySnapshot {
        val search = searchCard(switches, settings, proxy)
        val stays = listOf(
            "Messages stay in memory only and are not saved to Chats.",
            "About me, Nowledge Mem, and past chats are not read or written.",
            "Backups and sync skip this chat.",
            "Placeholder mapping stays in memory only.",
        )
        val leaves = buildList {
            if (switches.localOnly) {
                add("Network calls are off while Local only is on.")
            } else {
                add("Your AI server sees the text and files you send.")
                if (switches.webSearch) add("Search words go to ${search.selected.label}. ${search.selected.retentionLine}")
                if (switches.pageReading) {
                    add(if (switches.readerFallbacks) "Page URLs can go to sites and free readers." else "Page URLs go directly to sites. Free page readers are off.")
                }
                add(proxy.ipNote)
            }
        }
        val limits = listOf(
            "App name, version, and platform leave with network requests.",
            PrivacyHeaders.NOTE,
            "Recent apps preview is covered when you switch away.",
            PLATFORM_LIMIT_NOTE,
        )
        return TempChatPrivacySnapshot(
            statusLine = statusLine(switches, settings.searchKind),
            switches = switches,
            staysOnPhone = stays,
            canLeavePhone = leaves,
            stillLimited = limits,
            searchCard = search,
            proxy = proxy,
            ipVisibilityNote = proxy.ipNote,
            ephemeralHeadersNote = PrivacyHeaders.NOTE,
            privateModeActive = isPrivateModeActive(settings),
        )
    }

    /** Volatile tail note appended to the newest user message (never to the frozen system prompt). */
    fun tailNote(switches: TempChatSwitches?): String {
        if (switches == null) return ""
        val parts = buildList {
            if (switches.localOnly) {
                add("Local-only mode is on: do not call web or network tools.")
            } else {
                if (!switches.webSearch) add("Web search is off for this temporary chat.")
                if (!switches.pageReading) add("Page reading is off for this temporary chat.")
                if (!switches.researchAndTools) add("Research and external tools are off for this temporary chat.")
            }
            if (switches.redact) {
                add("Personal details may be replaced with bracketed placeholders such as [NAME_1]; keep every placeholder unchanged in your reply so this phone can restore it locally.")
            }
        }
        return if (parts.isEmpty()) "" else "\n\n[Temporary chat: ${parts.joinToString(" ")}]"
    }
}

/** In-memory observable holder for one temporary chat's privacy switches and snapshot. Never persisted to Room. */
class TempChatPrivacyState(
    initial: TempChatSwitches,
    private val settings: () -> Settings,
    private val persistWebSearch: (Boolean) -> Unit = {},
    private val persistProxyUrl: (String) -> Unit = {},
) {
    private val _switches = MutableStateFlow(initial)
    val switches: StateFlow<TempChatSwitches> = _switches.asStateFlow()

    private val _snapshot = MutableStateFlow(TempChatPrivacy.snapshot(initial, settings()))
    val snapshot: StateFlow<TempChatPrivacySnapshot> = _snapshot.asStateFlow()

    fun refresh() {
        _snapshot.value = TempChatPrivacy.snapshot(_switches.value, settings())
    }

    private fun update(transform: (TempChatSwitches) -> TempChatSwitches) {
        val next = transform(_switches.value)
        _switches.value = next
        _snapshot.value = TempChatPrivacy.snapshot(next, settings())
    }

    /** Remembers the last choice per person in preferences. */
    fun setWebSearch(on: Boolean) {
        update { it.copy(webSearch = on) }
        persistWebSearch(on)
    }

    fun setPageReading(on: Boolean) = update { it.copy(pageReading = on) }

    fun setResearchAndTools(on: Boolean) = update { it.copy(researchAndTools = on) }

    /** Refuses to enable local-only mode when no on-device chat model is installed. */
    fun setLocalOnly(on: Boolean): Boolean {
        if (on && !_switches.value.localOnlyAvailable) return false
        update { it.copy(localOnly = on) }
        return true
    }

    fun setRedact(on: Boolean) = update { it.copy(redact = on) }

    fun setReaderFallbacks(on: Boolean) = update { it.copy(readerFallbacks = on) }

    fun setAttachmentRedact(attachmentId: String, on: Boolean) = update { it.withAttachmentRedact(attachmentId, on) }

    fun removeAttachment(attachmentId: String) = update { it.withoutAttachment(attachmentId) }

    fun setProxyUrl(url: String): ProxyState {
        val clean = url.trim()
        val parsed = NetworkProxyConfig.parse(clean)
        if (clean.isEmpty() || parsed.valid) {
            persistProxyUrl(clean)
        }
        _snapshot.value = TempChatPrivacy.snapshot(_switches.value, settings(), parsed)
        return parsed
    }

    companion object {
        fun forPrefs(prefs: Prefs, onDevice: OnDeviceModelState = TempChatPrivacy.onDeviceModel()): TempChatPrivacyState =
            TempChatPrivacyState(
                initial = TempChatPrivacy.forChat(prefs.value, onDevice),
                settings = { prefs.value },
                persistWebSearch = { on -> prefs.update { it.copy(tempWebSearch = on) } },
                persistProxyUrl = { url -> prefs.update { it.copy(tempProxyUrl = url) } },
            )
    }
}
