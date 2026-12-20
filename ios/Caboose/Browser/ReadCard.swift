import SwiftUI
import UIKit

/// What a page that was only read showed, kept for the read card in chat and for the saved step.
nonisolated struct ReadPageCard: Codable, Equatable, Sendable {
    var url: String
    var host: String
    var title: String = ""
    var words: Int = 0
    var excerpt: String = ""
    var readBy: String = ""
    var failed: Bool = false
    var reason: String = ""
    var privateTask: Bool = false

    private static let excerptChars = 220
    private static let excerptLines = 3
    private static let imgLine = Pattern(#"!\[([^\]]*)\]\([^\s)]+\)"#)
    private static let mdLink = Pattern(#"\[([^\]]+)\]\([^\s)]+\)"#)
    private static let spaces = Pattern(#"\s+"#)

    /// Host only: never path, query string, fragment or credentials.
    static func hostOf(_ raw: String) -> String {
        (try? BrowserUrl.check(raw))?.host?.lowercased() ?? ""
    }

    static func wordCount(_ text: String) -> Int {
        let withoutImages = imgLine.replacing(text) { _ in " " }
        let withoutLinks = mdLink.replacing(withoutImages) { m in m.groups[1] }
        return withoutLinks.split(whereSeparator: \.isWhitespace).count { word in
            word.contains { $0.isLetter || $0.isNumber }
        }
    }

    /// Up to three cleaned prose lines from `text`, without markdown markup or control characters.
    static func excerptOf(_ text: String) -> String {
        let cleaned = PageText.clean(text)
        let withAlt = imgLine.replacing(cleaned) { m in m.groups[1] }
        let withLinks = mdLink.replacing(withAlt) { m in m.groups[1] }
        var lines: [String] = []
        for raw in withLinks.split(separator: "\n", omittingEmptySubsequences: false) {
            var line = String(raw).trimmingCharacters(in: .whitespaces)
            line = String(line.drop(while: { $0 == "#" })).trimmingCharacters(in: .whitespaces)
            if line.contains(where: { $0.isLetter || $0.isNumber }) {
                lines.append(line)
                if lines.count == excerptLines { break }
            }
        }
        if lines.isEmpty { return "" }
        let joined = lines.joined(separator: "\n")
        return joined.count <= excerptChars ? joined : String(joined.prefix(excerptChars)).trimmingCharacters(in: .whitespaces) + "..."
    }

    static func failureLine(_ status: Int, detail: String = "") -> String {
        if status == 401 || status == 403 { return "Could not read this page. It needs a sign-in." }
        if status == 404 || status == 410 { return "Could not read this page. The address was not found." }
        if status == 429 || status == 503 { return "Could not read this page. The site turned the phone away." }
        let lower = detail.lowercased()
        if lower.contains("sign in") || lower.contains("sign-in") { return "Could not read this page. It needs a sign-in." }
        return "Could not read this page."
    }

    static func done(_ page: Web.Page, readBy: String = "", privateTask: Bool = false) -> ReadPageCard {
        let title = spaces.replacing(PageText.clean(page.title), with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        return ReadPageCard(
            url: page.url,
            host: hostOf(page.url),
            title: String(title.prefix(120)),
            words: wordCount(page.text),
            excerpt: excerptOf(page.text),
            readBy: readBy.trimmingCharacters(in: .whitespacesAndNewlines),
            failed: false,
            privateTask: privateTask
        )
    }

    static func failed(_ rawUrl: String, status: Int = 0, detail: String = "", privateTask: Bool = false) -> ReadPageCard {
        let checked = (try? BrowserUrl.check(rawUrl))?.absoluteString ?? rawUrl.trimmingCharacters(in: .whitespaces)
        return ReadPageCard(
            url: checked,
            host: hostOf(checked),
            failed: true,
            reason: failureLine(status, detail: detail),
            privateTask: privateTask
        )
    }

    private static func name(_ raw: String) -> String {
        switch raw {
        case "browser.open": return "browser_open"
        case "web.fetch": return "web_fetch"
        default: return raw
        }
    }

    private static func parseArgs(_ step: Step) -> (url: String, privateTask: Bool)? {
        guard let args = JSON.parse(step.arguments), args.fields != nil else { return nil }
        let raw = args["url"]?.text ?? ""
        guard let url = (try? BrowserUrl.check(raw))?.absoluteString else { return nil }
        return (url, args["private"]?.flag == true)
    }

    private static func legacy(_ step: Step) -> ReadPageCard? {
        guard let parsed = parseArgs(step) else { return nil }
        let body = step.result.hasPrefix(QuietRead.READ) ? String(step.result.dropFirst(QuietRead.READ.count)).trimmingCharacters(in: .whitespaces) : step.result
        return ReadPageCard(
            url: parsed.url,
            host: hostOf(parsed.url),
            words: wordCount(body),
            excerpt: excerptOf(body),
            readBy: step.readNote ?? "",
            failed: false,
            privateTask: parsed.privateTask
        )
    }

    private static func isReadTool(_ raw: String) -> Bool {
        let n = name(raw)
        return n == "browser_open" || n == "web_fetch"
    }

    private static func isSearchTool(_ raw: String) -> Bool {
        raw == "web.search" || raw == "web_search"
    }

    private static func hasRecovery(_ steps: [Step]) -> Bool {
        steps.contains { s in
            guard s.state == .done else { return false }
            if isReadTool(s.tool) && s.readPage?.failed != true { return true }
            return isSearchTool(s.tool) && s.searchProblem == nil && !(s.sources ?? []).isEmpty
        }
    }

    /// Failed card metadata for a page-read step, or nil when the step did not fail reading a valid address.
    static func failedCard(_ step: Step) -> ReadPageCard? {
        guard isReadTool(step.tool) else { return nil }
        let card: ReadPageCard?
        if let rp = step.readPage, rp.failed {
            card = rp
        } else if step.state == .failed {
            card = parseArgs(step).map { ReadPageCard.failed($0.url, detail: step.result, privateTask: $0.privateTask) }
        } else {
            card = nil
        }
        return card.flatMap { $0.host.isEmpty ? nil : $0 }
    }

    /// Cards to show under an answer or live turn; empty when the full browser took over.
    static func fromSteps(_ steps: [Step], browserActive: Bool = false, hasAnswer: Bool = false, finished: Bool = true) -> [ReadCardItem] {
        let usedBrowser = steps.contains { s in
            guard s.state == .done else { return false }
            let n = name(s.tool)
            if n == "browser_read" || n == "browser_click" || n == "browser_type" { return true }
            return n == "browser_open" && s.readPage == nil && !s.result.hasPrefix(QuietRead.READ)
        }
        if usedBrowser { return [] }
        var byUrl: [String: ReadCardItem] = [:]
        var order: [String] = []
        func put(_ key: String, _ item: ReadCardItem) {
            order.removeAll { $0 == key }
            order.append(key)
            byUrl[key] = item
        }
        for step in steps {
            let tool = name(step.tool)
            guard tool == "browser_open" || tool == "web_fetch" else { continue }
            switch step.state {
            case .running, .waiting:
                guard tool == "browser_open", !browserActive, let parsed = parseArgs(step) else { continue }
                let host = hostOf(parsed.url)
                guard !host.isEmpty else { continue }
                put(parsed.url, .reading(url: parsed.url, host: host, privateTask: parsed.privateTask))
            case .done:
                let card = step.readPage ?? (tool == "browser_open" && step.result.hasPrefix(QuietRead.READ) ? legacy(step) : nil)
                if let card, !card.host.isEmpty { put(card.url, .ready(card)) }
            case .failed:
                if let card = failedCard(step) { put(card.url, .ready(card)) }
            case .skipped:
                break
            }
        }
        let quietFailures = !finished || (hasAnswer && hasRecovery(steps))
        return order.compactMap { byUrl[$0] }
            .filter { item in
                guard quietFailures, case .ready(let card) = item else { return true }
                return !card.failed
            }
            .prefix(3)
            .map { $0 }
    }

    static func shownUrls(_ steps: [Step], browserActive: Bool = false, hasAnswer: Bool = false, finished: Bool = true) -> Set<String> {
        Set(fromSteps(steps, browserActive: browserActive, hasAnswer: hasAnswer, finished: finished).compactMap { item in
            if case .ready(let card) = item { return card.url }
            return nil
        })
    }
}

nonisolated enum ReadCardItem: Equatable, Sendable {
    case reading(url: String, host: String, privateTask: Bool)
    case ready(ReadPageCard)

    var url: String {
        switch self {
        case .reading(let url, _, _): return url
        case .ready(let card): return card.url
        }
    }
    var host: String {
        switch self {
        case .reading(_, let host, _): return host
        case .ready(let card): return card.host
        }
    }
    var privateTask: Bool {
        switch self {
        case .reading(_, _, let privateTask): return privateTask
        case .ready(let card): return card.privateTask
        }
    }
}

/// Button decisions for the read card, kept apart from the view for tests.
nonisolated enum ReadCardActions {
    enum OpenDecision { case direct, confirm, invalid }

    static func openDecision(_ raw: String) -> OpenDecision {
        guard (try? BrowserUrl.check(raw)) != nil, let c = URLComponents(string: raw.trimmingCharacters(in: .whitespaces)) else { return .invalid }
        let host = c.host?.lowercased() ?? ""
        let lower = raw.lowercased()
        let puny = host.split(separator: ".").contains { $0.hasPrefix("xn--") } || lower.contains("://xn--") || lower.contains(".xn--")
        return plainShown(raw) && c.scheme?.lowercased() == "https" && c.user == nil && c.password == nil && !puny ? .direct : .confirm
    }

    static func copyUrl(_ card: ReadPageCard) -> String? {
        (try? BrowserUrl.check(card.url))?.absoluteString
    }

    private static func plainShown(_ raw: String) -> Bool {
        var s = raw.range(of: "://").map { String(raw[$0.upperBound...]) } ?? raw
        if s.hasPrefix("www.") { s.removeFirst(4) }
        while s.hasSuffix("/") { s.removeLast() }
        return s.count <= 48
    }
}

/// Compact cards in the chat for pages that were only read, without opening the browser panel.
struct ReadCards: View {
    let steps: [Step]
    var browserActive = false
    var temporary = false
    var privateBrowser = false
    var hasAnswer = false
    var finished = true

    var body: some View {
        let items = ReadPageCard.fromSteps(steps, browserActive: browserActive, hasAnswer: hasAnswer, finished: finished)
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                    switch item {
                    case .reading(let url, let host, let privateTask):
                        ReadingReadCard(url: url, host: host, privateTask: privateTask)
                    case .ready(let card):
                        ReadyReadCard(card: card, temporary: temporary, privateBrowser: privateBrowser)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// Quiet Open in browser and Copy link actions shown inside a failed page-read step detail.
struct ReadStepActions: View {
    let card: ReadPageCard
    let temporary: Bool
    let privateBrowser: Bool
    @State private var copied = false
    @State private var confirm = false

    private var privateTask: Bool { card.privateTask || temporary || privateBrowser }

    var body: some View {
        let decision = ReadCardActions.openDecision(card.url)
        let copyTarget = ReadCardActions.copyUrl(card)
        Wrap(gap: 12) {
            if decision != .invalid {
                Button("Open in browser") {
                    switch decision {
                    case .direct: Browser.shared.openForUser(card.url, privateTask: privateTask)
                    case .confirm: confirm = true
                    case .invalid: break
                    }
                }
                .buttonStyle(WordButton(color: Ink.text))
                .accessibilityHint("Opens \(card.host) in Caboose's browser")
            }
            if let copyTarget {
                Button(copied ? "Copied" : "Copy link") {
                    UIPasteboard.general.string = copyTarget
                    copied = true
                    Task {
                        try? await Task.sleep(for: .seconds(2))
                        if !Task.isCancelled { copied = false }
                    }
                }
                .buttonStyle(WordButton(color: Ink.text))
                .accessibilityHint("Copies the link for \(card.host)")
            }
        }
        .choices($confirm, "Open \(card.host) in browser?", note: card.url) {
            [Choice(label: "Open in browser", icon: "safari") { Browser.shared.openForUser(card.url, privateTask: privateTask) }]
        }
    }
}

private struct ReadHeader: View {
    let lamp: Color
    var pulse = false
    let tag: String
    let privateTask: Bool
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    Lamp(color: lamp, pulse: pulse)
                    Stencil("READ A PAGE", Ink.text).fixedSize(horizontal: false, vertical: true)
                }
                if privateTask { Stencil("PRIVATE", Ink.soft).fixedSize(horizontal: false, vertical: true) }
                Stencil(tag, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
        } else {
            HStack(spacing: 8) {
                Lamp(color: lamp, pulse: pulse)
                Stencil("READ A PAGE", Ink.text)
                if privateTask { Stencil("PRIVATE", Ink.soft) }
                Spacer(minLength: 0)
                Stencil(tag, Ink.soft)
            }
        }
    }
}

private struct ReadingReadCard: View {
    let url: String, host: String, privateTask: Bool
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ReadHeader(lamp: Ink.amber, pulse: true, tag: "READING", privateTask: privateTask)
            Text(host).voice(.mono, Ink.soft).lineLimit(type.isAccessibilitySize ? 2 : 1)
            Text("Reading the page.").voice(.small, Ink.soft)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Reading \(host)" + (privateTask ? ", private" : ""))
    }
}

private struct ReadyReadCard: View {
    let card: ReadPageCard
    let temporary: Bool
    let privateBrowser: Bool
    @Environment(\.dynamicTypeSize) private var type
    @State private var copied = false
    @State private var confirm = false

    private var privateTask: Bool { card.privateTask || temporary || privateBrowser }
    private var tag: String { card.failed ? "FAILED" : "DONE" }
    private var wordLine: String {
        let f = NumberFormatter()
        f.numberStyle = .decimal
        f.locale = Locale(identifier: "en_US")
        let count = card.words > 0 ? "Read \(f.string(from: NSNumber(value: card.words)) ?? "\(card.words)") word\(card.words == 1 ? "" : "s")." : ""
        return [count, card.readBy.isEmpty ? "" : "\(card.readBy)."].filter { !$0.isEmpty }.joined(separator: " ")
    }

    var body: some View {
        let decision = ReadCardActions.openDecision(card.url)
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                ReadHeader(lamp: card.failed ? Ink.red : Ink.green, tag: tag, privateTask: card.privateTask)
                if !card.title.isEmpty {
                    Text(card.title).voice(.strong).lineLimit(type.isAccessibilitySize ? 3 : 2).fixedSize(horizontal: false, vertical: true)
                }
                Text(card.host).voice(.mono, Ink.soft).lineLimit(type.isAccessibilitySize ? 2 : 1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            .accessibilityLabel("Read a page, \(tag.lowercased())" + (card.privateTask ? ", private" : "") + (card.title.isEmpty ? "" : ". \(card.title)") + ". \(card.host)")
            Rule()
            if card.failed {
                Text(card.reason.isEmpty ? "Could not read this page." : card.reason).voice(.small).fixedSize(horizontal: false, vertical: true)
            } else {
                if !wordLine.isEmpty { Text(wordLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                if !card.excerpt.isEmpty {
                    Text(card.excerpt).voice(.small).lineLimit(type.isAccessibilitySize ? 5 : 3).fixedSize(horizontal: false, vertical: true)
                }
            }
            Rule()
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) {
                    openButton(decision, singleLine: true)
                    copyButton(singleLine: true)
                }
                VStack(spacing: 8) {
                    openButton(decision, singleLine: false)
                    copyButton(singleLine: false)
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .card(card.failed ? Ink.red : Ink.line)
        .choices($confirm, "Open \(card.host) in browser?", note: card.url) {
            [Choice(label: "Open in browser", icon: "safari") { Browser.shared.openForUser(card.url, privateTask: privateTask) }]
        }
    }

    private func openButton(_ decision: ReadCardActions.OpenDecision, singleLine: Bool) -> some View {
        Button {
            open(decision)
        } label: {
            Text("Open in browser").lineLimit(singleLine ? 1 : nil).fixedSize(horizontal: singleLine, vertical: false)
        }
        .buttonStyle(OutlineButton(wrap: !singleLine))
        .disabled(decision == .invalid)
        .accessibilityHint("Opens \(card.host) in Caboose's browser")
    }

    private func copyButton(singleLine: Bool) -> some View {
        Button {
            copy()
        } label: {
            Text(copied ? "Copied" : "Copy link").lineLimit(singleLine ? 1 : nil).fixedSize(horizontal: singleLine, vertical: false)
        }
        .buttonStyle(OutlineButton(wrap: !singleLine))
        .disabled(ReadCardActions.copyUrl(card) == nil)
        .accessibilityHint("Copies the link for \(card.host)")
    }

    private func open(_ decision: ReadCardActions.OpenDecision) {
        switch decision {
        case .direct: Browser.shared.openForUser(card.url, privateTask: privateTask)
        case .confirm: confirm = true
        case .invalid: break
        }
    }

    private func copy() {
        guard let target = ReadCardActions.copyUrl(card) else { return }
        UIPasteboard.general.string = target
        copied = true
        Task {
            try? await Task.sleep(for: .seconds(2))
            if !Task.isCancelled { copied = false }
        }
    }
}
