import Foundation

/// The state card and the report of one part of Caboose, shared by `app_status`, the card in the chat and the shared cases.
nonisolated struct FixOpt: Codable, Equatable, Sendable {
    /// `confirms`: it costs money or downloads, so a tap on its button asks once more.
    var action: String, target: String, label: String, asks: Bool, confirms: Bool
    init(action: String, target: String = "", label: String, asks: Bool = false, confirms: Bool = false) {
        self.action = action; self.target = target; self.label = label; self.asks = asks; self.confirms = confirms
    }
    enum CodingKeys: String, CodingKey { case action, target, label, asks, confirms = "evenInAuto" }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        action = try c.decode(String.self, forKey: .action)
        target = try c.decodeIfPresent(String.self, forKey: .target) ?? ""
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? action
        asks = try c.decodeIfPresent(Bool.self, forKey: .asks) ?? false
        confirms = try c.decodeIfPresent(Bool.self, forKey: .confirms) ?? false
    }
    func confirms(auto: Bool) -> Bool { confirms && !auto }
}

nonisolated struct SelfHelpCard: Codable, Equatable, Sendable {
    var tone: String, head: String, state: String, why: String, jobs: [[String]], buttons: [String]
    init(tone: String, head: String, state: String = "", why: String = "", jobs: [[String]] = [], buttons: [String] = []) {
        self.tone = tone; self.head = head; self.state = state; self.why = why; self.jobs = jobs; self.buttons = buttons
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        tone = try c.decodeIfPresent(String.self, forKey: .tone) ?? "green"
        head = try c.decodeIfPresent(String.self, forKey: .head) ?? ""
        state = try c.decodeIfPresent(String.self, forKey: .state) ?? ""
        why = try c.decodeIfPresent(String.self, forKey: .why) ?? ""
        jobs = try c.decodeIfPresent([[String]].self, forKey: .jobs) ?? []
        buttons = try c.decodeIfPresent([String].self, forKey: .buttons) ?? []
    }
}

nonisolated struct SelfHelpState: Codable, Equatable, Sendable {
    var part: String, title: String, subject: String, status: String, tone: String
    var why: String, rows: [String], lastFault: String, working: String, stateInReport: Bool
    var fixes: [FixOpt], screen: String, screenTitle: String, extraScreen: String, cardState: String, setup: Bool, jobs: [[String]]

    init(part: String, title: String, subject: String = "", status: String = "Working", tone: String = "green", why: String = "",
         rows: [String] = [], lastFault: String = "", working: String = "", stateInReport: Bool = true, fixes: [FixOpt] = [],
         screen: String, screenTitle: String, extraScreen: String = "", cardState: String = "", setup: Bool = false, jobs: [[String]] = []) {
        self.part = part; self.title = title; self.subject = subject; self.status = status; self.tone = tone; self.why = why
        self.rows = rows; self.lastFault = lastFault; self.working = working; self.stateInReport = stateInReport
        self.fixes = fixes; self.screen = screen; self.screenTitle = screenTitle; self.extraScreen = extraScreen
        self.cardState = cardState; self.setup = setup; self.jobs = jobs
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        part = try c.decode(String.self, forKey: .part)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? part
        subject = try c.decodeIfPresent(String.self, forKey: .subject) ?? ""
        status = try c.decodeIfPresent(String.self, forKey: .status) ?? "Working"
        tone = try c.decodeIfPresent(String.self, forKey: .tone) ?? "green"
        why = try c.decodeIfPresent(String.self, forKey: .why) ?? ""
        rows = try c.decodeIfPresent([String].self, forKey: .rows) ?? []
        lastFault = try c.decodeIfPresent(String.self, forKey: .lastFault) ?? ""
        working = try c.decodeIfPresent(String.self, forKey: .working) ?? ""
        stateInReport = try c.decodeIfPresent(Bool.self, forKey: .stateInReport) ?? true
        fixes = try c.decodeIfPresent([FixOpt].self, forKey: .fixes) ?? []
        screen = try c.decodeIfPresent(String.self, forKey: .screen) ?? ""
        screenTitle = try c.decodeIfPresent(String.self, forKey: .screenTitle) ?? title
        extraScreen = try c.decodeIfPresent(String.self, forKey: .extraScreen) ?? ""
        cardState = try c.decodeIfPresent(String.self, forKey: .cardState) ?? ""
        setup = try c.decodeIfPresent(Bool.self, forKey: .setup) ?? false
        jobs = try c.decodeIfPresent([[String]].self, forKey: .jobs) ?? []
    }
}

nonisolated struct SelfHelpCase: Codable, Sendable {
    var name: String, state: SelfHelpState, lines: [String], card: SelfHelpCard
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        state = try c.decode(SelfHelpState.self, forKey: .state)
        lines = try c.decode([String].self, forKey: .lines)
        card = try c.decode(SelfHelpCard.self, forKey: .card)
    }
}

nonisolated struct ForbiddenCase: Codable, Sendable {
    var action: String, target: String, value: String, candidates: [String]
    init(action: String, target: String = "", value: String = "", candidates: [String] = []) {
        self.action = action; self.target = target; self.value = value; self.candidates = candidates
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        action = try c.decode(String.self, forKey: .action)
        target = try c.decodeIfPresent(String.self, forKey: .target) ?? ""
        value = try c.decodeIfPresent(String.self, forKey: .value) ?? ""
        candidates = try c.decodeIfPresent([String].self, forKey: .candidates) ?? []
    }
}

nonisolated struct SelfHelpUndo: Codable, Equatable, Sendable {
    var action: String, target: String, old: String
    /// What it was after the change. Nil on a receipt of an older version.
    var now: String?
    init(action: String, target: String = "", old: String = "", now: String? = nil) { self.action = action; self.target = target; self.old = old; self.now = now }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        action = try c.decode(String.self, forKey: .action)
        target = try c.decodeIfPresent(String.self, forKey: .target) ?? ""
        old = try c.decodeIfPresent(String.self, forKey: .old) ?? ""
        now = try c.decodeIfPresent(String.self, forKey: .now)
    }
    /// Whether what it changed is another one by now: a later change or the person set it. What it was before the change counts as taken back.
    func over(_ at: String, before: String? = nil) -> Bool { now != nil && at != now && at != before ?? old }
}

nonisolated struct UndoCase: Codable, Sendable {
    var name: String, action: String, result: String, canUndo: Bool, receipt: String
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name); action = try c.decode(String.self, forKey: .action)
        result = try c.decode(String.self, forKey: .result); canUndo = try c.decode(Bool.self, forKey: .canUndo)
        receipt = try c.decode(String.self, forKey: .receipt)
    }
}

nonisolated struct TailCase: Codable, Sendable {
    var name: String, before: String, after: String, line: String?
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name); before = try c.decode(String.self, forKey: .before)
        after = try c.decode(String.self, forKey: .after); line = try c.decodeIfPresent(String.self, forKey: .line)
    }
}

nonisolated struct SelfHelpVectors: Codable, Sendable {
    var cases: [SelfHelpCase], forbidden: [ForbiddenCase], undo: [UndoCase], tail: [TailCase]
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        cases = try c.decodeIfPresent([SelfHelpCase].self, forKey: .cases) ?? []
        forbidden = try c.decodeIfPresent([ForbiddenCase].self, forKey: .forbidden) ?? []
        undo = try c.decodeIfPresent([UndoCase].self, forKey: .undo) ?? []
        tail = try c.decodeIfPresent([TailCase].self, forKey: .tail) ?? []
    }
}

nonisolated struct SelfHelpResult: Sendable {
    var text: String, undo: String?
    init(text: String, undo: String? = nil) { self.text = text; self.undo = undo }
}

nonisolated enum SelfHelp {
    static let statusName = "app_status"
    static let changeName = "app_change"
    static let kind = "selfhelp"

    static let parts = ["server", "models", "search", "services", "mail", "memory", "runs", "phone", "tools"]
    static let fixActions = ["check_server", "check_service", "check_mail", "check_search", "use_builtin_search", "set_model", "switch_service", "switch_mail", "allow_again", "turn_run_on", "run_now", "download_ear"]
    static let readFixes: Set<String> = ["check_server", "check_service", "check_mail"]
    static let forbidden: Set<String> = ["set_key", "paste_key", "type_key", "change_key", "sign_in", "sign_out", "remove", "remove_server", "remove_service", "remove_mail", "remove_run", "set_auto_mode", "auto_mode", "set_always", "always", "allow_permission", "permission", "set_instructions", "instructions", "use_model"]

    static let statusDescription = "Read the state of one part of Caboose from the phone: server, models, search, services, mail, memory, runs, phone or tools. The report holds the same facts as that screen, its last fault and the fixes the app offers. Answer only from the report. Name only the fixes and screens that it lists. Never ask for a key, a token, a password or a client id in the chat: say to paste it on the screen the report names. Never guess a cause that the report does not give. A scheduled run may read this. It never changes anything."
    static let changeDescription = "Make one fix that the last app_status report offered, by its action and target. Only these actions are allowed: check_server, check_service, check_mail, check_search, use_builtin_search, set_model, switch_service, switch_mail, allow_again, turn_run_on, run_now, download_ear. A check only reads unless the search service bills each search; that asks first. Use a model for a job only when the person named it or exactly one model fits by its list, and then it asks first. Never ask to type or paste a key, password or client id; never sign in or out; never remove a server, service, mailbox or run; never turn auto mode on or set a tool to always; never allow a system permission; never change the person's instructions. Those are refused even in auto mode. For those things, open the screen the report names instead."

    static let statusSchema: JSON = .obj(
        ("type", .string("object")),
        ("properties", .obj(("part", .obj(("type", .string("string")), ("enum", .array(parts.map { .string($0) })), ("description", .string("The one part to read: \(parts.joined(separator: ", "))")))))),
        ("required", .array([.string("part")])))
    static let changeSchema: JSON = .obj(
        ("type", .string("object")),
        ("properties", .obj(
            ("action", .obj(("type", .string("string")), ("enum", .array(fixActions.map { .string($0) })), ("description", .string("The fix action that the report offered")))),
            ("target", .obj(("type", .string("string")), ("description", .string("The id, name or group from the report, such as a server or run id or a job:model")))),
            ("value", .obj(("type", .string("string")), ("description", .string("The value the fix takes, if any, such as the model for set_model")))))),
        ("required", .array([.string("action")])))

    private static func lowerFirst(_ s: String) -> String { s.prefix(1).lowercased() + s.dropFirst() }
    static func fixLine(_ f: FixOpt) -> String { f.action + (f.target.isEmpty ? "" : ":\(f.target)") + " (" + (f.asks ? "asks first" : "no ask") + ")" }

    static func lines(_ s: SelfHelpState) -> [String] {
        var out = ["Part: \(s.part)"]
        out += s.rows
        if s.stateInReport { out.append("State: \(lowerFirst(s.status)).") }
        if !s.lastFault.isEmpty { out.append("Last fault: \(s.lastFault)") }
        out.append(s.fixes.isEmpty ? "Fixes: none." : "Fixes: " + s.fixes.map(fixLine).joined(separator: ", ") + ".")
        out.append("Screens: \(s.screen)." + (s.extraScreen.isEmpty ? "" : " \(s.extraScreen)"))
        return out
    }

    static func card(_ s: SelfHelpState) -> SelfHelpCard {
        let stateLine = !s.cardState.isEmpty ? s.cardState : (!s.jobs.isEmpty ? "" : "\(s.subject) · \(s.status)")
        let open = s.setup && s.fixes.isEmpty ? "Set up \(s.subject)" : "Open \(s.screenTitle)"
        var buttons: [String] = []
        if let f = s.fixes.first { buttons.append(f.label) }
        buttons.append(open)
        return SelfHelpCard(tone: s.tone, head: s.title, state: stateLine, why: s.why, jobs: s.jobs, buttons: Array(buttons.prefix(2)))
    }

    static func encodeState(_ s: SelfHelpState) -> String { String(decoding: (try? JSONEncoder().encode(s)) ?? Data(), as: UTF8.self) }
    static func readState(_ raw: String) -> SelfHelpState? { raw.data(using: .utf8).flatMap { try? JSONDecoder().decode(SelfHelpState.self, from: $0) } }
    static func readCard(_ raw: String) -> SelfHelpCard? { raw.data(using: .utf8).flatMap { try? JSONDecoder().decode(SelfHelpCard.self, from: $0) } }
    static func encodeUndo(_ u: SelfHelpUndo) -> String { String(decoding: (try? JSONEncoder().encode(u)) ?? Data(), as: UTF8.self) }
    static func readUndo(_ raw: String) -> SelfHelpUndo? { raw.isEmpty ? nil : raw.data(using: .utf8).flatMap { try? JSONDecoder().decode(SelfHelpUndo.self, from: $0) } }

    static func parts(forScreen screen: String) -> [String] {
        if screen.hasPrefix("server:") { return ["server"] }
        if screen == "models" { return ["models"] }
        if screen == "search" { return ["search"] }
        if screen.hasPrefix("services") { return ["services"] }
        if screen.hasPrefix("mail:") { return ["mail"] }
        if screen == "memory" { return ["memory"] }
        if screen.hasPrefix("run:") || screen == "timetable" { return ["runs"] }
        if screen == "phone" { return ["phone"] }
        if screen == "tools" { return ["tools"] }
        return Self.parts
    }

    static func receipt(_ result: String) -> String {
        let t = result.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: \.isWhitespace).joined(separator: " ")
        if t.isEmpty { return "Setting changed." }
        return t.last.map { ".!?".contains($0) } == true ? t : t + "."
    }

    static func canUndo(_ action: String, _ result: String) -> Bool {
        if result.hasPrefix("Error:") || result.hasPrefix("Still not working") { return false }
        switch action {
        case "use_builtin_search": return result != "The built-in search was already in use."
        case "set_model", "switch_service", "switch_mail", "allow_again": return true
        case "turn_run_on": return result != "It is already on."
        default: return false
        }
    }

    static func changeSummary(_ part: String, _ s: SelfHelpState) -> String {
        func clean(_ t: String) -> String { t.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: \.isWhitespace).joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: ".")) }
        switch part {
        case "search":
            let how = s.tone == "green" && s.why.hasPrefix("Last search") ? "it answers" : s.tone == "green" ? "it is ready" : s.status.lowercased()
            return "web search is \(clean(s.subject)), \(how)"
        case "server": return "the server is \(clean(s.subject)), " + (s.tone == "green" ? "it answers" : s.status.lowercased())
        case "models": return "models are \(s.status.lowercased())"
        case "services": return s.tone == "green" ? "services are ready" : "services: \(clean(s.subject)) is \(s.status.lowercased())"
        case "mail": return s.tone == "green" ? "mail is working" : "mail: \(clean(s.subject)) is \(s.status.lowercased())"
        case "memory": return "memory is \(clean(s.subject))"
        case "runs": return "runs: \(clean(s.subject)) is \(s.status.lowercased())"
        case "phone": return "phone permissions are \(s.status.lowercased())"
        case "tools": return s.tone == "green" ? "tools are ready" : "tools: \(clean(s.why))"
        default: return "\(s.title.lowercased()) is \(s.status.lowercased())"
        }
    }

    static func changedTail(before: [String: SelfHelpState], after: [String: SelfHelpState]) -> String? {
        let known = parts.filter { before[$0] != nil && after[$0] != nil && lines(before[$0]!) != lines(after[$0]!) }
        let others = Set(before.keys).union(after.keys).subtracting(parts).sorted()
        let changed = known + others
        let words = changed.compactMap { p in after[p].map { changeSummary(p, $0) } }
        return words.isEmpty ? nil : "Changed in Settings since your last answer: \(words.joined(separator: "; "))."
    }

    struct Gate: Equatable, Sendable { var refused: String?, asks = false }

    static func gate(_ action: String, target: String = "", value: String = "", billedSearch: Bool = false, candidates: [String] = [], personText: String = "") -> Gate {
        if forbidden.contains(action) { return Gate(refused: refusal(action)) }
        if !fixActions.contains(action) { return Gate(refused: "There is no such fix: \(action.prefix(40)). Only the fixes the report lists can be made.") }
        switch action {
        case "check_server", "check_service", "check_mail": return Gate()
        case "check_search": return Gate(asks: billedSearch)
        case "set_model":
            if !modelAllowed(value, candidates: candidates, personText: personText) { return Gate(refused: "Pick a model the person named, or when only one fits by its list. Never by name or size.") }
            return Gate(asks: true)
        case "allow_again": return Gate(asks: true)
        case "use_builtin_search", "switch_service", "switch_mail", "turn_run_on", "run_now", "download_ear": return Gate(asks: true)
        default: return Gate()
        }
    }

    static func refusal(_ action: String) -> String {
        switch action {
        case "set_key", "paste_key", "type_key", "change_key": "A key is entered only on the screen that seals it, never in the chat or by the model."
        case "sign_in", "sign_out": "Only the person signs in or out, on the screen and in the browser."
        case "remove", "remove_server", "remove_service", "remove_mail", "remove_run": "The model never removes a server, a service, a mailbox or a run."
        case "set_auto_mode", "auto_mode", "set_always", "always": "Auto mode and Always are the person's own levers, never the model's."
        case "allow_permission", "permission": "Only the phone can allow a system permission. Open the phone settings instead."
        case "set_instructions", "instructions": "The person's instructions are their own words and are never changed by the model."
        case "use_model": "The model never picks a model by name, size or price for a job."
        default: "That change is not one the model may make."
        }
    }

    static func modelAllowed(_ model: String, candidates: [String], personText: String) -> Bool {
        let m = model.trimmingCharacters(in: .whitespacesAndNewlines)
        if m.isEmpty { return false }
        if candidates.map({ $0.trimmingCharacters(in: .whitespacesAndNewlines) }).filter({ !$0.isEmpty }) == [m] { return true }
        guard m.count >= 2 else { return false }
        let escaped = NSRegularExpression.escapedPattern(for: m)
        return personText.range(of: "(?<![A-Za-z0-9])\(escaped)(?![A-Za-z0-9])", options: .regularExpression) != nil
    }

    static func allowAgainTarget(_ level: String) -> String? { level == "off" ? "ask" : nil }

    static func actionLine(_ a: Arguments) -> String {
        let action = a.text("action"), target = a.text("target")
        return "App change: \(action)" + (target.isEmpty ? "" : " " + target)
    }
}
