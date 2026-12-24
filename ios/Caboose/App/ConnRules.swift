import Foundation

nonisolated enum ConnState: String, Equatable, Sendable {
    case on = "on"
    case off = "off"
    case needsYou = "needs_you"
    case notWorking = "not_working"
    case setUp = "set_up"

    var tag: String {
        switch self {
        case .on: "On"
        case .off: "Off"
        case .needsYou: "Needs you"
        case .notWorking: "Not working"
        case .setUp: "Set up"
        }
    }
}

nonisolated enum ConnGroup: String, Equatable, CaseIterable, Sendable {
    case server = "server"
    case webSearch = "web_search"
    case memory = "memory"
    case mail = "mail"
    case otherServices = "other_services"
    case thisPhone = "this_phone"

    var title: String {
        switch self {
        case .server: "Server"
        case .webSearch: "Web search"
        case .memory: "Memory"
        case .mail: "Mail"
        case .otherServices: "Other services"
        case .thisPhone: "This phone"
        }
    }
}

nonisolated enum SearchStatusKind: Equatable, Sendable {
    case ok, checking, keyRefused, failed
}

nonisolated enum ConnMailInputState: Equatable, Sendable {
    case connected, disabled, checking, needsSignIn, offline, slow
    case failed(MailFault.Kind)
}

nonisolated enum ConnServiceInputState: Equatable, Sendable {
    case added, discovering, needsSignIn, connected, degraded, failed, disabled
}

nonisolated struct ConnRow: Identifiable, Equatable, Sendable {
    let id: String
    let group: ConnGroup
    let name: String
    let line: String
    let state: ConnState
    let tag: String
    let action: String?
    let checking: Bool
    let monoName: Bool

    init(
        id: String,
        group: ConnGroup,
        name: String,
        line: String,
        state: ConnState,
        tag: String? = nil,
        action: String? = nil,
        checking: Bool = false,
        monoName: Bool = false
    ) {
        self.id = id
        self.group = group
        self.name = name
        self.line = line
        self.state = state
        self.tag = tag ?? state.tag
        self.action = action
        self.checking = checking
        self.monoName = monoName
    }
}

/// Pure state, ordering, heading and offer rules for Connections across Android and iPhone.
/// Tested against `connections.json`.
nonisolated enum ConnRules {
    private static let clockFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm"
        return f
    }()

    static func formatTime(_ date: Date?) -> String {
        guard let date else { return "" }
        return clockFormatter.string(from: date)
    }

    static func offlineLine(_ base: String, checkedAtText: String) -> String {
        let t = checkedAtText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return base }
        if base.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return "Not checked since \(t)."
        }
        return base.hasSuffix(".") ? "\(base) Not checked since \(t)." : "\(base). Not checked since \(t)."
    }

    static func visibleGroups(platform: String = "ios", listLoaded: Bool, canUseTools: Bool) -> [ConnGroup] {
        let base: [ConnGroup] = platform == "ios"
            ? [.webSearch, .memory, .mail, .otherServices, .thisPhone]
            : [.server, .webSearch, .memory, .mail, .otherServices, .thisPhone]
        if !listLoaded || canUseTools { return base }
        return base.filter { $0 != .webSearch && $0 != .mail }
    }

    static func servicesDisabledNote(listLoaded: Bool, canUseTools: Bool) -> String? {
        listLoaded && !canUseTools ? "Your server's models cannot use tools, so services are not used." : nil
    }

    static func needsYouCount(_ rows: [ConnRow]) -> Int {
        rows.count { $0.state == .needsYou }
    }

    static func heading(needsYou: Int) -> String {
        if needsYou <= 0 { return "Connections" }
        if needsYou == 1 { return "Connections · 1 needs you" }
        return "Connections · \(needsYou) need you"
    }

    static func serverRow(
        id: String,
        name: String,
        link: AppModel.Link,
        lastLink: AppModel.Link? = nil,
        modelCount: Int = 0,
        hasList: Bool = true,
        needsKey: BooleanLiteralType = false,
        oauth: Bool = false,
        network: Bool = true,
        checkedAtText: String = ""
    ) -> ConnRow {
        let checking = link == .checking
        let offline = !network && (link == .down || link == .checking)
        let last = lastLink ?? link
        let eff: AppModel.Link = if link == .refused {
            .refused
        } else if checking || offline {
            (last == .checking || (last == .down && offline)) ? .ok : last
        } else {
            link
        }
        if needsKey || eff == .refused {
            let line = oauth ? "Sign-in expired. Sign in again." : (needsKey ? "Needs its key." : "The server refused the key.")
            return ConnRow(
                id: id,
                group: .server,
                name: name,
                line: line,
                state: .needsYou,
                action: oauth ? "Sign in again" : "Fix the key",
                checking: checking
            )
        }
        if eff == .down {
            return ConnRow(
                id: id,
                group: .server,
                name: name,
                line: "Cannot reach the server.",
                state: .notWorking,
                checking: checking
            )
        }
        let base: String = if eff == .unknown {
            "Not checked"
        } else if !hasList {
            "Connected, no model list"
        } else if modelCount == 1 {
            "1 model"
        } else {
            "\(modelCount) models"
        }
        return ConnRow(
            id: id,
            group: .server,
            name: name,
            line: offline ? offlineLine(base, checkedAtText: checkedAtText) : base,
            state: .on,
            checking: checking
        )
    }

    static func searchRow(
        kind: SearchKind,
        hasKey: Bool,
        shut: Bool = false,
        status: SearchStatusKind,
        lastStatus: SearchStatusKind? = nil,
        network: Bool = true,
        checkedAtText: String = ""
    ) -> ConnRow {
        if kind == .builtIn {
            return ConnRow(
                id: "web_search",
                group: .webSearch,
                name: kind.label,
                line: "No account needed",
                state: .on
            )
        }
        if shut {
            return ConnRow(id: "web_search", group: .webSearch, name: kind.label, line: KeyShut.words("key"), state: .notWorking)
        }
        if kind.needsKey && !hasKey {
            return ConnRow(
                id: "web_search",
                group: .webSearch,
                name: kind.label,
                line: "\(kind.label) needs a key.",
                state: .needsYou,
                action: "Fix the key"
            )
        }
        let checking = status == .checking
        let offline = !network && (status == .failed || status == .checking)
        let last = lastStatus ?? status
        let eff: SearchStatusKind = if checking || offline {
            (last == .checking || (last == .failed && offline)) ? .ok : last
        } else {
            status
        }
        switch eff {
        case .keyRefused:
            return ConnRow(
                id: "web_search",
                group: .webSearch,
                name: kind.label,
                line: "\(kind.label) refused the key.",
                state: .needsYou,
                action: "Fix the key",
                checking: checking
            )
        case .failed:
            return ConnRow(
                id: "web_search",
                group: .webSearch,
                name: kind.label,
                line: "\(kind.label) does not answer. Built in answers until it works.",
                state: .notWorking,
                checking: checking
            )
        case .ok, .checking:
            let base = "Every web search, in chats, runs and research"
            return ConnRow(
                id: "web_search",
                group: .webSearch,
                name: kind.label,
                line: offline ? offlineLine(base, checkedAtText: checkedAtText) : base,
                state: .on,
                checking: checking
            )
        }
    }

    static func memoryRow(
        hasUrl: Bool,
        memOn: Bool,
        shut: Bool = false,
        status: Mem.Status,
        lastStatus: Mem.Status? = nil,
        spaceName: String = "",
        network: Bool = true,
        checkedAtText: String = "",
        why: String = ""
    ) -> ConnRow {
        if !hasUrl {
            return ConnRow(
                id: "memory",
                group: .memory,
                name: "On this phone",
                line: "Use the memory you keep in Nowledge Mem",
                state: .setUp,
                action: "Use Nowledge Mem"
            )
        }
        if !memOn {
            return ConnRow(
                id: "memory",
                group: .memory,
                name: "Nowledge Mem",
                line: "Off. Chats use this phone's memory.",
                state: .off
            )
        }
        if shut {
            return ConnRow(id: "memory", group: .memory, name: "Nowledge Mem", line: KeyShut.words("key"), state: .notWorking)
        }
        let checking = status == .checking
        let offline = !network && (status == .unreachable || status == .checking)
        let last = lastStatus ?? status
        let eff: Mem.Status = if checking || offline {
            (last == .checking || (last == .unreachable && offline)) ? .connected : last
        } else {
            status
        }
        switch eff {
        case .refused:
            return ConnRow(
                id: "memory",
                group: .memory,
                name: "Nowledge Mem",
                line: "Mem refused the key. Chats use this phone's memory.",
                state: .needsYou,
                action: "Fix the key",
                checking: checking
            )
        case .unreachable:
            return ConnRow(
                id: "memory",
                group: .memory,
                name: "Nowledge Mem",
                line: (why.isEmpty ? "Cannot reach Mem." : why) + " Using this phone's memory.",
                state: .notWorking,
                checking: checking
            )
        case .connected, .unknown, .checking:
            let trimmed = spaceName.trimmingCharacters(in: .whitespacesAndNewlines)
            let base = trimmed.isEmpty ? "Chats use your Mem" : "Chats use your Mem, space \(trimmed)"
            return ConnRow(
                id: "memory",
                group: .memory,
                name: "Nowledge Mem",
                line: offline ? offlineLine(base, checkedAtText: checkedAtText) : base,
                state: .on,
                checking: checking
            )
        }
    }

    static func mailEmptyRow() -> ConnRow {
        ConnRow(
            id: "mail_empty",
            group: .mail,
            name: "Mail",
            line: "Codes, reminders and alerts from your mail",
            state: .setUp,
            action: "Add mail"
        )
    }

    /// `asks`: a calendar of the mailbox waits for the person's answer, see `CalendarAsk`.
    static func mailRow(
        id: String,
        address: String,
        state: ConnMailInputState,
        lastState: ConnMailInputState = .connected,
        detail: String = "",
        network: Bool = true,
        checkedAtText: String = "",
        asks: Bool = false
    ) -> ConnRow {
        let checking = state == .checking
        let isFailedOrOffline: (ConnMailInputState) -> Bool = { st in
            switch st {
            case .offline, .failed: true
            default: false
            }
        }
        let offline = !network && (isFailedOrOffline(state) || state == .checking)
        let eff: ConnMailInputState = if checking || offline {
            (lastState == .checking || (isFailedOrOffline(lastState) && offline)) ? .connected : lastState
        } else {
            state
        }
        let refusedFaults: Set<MailFault.Kind> = [.passwordRefused, .needsAppPassword, .appPasswordsOff]
        switch eff {
        case .disabled where !asks:
            return ConnRow(
                id: id,
                group: .mail,
                name: address,
                line: "Off.",
                state: .off,
                monoName: true
            )
        case .needsSignIn:
            return ConnRow(
                id: id,
                group: .mail,
                name: address,
                line: "Sign-in expired. Sign in again.",
                state: .needsYou,
                action: "Sign in again",
                checking: checking,
                monoName: true
            )
        case .failed(let fault) where refusedFaults.contains(fault):
            return ConnRow(
                id: id,
                group: .mail,
                name: address,
                line: detail.isEmpty ? "The password was refused." : detail,
                state: .needsYou,
                action: "Sign in again",
                checking: checking,
                monoName: true
            )
        case .offline, .slow, .failed:
            return ConnRow(
                id: id,
                group: .mail,
                name: address,
                line: detail.isEmpty ? "Cannot reach mail." : detail,
                state: .notWorking,
                checking: checking,
                monoName: true
            )
        case .connected, .checking, .disabled:
            let base = asks ? "A calendar needs your answer." : detail.isEmpty ? "Connected" : detail
            return ConnRow(
                id: id,
                group: .mail,
                name: address,
                line: offline ? offlineLine(base, checkedAtText: checkedAtText) : base,
                state: asks ? .needsYou : .on,
                checking: checking,
                monoName: true
            )
        }
    }

    static func serviceRow(
        id: String,
        name: String,
        state: ConnServiceInputState,
        lastState: ConnServiceInputState? = nil,
        detail: String = "",
        toolCount: Int? = nil,
        network: Bool = true,
        checkedAtText: String = ""
    ) -> ConnRow {
        let checking = state == .discovering
        let offline = !network && (state == .failed || state == .discovering)
        let last = lastState ?? state
        let eff: ConnServiceInputState = if checking || offline {
            (last == .discovering || (last == .failed && offline)) ? .connected : last
        } else {
            state
        }
        switch eff {
        case .disabled:
            return ConnRow(
                id: id,
                group: .otherServices,
                name: name,
                line: "Off. Tools are not offered.",
                state: .off
            )
        case .needsSignIn:
            let expired = detail.lowercased().contains("expired")
            let line: String = if expired {
                "Sign-in expired. Sign in again."
            } else if detail.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || detail == "Sign in" {
                "Sign in to use this service"
            } else {
                detail
            }
            return ConnRow(
                id: id,
                group: .otherServices,
                name: name,
                line: line,
                state: .needsYou,
                action: expired ? "Sign in again" : "Sign in",
                checking: checking
            )
        case .failed:
            let reason = detail.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "No reason given." : detail
            return ConnRow(
                id: id,
                group: .otherServices,
                name: name,
                line: "Cannot connect. \(reason)",
                state: .notWorking,
                checking: checking
            )
        case .degraded:
            return ConnRow(
                id: id,
                group: .otherServices,
                name: name,
                line: detail.isEmpty ? "Reachable, slow or some tools failed" : detail,
                state: .on,
                checking: checking
            )
        case .connected, .added, .discovering:
            let base: String = switch toolCount {
            case nil: "Connected"
            case 1: "1 tool"
            case let n?: "\(n) tools"
            }
            return ConnRow(
                id: id,
                group: .otherServices,
                name: name,
                line: offline ? offlineLine(base, checkedAtText: checkedAtText) : base,
                state: .on,
                checking: checking
            )
        }
    }

    static func phonePermissionRow(
        id: String,
        name: String,
        granted: Bool,
        askedBefore: Bool,
        canAskAgain: Bool,
        switchOff: Bool = false,
        allowedLine: String,
        notAskedLine: String,
        refusedLine: String
    ) -> ConnRow {
        if granted && !switchOff {
            return ConnRow(
                id: id,
                group: .thisPhone,
                name: name,
                line: allowedLine,
                state: .on
            )
        }
        if switchOff || (!granted && askedBefore && !canAskAgain) {
            return ConnRow(
                id: id,
                group: .thisPhone,
                name: name,
                line: refusedLine,
                state: .needsYou
            )
        }
        return ConnRow(
            id: id,
            group: .thisPhone,
            name: name,
            line: notAskedLine,
            state: .setUp,
            tag: "Not asked"
        )
    }
}

nonisolated enum OfferKind: String, Equatable, Hashable, Sendable {
    case search = "search"
    case mail = "mail"

    var suggestionKind: SuggestionKind {
        switch self {
        case .search: .search
        case .mail: .mail
        }
    }
}

nonisolated struct ChatOffer: Equatable, Sendable {
    let kind: OfferKind
    let line: String
    let button: String
    let declineButton: String

    init(kind: OfferKind, line: String, button: String, declineButton: String = "No thanks") {
        self.kind = kind
        self.line = line
        self.button = button
        self.declineButton = declineButton
    }
}

nonisolated enum ConnOffers {
    static func copy(_ kind: OfferKind) -> ChatOffer {
        switch kind {
        case .search:
            ChatOffer(
                kind: .search,
                line: "The free search was turned away, so only Wikipedia was searched.",
                button: "Set up a search service"
            )
        case .mail:
            ChatOffer(
                kind: .mail,
                line: "Caboose can look in your mail once a mailbox is added.",
                button: "Add mail"
            )
        }
    }

    static func eligible(
        kind: OfferKind,
        ledger: SuggestionLedger,
        context: SuggestionContext,
        nowMs: Int64 = Int64(Date.now.timeIntervalSince1970 * 1_000),
        timeZone: TimeZone = .current
    ) -> ChatOffer? {
        let decision = SuggestionRules.evaluate(
            ledger: ledger,
            kind: kind.suggestionKind,
            context: context,
            nowMs: nowMs,
            timeZone: timeZone
        )
        return decision.shown ? copy(kind) : nil
    }

    static func searchTriggered(_ steps: [Step]) -> Bool {
        steps.contains {
            $0.state == .done
                && ($0.tool == "web_search" || $0.tool == "web.search")
                && $0.result.contains(Web.refusedNote)
        }
    }

    static func searchFactLine(_ steps: [Step], offerShown: Bool) -> String? {
        !offerShown && searchTriggered(steps) ? copy(.search).line : nil
    }
}
