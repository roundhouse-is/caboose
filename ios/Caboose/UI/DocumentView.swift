import SwiftUI

/// The way to a document, in the thread.
struct DocumentCard: View {
    let name: String, line: String
    var busy = false
    var open: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        Button { open?() } label: {
            HStack(spacing: type.isAccessibilitySize ? 8 : 14) {
                if !type.isAccessibilitySize {
                    Image(systemName: "doc.text").font(.title3).foregroundStyle(open == nil ? Ink.faint : Ink.text)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).voice(.strong, open == nil ? Ink.soft : Ink.text)
                    if !line.isEmpty { HStack(alignment: .firstTextBaseline, spacing: 8) { if busy { Lamp(color: Ink.amber, pulse: true).firstLine(of: .small) }; Text(line).voice(.small, Ink.soft) } }
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                if open != nil { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint) }
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 64).card().contentShape(.rect)
        }
        .buttonStyle(.plain).disabled(open == nil)
        .accessibilityElement().accessibilityLabel(["Document", name, line].filter { !$0.isEmpty }.joined(separator: ". ")).accessibilityAddTraits(open == nil ? [] : .isButton)
        .accessibilityAction { open?() }
    }
}

/// The card that an answer left, or the line that says its document was deleted.
struct DocumentEntry: View {
    let card: DocCard, chat: ChatModel
    /// Nothing but cards stands below it.
    let newest: Bool
    var body: some View {
        if let d = chat.chat?.paper(card.doc) {
            if chat.removal.things.contains(.document(d)) { DeletedLine(what: "Document") { chat.removal.undo() } } else {
                VStack(alignment: .leading, spacing: 0) {
                    DocumentCard(name: card.name, line: card.line) { chat.reading = .init(doc: d.id) }
                    if newest, !chat.busy, chat.writes, d.newest.map({ !$0.whole && $0.number == card.version }) == true { Button("Go on") { chat.submit("Go on") }.buttonStyle(WordButton()) }
                }
            }
        } else { DocumentCard(name: card.name, line: "No longer here") }
    }
}

/// Stands in the place of something that was deleted. `undo` is nil once it is gone for good.
struct DeletedLine: View {
    let what: String
    let undo: (() -> Void)?
    var body: some View {
        HStack(spacing: 8) {
            Text("\(what) deleted").voice(.small, Ink.soft)
            if let undo { Button("Undo", action: undo).buttonStyle(WordButton()) }
        }
        .onAppear { if undo != nil { AccessibilityNotification.Announcement("\(what) deleted").post() } }
    }
}

/// The open document: the text, ticks, versions, and a line that asks the model for a change.
struct DocumentSheet: View {
    let chat: ChatModel, removal: Removal<Filed>
    /// The way to its chat, when it is not open under it. It is called before this closes.
    var toChat: (() -> Void)?
    /// Explicit document to show when presented outside ChatScreen, avoiding mutating `chat.reading`.
    var reading: ChatModel.Reading? = nil
    @Environment(\.dismiss) private var dismiss
    /// An earlier version that is being read.
    @State private var earlier: Int?
    @State private var asks = false
    @State private var versions = false
    @State private var shares = false
    @State private var parts = PartPicker()
    /// What the next change is about.
    @State private var part = ""
    @State private var adding: Filed?

    private struct Page { var doc: Document?, name: String, line: String, kind: DocKind, text: String, version: Int, busy: Bool }
    private var page: Page? {
        guard let r = reading ?? chat.reading else { return nil }
        guard let d = chat.chat?.paper(r.doc) else {
            return chat.papers.first { $0.key == r.key && r.doc == nil }.map { Page(doc: nil, name: $0.name, line: $0.line, kind: $0.kind, text: $0.text, version: 0, busy: $0.busy) }
        }
        guard let v = d.versions.first(where: { $0.number == earlier }) ?? d.newest else { return nil }
        let busy = chat.papers.contains { $0.doc == d.id && $0.busy }
        return Page(doc: d, name: d.name, line: busy ? "Changing" : DocCard(doc: d.id, name: "", version: v.number, whole: v.whole).line, kind: d.kind, text: v.text, version: v.number, busy: busy)
    }

    var body: some View {
        NavigationStack {
            Group { if let page { content(page) } else { Ink.ground } }
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                    if let page {
                        ToolbarItem(placement: .principal) {
                            VStack(spacing: 0) {
                                Text(page.name).voice(.smallStrong).lineLimit(1)
                                if !page.line.isEmpty { HStack(spacing: 6) { if page.busy { Lamp(color: Ink.amber, pulse: true) }; Text(page.line).voice(.small, Ink.soft).lineLimit(1) } }
                            }
                            .dynamicTypeSize(...DynamicTypeSize.xxxLarge).accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
                        }
                        if page.doc != nil, !page.busy {
                            ToolbarItem(placement: .primaryAction) { Button("Share or save", systemImage: "square.and.arrow.up") { chat.app.unlocked(takesPrivate(page)) { shares = true } }.tint(Ink.text) }
                            ToolbarItem(placement: .primaryAction) { Button("More for this document", systemImage: "ellipsis") { asks = true }.tint(Ink.text) }
                        }
                    }
                }
                .background {
                    Color.clear.choices($asks, page?.name ?? "Document") {
                        [Choice(label: "Versions", icon: "clock.arrow.circlepath") { versions = true }] + (toChat == nil ? [] : [Choice(label: "Open chat", icon: "bubble.left", act: leave)]) +
                        (page?.doc.map { d in [Choice(label: "Add to a folder", detail: "A copy goes into the folder", icon: "folder.badge.plus") { adding = .document(d) }] } ?? []) +
                        [Choice(label: "Delete", icon: "trash", red: true) { if let d = page?.doc { removal.start(.document(d)) }; dismiss() }]
                    }
                }
                .background { Color.clear.choices($versions, "Versions", note: "The last \(Document.kept) are kept.", list) }
                .addsToFolder($adding) { dismiss() }
        }
        // An earlier version that is open is the one that goes out.
        .sheetUnderLock(isPresented: $shares, covered: takes, paper: takes && !chat.app.onHealth(chat.chat), when: takes ? .closes : .hides) { if let page { DocumentShare(name: page.name, kind: page.kind, text: page.text, store: chat.store, residue: chat.residue) } }
        .onChange(of: page == nil) { if page == nil { dismiss() } }
    }
    private var takes: Bool { page.map(takesPrivate) == true }
    /// A private picture is covered in the document and would go out with it.
    private func takesPrivate(_ p: Page) -> Bool { chat.app.store.privates.shows(p.text, in: chat.store.media) }
    private func list() -> [Choice] {
        guard let all = page?.doc?.ordered else { return [] }
        return all.map { v in
            let at = v.created.formatted(.dateTime.day().month(.abbreviated).hour().minute()), newest = v === all[0]
            return Choice(label: "Version \(v.number)" + (newest ? ", the newest" : ""), detail: [at, why(v)].filter { !$0.isEmpty }.joined(separator: ". "), on: v.number == page?.version) { earlier = newest ? nil : v.number }
        }
    }
    /// What was asked when this version came to be, in a few words.
    private func why(_ v: DocVersion) -> String {
        if v.byUser { return "An earlier version again" }
        return chat.entries.last { $0.role == .user && $0.created <= v.created }.map { chatTitle($0.text) } ?? ""
    }

    private func content(_ p: Page) -> some View {
        let changes = p.doc != nil && earlier == nil && chat.writes
        return Group {
            switch p.kind {
            case .csv: DocumentTable(name: p.name, rows: Csv.rows(p.text))
            case .web: DocumentPage(name: p.name, html: p.text, whole: p.doc != nil, media: chat.store.media)
            case .text: ScrollView { VStack(alignment: .leading, spacing: 12) { title(p.name); LazyVStack(alignment: .leading, spacing: 0) { ForEach(Array(LongText.lines(p.text, 2_000).enumerated()), id: \.offset) { l in Text(l.element).voice(.mono).part(l.offset) { Parts.of(lines: LongText.lines(p.text, 2_000)) }.frame(maxWidth: .infinity, alignment: .leading) } } }.padding(16) }
            case .markdown:
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if !p.text.hasPrefix("# ") { title(p.name) }
                        MarkdownView(text: p.text, written: p.busy, page: page(of: p.busy || earlier != nil ? nil : p.doc))
                        if p.text.hasPrefix("# "), let run = chat.chat?.entries.last(where: { $0.kind == .research })?.research, run.light {
                            ReportLightActions(run: run, chat: chat) { leave() }
                        }
                    }
                    .padding(16)
                }
            }
        }
        .picksParts(changes ? "Change this" : nil, parts) { part = Quote.clip($0) }
        .frame(maxWidth: .infinity, maxHeight: .infinity).grounded(over: changes && p.doc != nil)
        .safeAreaInset(edge: .top, spacing: 0) {
            if let n = earlier {
                VStack(alignment: .leading, spacing: 0) {
                    Text("Version \(n), not the newest").voice(.small).padding(.top, 10)
                    Button("Go back to it") { p.doc?.back(to: n); earlier = nil }.buttonStyle(WordButton())
                }
                .padding(.horizontal, 16).frame(maxWidth: .infinity, alignment: .leading).background(Ink.raised)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { if changes, let d = p.doc { AskForChange(chat: chat, doc: d, version: p.version, part: $part, close: leave) } }
    }
    /// `d` is nil while the text cannot be changed.
    private func page(of d: Document?) -> MarkdownView.Page {
        MarkdownView.Page(tick: d.map { d in { d.tick($0) } }, store: chat.store, load: d.map { d in { await chat.store.load($0, into: d) } })
    }
    private func leave() { toChat?(); dismiss() }
    private func title(_ t: String) -> some View { Text(t).voice(.title).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading).accessibilityAddTraits(.isHeader) }
}

private struct ReportLightActions: View {
    let run: ResearchRun
    let chat: ChatModel
    let close: () -> Void
    @Environment(AppModel.self) private var app
    @State private var pickModel = false

    var body: some View {
        Wrap(gap: 12) {
            if let c = chat.chat, run.parsedDepth != .deep {
                Button("Run deeper") {
                    close()
                    app.research.runDeeper(run, in: c)
                }
                .buttonStyle(WordButton(color: Ink.redText))
            }
            if app.showsResearchModel {
                Button("Choose a research model") { pickModel = true }
                    .buttonStyle(WordButton(color: Ink.text))
            }
        }
        .sheet(isPresented: $pickModel) {
            NavigationStack {
                ModelPicker(job: .research)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Close", systemImage: "xmark") { pickModel = false }.tint(Ink.text)
                        }
                    }
            }
        }
    }
}

/// A web page on the locked page. While it is written, and where it cannot be shown, its words stand here.
private struct DocumentPage: View {
    let name: String, html: String
    /// One that exists stays as it was until a change is whole.
    let whole: Bool
    let media: URL
    @State private var source: PageSource?
    @State private var state = PageState()
    @State private var opening: URL?
    @State private var asks = false
    var body: some View {
        if whole, state.end != .stopped {
            Group { if let source { LockedPage(source: source, state: state) { opening = $0; asks = true } } else { Ink.ground } }
                .opens($asks, opening).task(id: html) { source = await DocPictures.page(html, name, in: media) }
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    if whole {
                        Text("The page could not be shown. These are its words.").voice(.small, Ink.soft)
                        Button("Try again") { state.again() }.buttonStyle(WordButton())
                    }
                    ForEach(Array(DocWeb.words(html).components(separatedBy: "\n").enumerated()), id: \.offset) { Text($0.element).voice(.body).textSelection(.enabled) }
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(16)
            }
        }
    }
}

/// One line that sends to the chat of the document. The answer stands above it in short, with Undo when it changed the text.
private struct AskForChange: View {
    let chat: ChatModel, doc: Document, version: Int
    @Binding var part: String
    let close: () -> Void
    @State private var words = ""
    /// The version that was there when the last change was asked for.
    @State private var before: Int?
    @FocusState private var typing: Bool
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .body) private var scaled = 44
    private var side: CGFloat { min(60, max(44, scaled)) }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let before { answer(before) }
            PartRow(part: $part)
            HStack(alignment: .bottom, spacing: 6) {
                TextField("Ask for a change", text: $words, prompt: prompt("Ask for a change", "Change", type), axis: .vertical).voice(.body).lineLimit(1...(type.isAccessibilitySize ? 3 : 5)).focused($typing).padding(.vertical, 10).padding(.leading, 14)
                    .accessibilityLabel("Ask for a change")
                RoundButton(label: chat.busy ? "Stop" : "Send", icon: chat.busy ? "stop.fill" : "arrow.up", side: side, on: chat.busy || !words.isBlank) { if chat.busy { chat.stop() } else { send() } }
            }
        }
        .padding(6).box(typing: typing).onTapGesture { typing = true }
        .padding(.horizontal, 12).padding(.vertical, 8).boxGround()
        .onChange(of: part) { if !part.isEmpty { typing = true } }
    }
    private func send() {
        before = version
        let t = words.trimmingCharacters(in: .whitespacesAndNewlines)
        chat.submit(t, part: part)
        words = ""; part = ""; typing = false
    }
    private func answer(_ before: Int) -> some View {
        let changed = !chat.busy && version > before, waits = chat.approval != nil
        let last = chat.entries.last { !$0.beside }
        let say = if waits { "A question waits in the chat." }
            else if chat.busy { chat.papers.contains(where: \.busy) ? "Changing" : chat.waitsFor ?? "Working" }
            else if !chat.queue.isEmpty { "This goes out when the server answers." }
            // Large text leaves the room to the document. The whole answer is in the chat.
            else if changed, type.isAccessibilitySize { "Changed" }
            else if let last, last.role != .user { Markdown.spans(last.text).map(\.text).joined().split(whereSeparator: \.isWhitespace).joined(separator: " ") }
            else { chat.hint ?? "Nothing came back." }
        return HStack(spacing: 10) {
            Lamp(color: changed ? Ink.green : !chat.busy && last?.kind == .fault ? Ink.red : Ink.amber, pulse: chat.busy && !waits)
            Text(say.isEmpty ? "Done." : say).voice(.small).lineLimit(3).frame(maxWidth: .infinity, alignment: .leading)
            if changed { Button("Undo") { doc.back(to: before); self.before = nil }.buttonStyle(WordButton()) }
            else if !chat.busy || waits { Button("Open chat", action: close).buttonStyle(WordButton()) }
        }
        .padding(.horizontal, 8).frame(minHeight: 44)
        .onChange(of: chat.finished) { AccessibilityNotification.Announcement(say).post() }
    }
}

/// A table that fills the screen. The first column stays in place while the others move under it, unless it takes more than half of the screen.
private struct DocumentTable: View {
    let name: String, rows: [[String]]
    @ScaledMetric(relativeTo: .subheadline) private var sign: CGFloat = 8
    @State private var wide: CGFloat = 390
    var body: some View {
        // Very long tables are measured at their start.
        let widths: [CGFloat] = (rows.first ?? []).indices.map { i in
            func longest(_ ends: (Character) -> Bool) -> CGFloat { CGFloat(rows.prefix(300).map { r in r[i].split(whereSeparator: ends).map(\.count).max() ?? 0 }.max() ?? 0) }
            // A single word of wide letters needs more than the usual letter. No word is broken as long as it fits on the screen.
            let line = longest(\.isNewline) * sign + 10, word = longest(\.isWhitespace) * sign * 1.25 + 10
            return min(max(min(line, wide * (i == 0 ? 0.4 : 0.6)), word, 48), wide - 30)
        }
        VStack(alignment: .leading, spacing: 0) {
            Text(name).voice(.title).accessibilityAddTraits(.isHeader).padding(16)
            Rule(heavy: true)
            ScrollView([.horizontal, .vertical]) {
                LazyVStack(alignment: .leading, spacing: 0, pinnedViews: .sectionHeaders) {
                    Section { ForEach(rows.indices.dropFirst(), id: \.self) { i in row(rows[i], widths, strong: false).part(i) { Parts.of(lines: rows.map { Parts.table([$0]) }) } } } header: { if let head = rows.first { row(head, widths, strong: true) } }
                }
            }
            .defaultScrollAnchor(.topLeading)
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { wide = $0 }
    }
    private func row(_ cells: [String], _ widths: [CGFloat], strong: Bool) -> some View {
        let stays = widths[0] < wide / 2
        return VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(cells.indices, id: \.self) { i in
                    Text(cells[i]).voice(strong ? .smallStrong : .small).fixedSize(horizontal: false, vertical: true).frame(width: widths[i], alignment: .leading).padding(.leading, i == 0 ? 16 : 0).padding(.trailing, 14).padding(.vertical, 9).frame(maxHeight: .infinity, alignment: .top)
                        .background(Ink.ground).zIndex(i == 0 ? 1 : 0)
                        .visualEffect { v, g in v.offset(x: i == 0 && stays ? max(0, -g.frame(in: .scrollView).minX) : 0) }
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            Rule(heavy: strong)
        }
        .background(Ink.ground).accessibilityElement(children: .combine)
    }
}
