import Foundation

/// Per-chat privacy switches for a temporary chat. Overrides live in memory only
/// and are never persisted to SwiftData, UserDefaults, logs, or backups.
/// Only the user's remembered default for `webSearch` is saved on device.
nonisolated struct TempPrivacyState: Codable, Equatable, Sendable {
    /// Owner decision 1: starts ON in temporary chat and remembers last choice.
    var webSearch: Bool
    /// Default OFF: blocks `web_fetch` and third-party reader fallbacks.
    var pageReading: Bool
    /// Default OFF: blocks research, browser, mail, phone actions, and external tools.
    var researchAndTools: Bool
    /// Default OFF: keeps processing on-device when an on-device model is available.
    var localOnly: Bool
    /// Owner decision 4: ON by default for outgoing message text and search queries.
    var redactText: Bool
    /// #483: free reader fallbacks (Kagi/Parallel/Firecrawl/Exa) stay OFF by default in temp chat.
    var readerFallbacks: Bool

    init(
        webSearch: Bool = true,
        pageReading: Bool = false,
        researchAndTools: Bool = false,
        localOnly: Bool = false,
        redactText: Bool = true,
        readerFallbacks: Bool = false
    ) {
        self.webSearch = webSearch
        self.pageReading = pageReading
        self.researchAndTools = researchAndTools
        self.localOnly = localOnly
        self.redactText = redactText
        self.readerFallbacks = readerFallbacks
    }

    static func defaults(webSearch: Bool = true) -> TempPrivacyState {
        TempPrivacyState(
            webSearch: webSearch,
            pageReading: false,
            researchAndTools: false,
            localOnly: false,
            redactText: true,
            readerFallbacks: false
        )
    }

    /// Returns effective flags after honoring local-model availability and local-only clamping.
    func effective(localModelAvailable: Bool) -> TempPrivacyState {
        var out = self
        if !localModelAvailable { out.localOnly = false }
        if out.localOnly {
            out.webSearch = false
            out.pageReading = false
            out.researchAndTools = false
            out.readerFallbacks = false
        }
        return out
    }

    /// Whether third-party reader fallbacks may run for this chat.
    func allowReaderFallbacks(localModelAvailable: Bool) -> Bool {
        let e = effective(localModelAvailable: localModelAvailable)
        return e.pageReading && e.readerFallbacks
    }

    /// Whether outgoing web search may run for this chat.
    func allowWebSearch(localModelAvailable: Bool) -> Bool {
        effective(localModelAvailable: localModelAvailable).webSearch
    }

    /// Whether direct page reading (`web_fetch`) may run for this chat.
    func allowPageReading(localModelAvailable: Bool) -> Bool {
        effective(localModelAvailable: localModelAvailable).pageReading
    }

    /// Whether the approximate phone town line may be added to the message tail.
    func allowTownHint(localModelAvailable: Bool) -> Bool {
        let e = effective(localModelAvailable: localModelAvailable)
        return !e.localOnly && e.researchAndTools
    }

    /// Glance status line shown directly under the temporary chat header.
    func statusLine(searchProviderLabel: String = "", localModelAvailable: Bool = false) -> String {
        let e = effective(localModelAvailable: localModelAvailable)
        let redact = e.redactText ? "Redact on" : "Redact off"
        if e.localOnly {
            return ["No save", "Local only", redact].joined(separator: " · ")
        }
        let web: String
        if e.webSearch {
            let trimmed = searchProviderLabel.trimmingCharacters(in: .whitespacesAndNewlines)
            web = trimmed.isEmpty ? "Web on" : "Web on (\(trimmed))"
        } else {
            web = "Web off"
        }
        var parts = ["No save", web]
        if e.webSearch && !e.readerFallbacks {
            parts.append("Readers off")
        }
        if e.pageReading {
            parts.append("Pages on")
        }
        parts.append(e.researchAndTools ? "Tools on" : "Tools off")
        parts.append(redact)
        return parts.joined(separator: " · ")
    }

    /// Volatile tail note appended to the newest user message in a temporary chat.
    /// Never added to the frozen system prompt (Invariant 1).
    func tailNote(localModelAvailable: Bool) -> String {
        let e = effective(localModelAvailable: localModelAvailable)
        var parts: [String] = []
        if e.localOnly {
            parts.append("Local-only mode is on: do not call web or network tools.")
        } else {
            if !e.webSearch { parts.append("Web search is off for this temporary chat.") }
            if !e.pageReading { parts.append("Page reading is off for this temporary chat.") }
            if !e.researchAndTools { parts.append("Research and external tools are off for this temporary chat.") }
        }
        if e.redactText {
            parts.append("Personal details may be replaced with bracketed placeholders such as [NAME_1]; keep every placeholder unchanged in your reply so this phone can restore it locally.")
        }
        return parts.isEmpty ? "" : "\n\n[Temporary chat: \(parts.joined(separator: " "))]"
    }
}

/// Result returned when applying the one-tap "Use Private mode" preset for new ordinary chats.
/// Existing chats are never altered and past chats are never deleted.
nonisolated struct PrivateModeResult: Equatable, Sendable {
    var applied: Bool
    var privateBrowser: Bool
    var aboutOff: Bool
    var searchFreeFallback: Bool
    var memSyncOff: Bool
    var defaultRedactNewChats: Bool
    var note: String
}

/// Shared copy contracts matching the approved temporary chat privacy design.
nonisolated enum TempPrivacyCopy {
    static let privacyButtonLabel = "Privacy"
    static let privacyButtonAccessibility = "Privacy and limits for this temporary chat"
    static let emptyHeadline = "Nothing is saved here."
    static let emptyDetail = "Ask your question. Your messages stay in memory only and clear when you close this chat."
    static let privateModeNote = "New ordinary chats now use safe defaults. Existing chats stay unchanged."
    static let localOnlyUnavailable = "No on-device chat model is ready on this iPhone."
    static let attachmentRedactOffNote = "Handwriting and images are not scanned automatically. Turn on Redact per file to scan extracted text."
}

/// Pure tool-gating and remote-request rules for temporary chats.
nonisolated enum TempPrivacyRules {
    /// Tools that stay closed in every temporary chat regardless of switches.
    static let alwaysClosedTools: Set<String> = MailTools.names.union([
        NearTool.name,
        "memory_save",
        "memory_search",
        NotForMeTool.name,
        PastChats.name,
        "skill", // SkillTool.name (MainActor-isolated)
        Research.name,
        WatchTool.name,
        MailTools.folder,
        MemTools.search,
        MemTools.save,
        DoctorTool.name,
        ComputerTools.files,
        ComputerTools.job,
        ComputerTools.sort,
        ComputerTools.site,
        ComputerTools.act,
    ])

    /// Tools that stay inside the in-memory temporary chat with no external network or phone mutations.
    static let localChatTools: Set<String> = [
        Cards.name,
        DocWrite.name,
        DocRead.name,
        "bill_read",
        LetterTool.name,
    ]

    /// Filters already-offered tools according to temporary chat privacy switches while keeping order stable.
    @MainActor static func filterTools(
        _ tools: [Tool],
        state: TempPrivacyState,
        localModelAvailable: Bool
    ) -> [Tool] {
        let e = state.effective(localModelAvailable: localModelAvailable)
        return tools.filter { tool in
            let name = tool.name
            if alwaysClosedTools.contains(name) { return false }
            if e.localOnly { return localChatTools.contains(name) }
            if name == "web_search" { return e.webSearch }
            if name == WebPages.name { return e.pageReading }
            if !e.researchAndTools { return localChatTools.contains(name) }
            return true
        }
    }

    /// True when the named tool is allowed by the given temporary chat privacy state.
    static func allowsTool(
        named name: String,
        state: TempPrivacyState,
        localModelAvailable: Bool
    ) -> Bool {
        if alwaysClosedTools.contains(name) { return false }
        let e = state.effective(localModelAvailable: localModelAvailable)
        if e.localOnly { return localChatTools.contains(name) }
        if name == "web_search" { return e.webSearch }
        if name == WebPages.name { return e.pageReading }
        if !e.researchAndTools { return localChatTools.contains(name) }
        return true
    }

    /// Prevents remote calls when local-only mode is active with an on-device model.
    static func permitsRemoteRequest(
        state: TempPrivacyState,
        localModelAvailable: Bool,
        isOnDevice: Bool
    ) -> Bool {
        let e = state.effective(localModelAvailable: localModelAvailable)
        return !e.localOnly || isOnDevice
    }

    /// Safe summary of what goes in a system prompt for a temporary chat.
    /// Never leaks memory, working memory, or skills into a temporary chat.
    static func allowsPersonalContext(temporary: Bool) -> Bool { !temporary }
}
