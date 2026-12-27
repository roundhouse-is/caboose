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

    /// The type of a file as a server names it, such as (application/zip): for the model, not for a person.
    private static let kind = Pattern(#" \([a-z0-9.+-]+(?:/[a-z0-9.+-]+)?\)(?=\.?$)"#)
    private static let answered = Pattern(#"The page (?:answered |could not be opened \()(\d{3})"#)
    /// Lines of the agent itself, not of the read: they say nothing about the page.
    private static let agentLines: Set<String> = ["Bad arguments.", "Tool is not available.", "It did not work."]
    private static let browserHint = "If you have browser_open, it can read this page."

    /// The reason a read failed, in words. The code's own message is shown when no status says more.
    static func failureLine(_ status: Int, detail: String = "") -> String {
        let code = status > 0 ? status : (answered.first(detail).flatMap { Int($0.groups[1]) } ?? 0)
        let lower = detail.lowercased()
        let said = ownWords(detail)
        if code == 401 || code == 403 { return "Could not read this page. It needs a sign-in." }
        if code == 404 || code == 410 { return "Could not read this page. The address was not found." }
        if code == 429 || code == 503 { return "Could not read this page. The site turned the phone away." }
        if (500...599).contains(code) { return "Could not read this page. The site had a fault." }
        if lower.contains("sign in") || lower.contains("sign-in") { return "Could not read this page. It needs a sign-in." }
        if (400...499).contains(code) { return "Could not read this page. The site did not let Caboose read it." }
        if !said.isEmpty { return "Could not read this page. \(said)" }
        return "Could not read this page."
    }

    /// One plain sentence of the app's own message, without the error mark or the hint meant for the model.
    private static func ownWords(_ detail: String) -> String {
        var line = detail.trimmingCharacters(in: .whitespacesAndNewlines)
        if line.hasPrefix("Error:") { line = String(line.dropFirst("Error:".count)) }
        if let r = line.range(of: browserHint) { line = String(line[..<r.lowerBound]) }
        line = kind.replacing(line.trimmingCharacters(in: .whitespacesAndNewlines), with: "")
        if line.isEmpty || answered.matches(line) || line.count > 140 || line.contains("\n") { return "" }
        // A sentence of the app's own, not a bare code or word.
        if !(line.first?.isUppercase ?? false) || !line.contains(" ") || line.contains("{") || line.contains("<") { return "" }
        if line.lowercased().hasPrefix("http ") || agentLines.contains(line) { return "" }
        return line.hasSuffix(".") ? line : line + "."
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
        case "read.out": return "read_out"
        default: return raw
        }
    }

    private static func parseArgs(_ step: Step) -> (url: String, privateTask: Bool)? {
        guard let args = JSON.parse(step.arguments), args.fields != nil else { return nil }
        let raw = args["url"]?.text ?? args["source"]?.text ?? ""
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
        return n == "browser_open" || n == "web_fetch" || n == "read_out"
    }

    private static func isSearchTool(_ raw: String) -> Bool {
        raw == "web.search" || raw == "web_search"
    }

    /// A map that could not be read, or a page whose address stands in the event, is no loss once the event is in the calendar.
    private static func inEvent(_ url: String, _ steps: [Step]) -> Bool {
        let bare = url.hasSuffix("/") ? String(url.dropLast()) : url
        return steps.contains { ["calendar_add", "calendar.add", "calendar_change", "calendar.change"].contains($0.tool) && $0.state == .done && (MapPlaces.isMap(url) || $0.arguments.contains(bare)) }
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

    private static func usedBrowser(_ steps: [Step]) -> Bool {
        steps.contains { s in
            guard s.state == .done else { return false }
            let n = name(s.tool)
            if n == "browser_read" || n == "browser_click" || n == "browser_type" { return true }
            return n == "browser_open" && s.readPage == nil && !s.result.hasPrefix(QuietRead.READ)
        }
    }

    /// The last outcome of each address read in the turn, in the order they were read; empty when the full browser took over.
    private static func outcomes(_ steps: [Step]) -> [ReadPageCard] {
        if usedBrowser(steps) { return [] }
        var byUrl: [String: ReadPageCard] = [:]
        var order: [String] = []
        func put(_ card: ReadPageCard) {
            order.removeAll { $0 == card.url }
            order.append(card.url)
            byUrl[card.url] = card
        }
        for step in steps {
            let tool = name(step.tool)
            guard tool == "browser_open" || tool == "web_fetch" || tool == "read_out" else { continue }
            switch step.state {
            case .done:
                let card = step.readPage ?? (tool == "browser_open" && step.result.hasPrefix(QuietRead.READ) ? legacy(step) : nil)
                if let card, !card.host.isEmpty { put(card) }
            case .failed:
                if let card = failedCard(step) { put(card) }
            case .running, .waiting, .skipped, .unsure:
                break
            }
        }
        return order.compactMap { byUrl[$0] }
    }

    /// Pages read for the answer, in read order. They join the source line under the answer, never a card.
    static func sources(_ steps: [Step]) -> [ReadPageCard] {
        outcomes(steps).filter { !$0.failed }
    }

    /// Cards under an answer: only a failed read the person is left with. While the turn runs, or once an answer
    /// came after another read or search worked, or the event it was for is written, the failure stays quiet in the step list.
    static func fromSteps(_ steps: [Step], hasAnswer: Bool = false, finished: Bool = true) -> [ReadPageCard] {
        if !finished || (hasAnswer && hasRecovery(steps)) { return [] }
        return Array(outcomes(steps).filter { $0.failed && !(hasAnswer && inEvent($0.url, steps)) }.prefix(3))
    }

    /// Addresses already offered by the source line or a card.
    static func shownUrls(_ steps: [Step], hasAnswer: Bool = false, finished: Bool = true) -> Set<String> {
        Set((sources(steps) + fromSteps(steps, hasAnswer: hasAnswer, finished: finished)).map(\.url))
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

/// The card of a failed read the person is left with, with its reason. A page that was read joins the source line instead.
struct ReadCards: View {
    let steps: [Step]
    var temporary = false
    var privateBrowser = false
    var hasAnswer = false
    var finished = true

    var body: some View {
        let cards = ReadPageCard.fromSteps(steps, hasAnswer: hasAnswer, finished: finished)
        if !cards.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(Array(cards.enumerated()), id: \.offset) { _, card in
                    FailedReadCard(card: card, temporary: temporary, privateBrowser: privateBrowser)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// One row of the sources under an answer: a page read for it or a search result. Tap opens it in Caboose's browser with the
/// person driving; hold gives Open in browser and Copy link, which VoiceOver gets as actions. An address that cannot be opened
/// is plain text.
struct SourceRow: View {
    let url: String
    let title: String
    let line: String
    var privateTask = false
    @Environment(\.dynamicTypeSize) private var type
    @State private var confirm = false

    var body: some View {
        let decision = ReadCardActions.openDecision(url)
        let copyTarget = (try? BrowserUrl.check(url))?.absoluteString
        let host = ReadPageCard.hostOf(url)
        if decision == .invalid {
            words.frame(minHeight: 48, alignment: .leading)
        } else {
            Button { open(decision) } label: {
                words.frame(minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .contextMenu {
                Button { open(decision) } label: { Label("Open in browser", systemImage: "safari") }
                if let copyTarget { Button { UIPasteboard.general.string = copyTarget } label: { Label("Copy link", systemImage: "link") } }
            }
            .accessibilityHint("Opens in Caboose's browser")
            .accessibilityAction(named: "Copy link") { if let copyTarget { UIPasteboard.general.string = copyTarget } }
            .choices($confirm, "Open \(host) in browser?", note: url) {
                [Choice(label: "Open in browser", icon: "safari") { Browser.shared.openForUser(url, privateTask: privateTask) }]
            }
        }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(title).voice(.smallStrong, Ink.redText).lineLimit(type.isAccessibilitySize ? 3 : 2).fixedSize(horizontal: false, vertical: true)
            Text(line).voice(.small, Ink.faint).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func open(_ decision: ReadCardActions.OpenDecision) {
        switch decision {
        case .direct: Browser.shared.openForUser(url, privateTask: privateTask)
        case .confirm: confirm = true
        case .invalid: break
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
    let tag: String
    let privateTask: Bool
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    Lamp(color: lamp)
                    Stencil("READ A PAGE", Ink.text).fixedSize(horizontal: false, vertical: true)
                }
                if privateTask { Stencil("PRIVATE", Ink.soft).fixedSize(horizontal: false, vertical: true) }
                Stencil(tag, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
        } else {
            HStack(spacing: 8) {
                Lamp(color: lamp)
                Stencil("READ A PAGE", Ink.text)
                if privateTask { Stencil("PRIVATE", Ink.soft) }
                Spacer(minLength: 0)
                Stencil(tag, Ink.soft)
            }
        }
    }
}

private struct FailedReadCard: View {
    let card: ReadPageCard
    let temporary: Bool
    let privateBrowser: Bool
    @Environment(\.dynamicTypeSize) private var type
    @State private var copied = false
    @State private var confirm = false

    private var privateTask: Bool { card.privateTask || temporary || privateBrowser }
    var body: some View {
        let decision = ReadCardActions.openDecision(card.url)
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                ReadHeader(lamp: Ink.red, tag: "FAILED", privateTask: card.privateTask)
                Text(card.host).voice(.mono, Ink.soft).lineLimit(type.isAccessibilitySize ? 2 : 1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            .accessibilityLabel("Read a page, failed" + (card.privateTask ? ", private" : "") + ". \(card.host)")
            Rule()
            Text(card.reason.isEmpty ? "Could not read this page." : card.reason).voice(.small).fixedSize(horizontal: false, vertical: true)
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
        .card(Ink.red)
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
        .buttonStyle(OutlineButton())
        .disabled(decision == .invalid)
        .accessibilityHint("Opens \(card.host) in Caboose's browser")
    }

    private func copyButton(singleLine: Bool) -> some View {
        Button {
            copy()
        } label: {
            Text(copied ? "Copied" : "Copy link").lineLimit(singleLine ? 1 : nil).fixedSize(horizontal: singleLine, vertical: false)
        }
        .buttonStyle(OutlineButton())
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
