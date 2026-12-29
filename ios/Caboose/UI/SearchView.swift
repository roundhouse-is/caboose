import SwiftUI

private func searchClock(_ d: Date) -> String {
    let f = DateFormatter(); f.dateFormat = "HH:mm"; return f.string(from: d)
}
private func searchAgo(_ d: Date, _ now: Date = .now) -> String {
    let s = max(0, Int(now.timeIntervalSince(d)))
    if s < 60 { return "just now" }
    if s < 3600 { return "\(s / 60) min ago" }
    if s < 86_400 { return "\(s / 3600) h ago" }
    return "\(s / 86_400) d ago"
}
private func searchRestLine(_ r: SearchRest) -> String {
    let tail = "until \(searchClock(r.until))."
    switch r.reason {
    case "too_many": return "Too many searches. Rests \(tail)"
    case "no_more": return "Took no more searches. Rests \(tail)"
    case "turned_away": return "Turned the phone away. Rests \(tail)"
    default: return "Had a fault. Rests \(tail)"
    }
}
private func costLine(_ k: SearchKind) -> String {
    switch k {
    case .brave: return "$5 of searches a month, then billed by Brave"
    case .kagi: return KagiAuth.signInEnabled ? "With your Kagi account. Kagi bills about 1.2 cents a search, apart from your plan." : "About 1.2 cents a search, billed by Kagi"
    case .mojeek: return "About 0.2 pence a search. Keeps no searches for training."
    case .searxng: return "Free. One you run."
    case .staan: return "Billed per search by Staan"
    default: return "With your key"
    }
}
private func costTitle(_ k: SearchKind) -> String {
    switch k {
    case .brave: "$5 for 1,000 searches"; case .kagi: "$12 for 1,000 searches"; case .mojeek: "£2 for 1,000 searches"
    case .tavily: "$8 for 1,000 searches"; case .firecrawl: "$7.60 for 1,000 searches"; case .exa: "$4 to $7 for 1,000 searches"
    case .parallel: "$1 for 1,000 searches"; case .staan: "Billed each search"; case .searxng: "Free"; default: ""
    }
}
private func costText(_ k: SearchKind) -> String {
    switch k {
    case .brave: "Brave gives $5 of searches a month, about 1,000, then bills the card on your Brave account. A research report makes 10 to 30."
    case .kagi: "Kagi bills each search to your Kagi account."
    case .mojeek: "Mojeek bills each search to your Mojeek account. It never uses searches for training."
    case .tavily: "Tavily bills searches after its free keyless offer. A research report makes 10 to 30."
    case .firecrawl: "Firecrawl bills searches after its free keyless daily cap. A research report makes 10 to 30."
    case .exa: "Exa bills searches after its free keyless offer; a free key has $10 a month."
    case .parallel: "Parallel bills searches after its free keyless offer."
    case .staan: "Staan bills each search to your account."
    case .searxng: "Free. Your own instance, with json under search.formats."
    default: ""
    }
}
enum SearchLeaves {
    /// Whether the request to `k` changes with the country, and whether with the language. The request itself is asked, so no list here can be
    /// wrong about it.
    static func along(_ k: SearchKind) -> (country: Bool, language: Bool) {
        func sent(_ country: String, _ language: String) -> String {
            let w = SearchWhere(country: country, language: language)
            let r: URLRequest? = switch k {
            // Over MCP only the words go, see `SearchProvider.search`.
            case .parallel, .exa: nil
            case .wikipedia: URL(string: "https://\(language).wikipedia.org").map { URLRequest(url: $0) }
            case .duckduckgo: Web.duckRequest("w", where: w)
            default: try? SearchProvider(k, url: k == .searxng ? "https://search.example" : "").request("w", where: w)
            }
            return (r?.url?.absoluteString ?? "") + " " + String(decoding: r?.httpBody ?? Data(), as: UTF8.self)
        }
        return (sent("CH", "de") != sent("FR", "de"), sent("CH", "de") != sent("CH", "fr"))
    }
    static func words(_ k: SearchKind) -> String {
        let keeps = k.keeps.isEmpty ? "The service keeps the words as its own terms say." : k.keeps
        let goes = switch along(k) {
        case (true, true): " Your country, or that of a place you named, and your language go with them."
        case (true, false): " Your country, or that of a place you named, goes with them."
        case (false, true): " Your language goes with them."
        case (false, false): ""
        }
        return "The words searched for go from this phone to \(k.label), never through your server.\(goes) \(keeps) The query is cut at 400 characters, and the app sends its name and version and your key if you gave one."
    }
}

struct SearchToneCard: View {
    let tone: String, title: String, words: String
    var children: AnyView? = nil
    private var lamp: Color { tone == "green" ? Ink.green : tone == "amber" ? Ink.amber : tone == "red" ? Ink.red : Ink.faint }
    private var fill: Color { tone == "green" ? Ink.greenFill : tone == "amber" ? Ink.amberFill : tone == "red" ? Ink.red.opacity(0.12) : Ink.surface }
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) { Lamp(color: lamp, size: 10); Text(title).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !words.isEmpty { Text(words).voice(.small).fixedSize(horizontal: false, vertical: true) }
            if let children { children }
        }
        .padding(12).frame(maxWidth: .infinity, alignment: .leading).card(tone == "none" ? Ink.line : lamp, fill: fill)
    }
}

private struct SearchRowView: View {
    let lamp: Color?
    let name: String, line: String
    var body: some View {
        HStack(spacing: 12) {
            if let lamp { if lamp == Ink.faint { Circle().strokeBorder(Ink.edge, lineWidth: 2).frame(width: 10, height: 10) } else { Lamp(color: lamp, size: 10) } }
            VStack(alignment: .leading, spacing: 2) {
                Text(name).voice(.body, Ink.text)
                if !line.isEmpty { Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }.frame(maxWidth: .infinity, alignment: .leading)
            Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
        }
        .padding(.vertical, 8).frame(minHeight: 56).contentShape(.rect)
        .accessibilityElement(children: .combine).accessibilityLabel("\(name). \(line)")
    }
}

/// Who answers web searches. The free chain takes effect at once; a service with a key goes first once one search through it has worked.
struct SearchView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type
    @State private var detail: SearchKind?
    @State private var detailTitle: String?
    @State private var addKeyFor: SearchKind?
    @State private var key = ""
    @State private var url = ""
    @State private var busy = false
    @State private var said: (ok: Bool, words: String)?
    @FocusState private var typing: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                if let d = detail {
                    detailView(d)
                } else { list }
            }
            .padding(.horizontal, 16).padding(.vertical, 12)
        }
        .settingsPage(detailTitle ?? detail?.label ?? "Web search")
        .onAppear { if detail == nil, let start = app.searchStartDetail { detail = start; app.searchStartDetail = nil } }
    }

    private var list: some View {
        let own = app.settings.search
        let now = Date.now
        return Group {
            Text("Who answers when Caboose searches the web, in this order.").voice(.small, Ink.soft)
            if let p = app.searchProblem {
                SearchToneCard(tone: p.action == "Paste key" ? "red" : "amber", title: p.title, words: p.words, children: AnyView(
                    HStack(spacing: 12) {
                        if p.action == "Try again now" { Button("Try again now") { app.clearSearchRests() }.buttonStyle(WordButton()) }
                        else if p.action == "Paste key" { Button("Paste key") { let k = SearchKind(rawValue: p.service) ?? .brave; detail = k; addKeyFor = k }.buttonStyle(WordButton()) }
                    }
                ))
            }
            if own != .builtIn {
                Stencil("Your own", Ink.soft).padding(.top, 8)
                let last = app.settings.searchLast[own.id]
                let hasLogin = !app.searchLogin(own).key.isEmpty || (own == .kagi && app.kagi.isSignedIn)
                let shut = app.searchShut(own)
                let line: String = shut ? "Its key does not open right now." : own == .kagi && app.kagi.lost ? "Sign in again."
                    : !hasLogin && own.needsKey ? (own == .kagi && KagiAuth.signInEnabled ? "Sign in again" : "\(own.label) needs a key.")
                    : app.searchStatus == .keyRefused ? "Did not accept the key."
                    : last.map { "Answered last, \(searchAgo($0, now))" } ?? "In use, first"
                let lamp: Color = shut || (own == .kagi && app.kagi.lost) || app.searchStatus == .keyRefused || (own.needsKey && !hasLogin) ? Ink.red : Ink.green
                Button { openDetail(own) } label: {
                    SearchRowView(lamp: lamp, name: own.label, line: line)
                }.buttonStyle(.plain)
                Rule()
            }
            Stencil("Free, nothing to set up", Ink.soft).padding(.top, 8)
            ForEach(SearchTable.freeOrder.filter { own == .builtIn || own != $0 }) { k in
                let off = app.settings.searchOff.contains(k.id)
                let rest = app.settings.searchRests[k.id].flatMap { $0.until > now ? $0 : nil }
                let last = app.settings.searchLast[k.id]
                let line: String = off ? "Do not use" : rest.map(searchRestLine) ?? (own != .builtIn ? "Used when \(own.label) fails" : last.map { "Answered last, \(searchAgo($0, now))" } ?? "Ready")
                let lamp: Color? = off ? Ink.faint : rest != nil ? Ink.amber : own != .builtIn ? Ink.faint : last != nil ? Ink.green : Ink.faint
                Button { openDetail(k) } label: { SearchRowView(lamp: lamp, name: k.label, line: line) }.buttonStyle(.plain)
                Rule()
            }
            if own != .wikipedia {
                let k = SearchKind.wikipedia
                let rest = app.settings.searchRests[k.id].flatMap { $0.until > now ? $0 : nil }
                let last = app.settings.searchLast[k.id]
                let line: String = rest.map(searchRestLine) ?? last.map { "Answered last, \(searchAgo($0, now))" } ?? "Encyclopedia pages only, tried last"
                Button { openDetail(k) } label: { SearchRowView(lamp: rest != nil ? Ink.amber : last != nil ? Ink.green : Ink.faint, name: k.label, line: line) }.buttonStyle(.plain)
                Rule()
            }
            Stencil("With your own account", Ink.soft).padding(.top, 8)
            ForEach(SearchKind.ownChoices.filter { $0 != own }) { k in
                let hasKey = !app.searchLogin(k).key.isEmpty
                let hasKagi = k == .kagi && app.kagi.isSignedIn
                let rowLine = hasKagi ? "Signed in. Not in use." : hasKey ? "Key saved. Not in use." : costLine(k)
                Button { openDetail(k) } label: { SearchRowView(lamp: nil, name: k.label, line: rowLine) }.buttonStyle(.plain)
                Rule()
            }
            Text("The words searched for go from this phone to the service that answers, never through your server.").voice(.small, Ink.faint).padding(.top, 8)
        }
    }

    private func openDetail(_ k: SearchKind) { detail = k; detailTitle = k.label; addKeyFor = nil; key = ""; url = app.searchLogin(k).url; said = nil }

    private func detailView(_ k: SearchKind) -> some View {
        let own = app.settings.search == k
        let now = Date.now
        return Group {
            if k == .kagi {
                KagiSearchView(title: Binding(get: { detailTitle ?? k.label }, set: { detailTitle = $0 })) {
                    detail = nil; detailTitle = nil; addKeyFor = nil
                }
            } else if addKeyFor == k {
                keyEntry(k)
            } else if own {
                if app.searchShut(k) { SearchShutCard(service: k.label); Button("Paste key") { addKeyFor = k; key = ""; said = nil }.buttonStyle(OutlineButton()) }
                else { SearchToneCard(tone: "green", title: "In use, first", words: "Every web search in chats, Live, runs and research goes to \(k.label) first.") }
                Toggle(isOn: Binding(get: { app.settings.searchFreeFallback }, set: { app.settings.searchFreeFallback = $0 })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("When \(k.label) fails, use the free ones").voice(.body)
                        Text("Parallel, Tavily, Firecrawl, Exa, Wikipedia. Off: the search stops and says why.").voice(.small, Ink.soft)
                    }
                }.tint(Ink.green)
                Text("Never another paid service. The key stays in the Keychain of this iPhone and is never in a backup.").voice(.small, Ink.faint)
                Button("Remove \(k.label)") { app.removeSearch(k); detail = nil; addKeyFor = nil }.buttonStyle(OutlineButton()).padding(.top, 8)
            } else {
                if k.free {
                    let rest = app.settings.searchRests[k.id].flatMap { $0.until > now ? $0 : nil }
                    let last = app.settings.searchLast[k.id]
                    if let rest { SearchToneCard(tone: "amber", title: searchRestLine(rest).components(separatedBy: ".").first ?? "Rests", words: searchRestLine(rest)) }
                    else if let last { SearchToneCard(tone: "green", title: "Answered last, \(searchAgo(last, now))", words: "The free service answers when its turn comes.") }
                    else { SearchToneCard(tone: "none", title: "Ready", words: "Answers when its turn comes in the free chain.") }
                } else if let rest = app.settings.searchRests[k.id], rest.until > now {
                    SearchToneCard(tone: "amber", title: searchRestLine(rest).components(separatedBy: ".").first ?? "Rests", words: searchRestLine(rest))
                }
                if !k.free || k.canTakeKey {
                    SearchToneCard(tone: "none", title: "What it costs", words: costTitle(k) + ". " + costText(k))
                }
                SearchToneCard(tone: "none", title: "What leaves the phone", words: SearchLeaves.words(k))
                if !k.keyPage.isEmpty, let u = URL(string: k.keyPage) {
                    Button("Open \(k.label)'s key page") { open(u) }.buttonStyle(OutlineButton()).padding(.top, 6)
                }
                if k == .searxng {
                    Button("Add your address") { addKeyFor = k; key = ""; said = nil }.buttonStyle(MainButton()).padding(.top, 6)
                }
                if k.keyed {
                    if app.searchShut(k) { SearchShutCard(service: k.label) }
                    if !app.searchLogin(k).key.isEmpty {
                        Button("Use \(k.label) first") { app.settings.searchBy = k.id; app.resetSearchStatus() }.buttonStyle(OutlineButton())
                        Button("Remove \(k.label)") { app.removeSearch(k) }.buttonStyle(OutlineButton())
                    } else {
                        Button(k.free ? "Add your \(k.label) key for more searches" : "Paste key") { addKeyFor = k; key = ""; said = nil }.buttonStyle(MainButton()).padding(.top, 6)
                    }
                    if !k.free { Text("Caboose checks the key with one search, which \(k.label) counts. The key stays in the Keychain of this iPhone.").voice(.small, Ink.faint) }
                }
                if k.free && !own {
                    let off = app.settings.searchOff.contains(k.id)
                    Button(off ? "Use \(k.label) again" : "Do not use \(k.label)") {
                        if off { app.settings.searchOff.remove(k.id) } else { app.settings.searchOff.insert(k.id) }
                    }.buttonStyle(WordButton(color: Ink.text))
                }
            }
        }
    }

    @ViewBuilder private func keyEntry(_ k: SearchKind) -> some View {
        let saved = app.searchLogin(k)
        Stencil("Key", Ink.soft)
        SecureField(k.needsKey ? "Key" : "Key, if it needs one", text: $key, prompt: prompt(saved.key.isEmpty ? "Key" : "Key saved. Paste a new one to replace.", "Key", type)).voice(.body).focused($typing).accessibilityLabel("Key")
        if k == .searxng {
            Stencil("Address", Ink.soft)
            TextField("Address", text: $url, prompt: prompt("https://search.example.org", "Address", type)).voice(.mono).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityLabel("Address")
        }
        Button(busy ? "Checking" : "Save and check", action: { check(k) }).buttonStyle(MainButton())
            .disabled(busy || (k != .searxng && key.trimmingCharacters(in: .whitespaces).isEmpty && saved.key.isEmpty) || (k == .searxng && url.trimmingCharacters(in: .whitespaces).isEmpty))
        if let said { HStack(spacing: 8) { Lamp(color: said.ok ? Ink.green : Ink.red, size: 10); Text(said.words).voice(.small, Ink.soft) } }
        Button("Cancel") { addKeyFor = nil; said = nil }.buttonStyle(WordButton(color: Ink.soft))
    }

    private func check(_ k: SearchKind) {
        let saved = app.searchLogin(k)
        let typed = ServerKey.clean(key), login = SearchLoginValue(url: url.trimmingCharacters(in: .whitespacesAndNewlines), key: typed.isEmpty ? saved.key : typed)
        let provider = SearchProvider(k, url: login.url, key: login.key)
        typing = false; busy = true
        Task {
            do {
                let n = try await provider.hits("railway turntable").count
                try app.useSearch(provider)
                said = (true, n == 0 ? "It answers, with no results for the test" : "In use, it answers")
                key = ""; detail = nil; addKeyFor = nil
            } catch {
                let why = error.told("it gave an error")
                said = (false, why.prefix(1).uppercased() + why.dropFirst() + ". Not in use.")
            }
            busy = false
        }
    }
}
