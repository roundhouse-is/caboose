import SwiftData
import SwiftUI

/// One mail of a folder, opened at a sentence of it.
nonisolated struct FolderPlace: Hashable { let folder: UUID, mail: Int; var quote = "" }

/// Where one matter stands. Everything on it but the sentences on top is made by the app from the checked entries.
struct FolderPage: View {
    let id: UUID
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var browse
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var type
    @Query private var found: [Folder]
    @State private var state = FolderState([], [])
    @State private var more = false
    /// The letter that was tapped is gone.
    @State private var missing = false
    /// The entry whose value was just copied.
    @State private var copied: Int?

    init(id: UUID) { self.id = id; _found = Query(filter: #Predicate { $0.id == id }) }
    private var folder: Folder? { found.first }
    private var desk: FolderDesk { app.folders }

    var body: some View {
        List {
            if let folder { if folder.state == .removed { gone(folder) } else { parts(folder) } } else { Text("This folder is no longer here.").voice(.body).padding(.vertical, 8).plainRow().listRowSeparator(.hidden) }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).grounded()
        .choices($missing, "This letter is not on this iPhone any more.")
        .navigationTitle(folder?.name ?? "Folder").toolbarTitleDisplayMode(.inline).toolbar { bar }
        .background { Color.clear.choices($more, folder?.name ?? "") { [Choice(label: "Delete folder", detail: "Your mailbox and chats stay as they are", icon: "trash", red: true) { if let folder { desk.remove(folder) } }] } }
        .onChange(of: folder?.turns, initial: true) { if let folder { state = FolderState(folder.mails, folder.entries) } }
        .onChange(of: phase, initial: true) { if phase == .active, let folder { desk.resume(folder) } }
        .task(id: copied) { if copied != nil, (try? await Task.sleep(for: .seconds(2))) != nil { copied = nil } }
    }
    @ToolbarContentBuilder private var bar: some ToolbarContent {
        ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) }
        ToolbarItem(placement: .topBarTrailing) {
            if let folder, folder.state != .removed { Button("More for this folder", systemImage: "ellipsis") { more = true }.tint(Ink.text) }
        }
    }
    private func title(_ f: Folder) -> some View {
        VStack(alignment: .leading, spacing: 10) { Text(f.name).voice(.title).accessibilityAddTraits(.isHeader); Rule(heavy: true) }.padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
    }

    // MARK: Deleted

    @ViewBuilder private func gone(_ f: Folder) -> some View {
        title(f)
        VStack(alignment: .leading, spacing: 12) {
            Text("This folder is deleted, with its copies of the mails. The mails in your mailbox and your chats stay.").voice(.body)
            Text("You can undo it until you leave this page.").voice(.small, Ink.soft)
            Button("Undo") { desk.undo(f) }.buttonStyle(MainButton())
        }
        .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        .onAppear { AccessibilityNotification.Announcement("Folder deleted").post() }
    }

    // MARK: Where it stands

    @ViewBuilder private func parts(_ f: Folder) -> some View {
        title(f)
        top(f).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        if !state.numbers.isEmpty { part("Numbers and people") { FirstFew(all: state.numbers, first: 8) { number($0).plainRow() } } }
        if !state.timeline.isEmpty { part("Timeline") { FirstFew(all: state.timeline) { entry($0).plainRow() } } }
        if !state.inside.isEmpty { part("Mails") { FirstFew(all: state.inside) { m in opens(m) { MailLines(mail: m) }.plainRow() } } }
        if !state.waiting.isEmpty { part("Not sure about") { FirstFew(all: state.waiting) { waits(f, $0).plainRow() } } }
    }
    /// The title is a row like the others. One that stays at the top takes a third of the screen in large text.
    @ViewBuilder private func part(_ name: String, @ViewBuilder _ rows: () -> some View) -> some View {
        Stencil(name).padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
        rows()
    }
    private func top(_ f: Folder) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            if let b = desk.busy[f.id] { if b.fault.isEmpty { busy(b) } else { fault(f, b.fault) } }
            if !state.empty { Text(f.said.isEmpty ? state.own() : f.said).voice(.lead).fixedSize(horizontal: false, vertical: true) }
            if let n = state.next { next(n) }
            Text(FolderWords.checked(f.checked)).voice(.small, Date.now.timeIntervalSince(f.checked) > 86_400 ? Ink.amberText : Ink.soft)
        }
    }
    private func busy(_ b: FolderDesk.Busy) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(FolderWords.busy(b)).voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
    }
    private func fault(_ f: Folder, _ why: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(why).voice(.body)
            Button("Try again") { desk.read(f.id) }.buttonStyle(WordButton(color: Ink.text))
        }
        .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
        .onAppear { AccessibilityNotification.Announcement(why).post() }
    }
    private func next(_ n: NextStep) -> some View {
        Button { if let e = n.entry { show(e) } } label: {
            VStack(alignment: .leading, spacing: 6) {
                Stencil(n.yours ? "Your turn" : "Their turn", n.yours ? Ink.text : Ink.soft)
                Text(n.words).voice(.strong)
                if let d = n.by { Text((d < Day(.now, .current) ? "It was due by " : "By ") + d.full).voice(.body) }
            }
            .multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, alignment: .leading)
            .card(n.yours ? Ink.amber : Ink.edge, fill: n.yours ? Ink.amberFill : Ink.surface).contentShape(.rect)
        }
        .buttonStyle(.plain).disabled(n.entry == nil).accessibilityElement(children: .combine).accessibilityHint(n.entry == nil ? "" : "Opens its mail")
    }

    // MARK: Rows

    private func show(_ e: FolderEntry) {
        guard e.mail < 0 else { return router.path.append(.mail(FolderPlace(folder: id, mail: e.mail, quote: e.quote))) }
        if let card = e.letter, !router.open(letter: card) { missing = true }
    }
    /// A row with a sign for what a tap does. In large text the words need the line.
    private func tap(_ icon: String, _ act: @escaping () -> Void, @ViewBuilder _ words: () -> some View) -> some View {
        let inner = words()
        return Button(action: act) {
            HStack(spacing: 12) {
                inner.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                if !type.isAccessibilitySize { Image(systemName: icon).font(icon == "chevron.right" ? .caption.bold() : .body).foregroundStyle(Ink.faint).frame(minWidth: 24).accessibilityHidden(true) }
            }
            .padding(.vertical, 4).padding(.trailing, 8).frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
    }
    private func opens(_ m: FolderMail, @ViewBuilder _ words: () -> some View) -> some View {
        tap("chevron.right", { router.path.append(.mail(FolderPlace(folder: id, mail: m.id))) }, words).accessibilityHint("Opens this mail")
    }

    private func number(_ e: FolderEntry) -> some View {
        let calls = e.sure && e.label == "phone", icon = !e.sure ? "chevron.right" : calls ? "phone" : "doc.on.doc"
        return VStack(alignment: .leading, spacing: 0) {
            tap(icon, { if !e.sure { show(e) } else if calls { call(e) } else { copy(e) } }) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(FolderWords.label(e)).voice(.small, Ink.soft)
                    Text(e.value).voice(.strong)
                    if e.sure { Text(copied == e.id ? "Copied" : calls ? "Tap to call" : "Tap to copy").voice(.small, Ink.faint) }
                }
            }
            .accessibilityHint(e.sure ? "" : "Opens its mail")
            doubt(e)
        }
    }
    private func copy(_ e: FolderEntry) {
        UIPasteboard.general.string = e.value
        copied = e.id
        AccessibilityNotification.Announcement("Copied").post()
    }
    /// iOS asks before it calls. Where nothing can call, the number is copied.
    private func call(_ e: FolderEntry) {
        let number = e.value.filter { $0.isASCII && $0.isNumber || $0 == "+" }
        guard let u = URL(string: "tel:\(number)") else { return copy(e) }
        browse(u) { if !$0 { copy(e) } }
    }

    private func entry(_ e: FolderEntry) -> some View {
        let now = state.changed(e), ink = now == nil ? Ink.text : Ink.soft
        return VStack(alignment: .leading, spacing: 0) {
            tap("chevron.right", { show(e) }) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(FolderWords.day(e.at)).voice(.small, Ink.soft)
                    Text(e.words.isBlank ? FolderWords.label(e) : e.words).voice(.strong, ink)
                    value(e, over: now != nil, ink)
                    if let now { Text("Now: \(e.kind == .step ? now.words : FolderState.shown(now))").voice(.small, Ink.soft) }
                }
            }
            .accessibilityHint("Opens its mail")
            doubt(e)
        }
    }
    @ViewBuilder private func value(_ e: FolderEntry, over: Bool, _ ink: Color) -> some View {
        if e.kind == .step {
            if let d = FolderCheck.date(e.due) { Text("By \(d.full)").voice(.body, ink) }
        } else if !e.value.isEmpty {
            let v = FolderState.shown(e)
            Text(v).strikethrough(over).voice(.body, ink).accessibilityLabel(over ? "No longer: \(v)" : v)
        }
    }

    /// What is wrong with a doubtful entry, what to do about it, and the person's word that it is right.
    @ViewBuilder private func doubt(_ e: FolderEntry) -> some View {
        if !e.sure {
            VStack(alignment: .leading, spacing: 3) {
                Text(e.doubt == .new ? "New. Check it" : "Compare").voice(.smallStrong, Ink.amberText)
                Text(advice(e)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Button("This is right") { if let folder { desk.confirm(folder, e.id) } }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("This is right: \(e.words) \(FolderState.shown(e))")
            }
            .padding(.trailing, 8).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
    private func advice(_ e: FolderEntry) -> String {
        if e.doubt == .compare { return "It does not agree with its sentence in the mail." }
        guard let old = state.known(e) else { return "Anybody can ask for this in a mail. Ask them in a way you know." }
        return "Anybody can ask for this in a mail. Call them on the number from \(FolderWords.day(old.at)): \(old.value)"
    }

    private func waits(_ f: Folder, _ m: FolderMail) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            opens(m) { MailLines(mail: m, why: FolderWords.why(m)) }
            Pair {
                Button("Not this") { desk.decide(f, m.id, belongs: false) }.buttonStyle(OutlineButton()).accessibilityLabel("Not this: \(m.subject)")
                Button("Belongs here") { desk.decide(f, m.id, belongs: true) }.buttonStyle(OutlineButton()).accessibilityLabel("Belongs here: \(m.subject)")
            }
            .padding(.trailing, 8).padding(.bottom, 8)
        }
    }
}

/// The copy of a mail, at the sentence of an entry. Its links are words here and lead nowhere.
struct FolderMailPage: View {
    let place: FolderPlace
    @Environment(AppModel.self) private var app
    private struct Cut { var before: [String] = [], line = AttributedString(), after: [String] = [], found = true }
    @State private var mail: FolderMail?
    @State private var cut = Cut()
    private static let mark = "sentence"

    var body: some View {
        ScrollViewReader { reader in
            ScrollView {
                if let mail { VStack(alignment: .leading, spacing: 16) { head(mail); Rule(); text }.padding(16).frame(maxWidth: .infinity, alignment: .leading) }
            }
            // The place is there once the rows are laid out.
            .task(id: mail?.id) { if mail != nil, !place.quote.isEmpty, cut.found { try? await Task.sleep(for: .milliseconds(50)); reader.scrollTo(Self.mark, anchor: UnitPoint(x: 0, y: 0.25)) } }
        }
        .grounded().navigationTitle("Mail").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .onAppear(perform: load)
    }
    private func head(_ m: FolderMail) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(FolderWords.subject(m)).voice(.title).accessibilityAddTraits(.isHeader)
            Text(FolderWords.from(m)).voice(.strong)
            Text(m.sender).voice(.small, Ink.soft)
            Text(FolderWords.day(m.at)).voice(.small, Ink.soft)
            if m.place == .waits { Text(FolderWords.why(m)).voice(.small, Ink.amberText) }
            if !cut.found { Text("The sentence of this entry is not in the mail: \"\(place.quote)\"").voice(.body, Ink.amberText).padding(.top, 8) }
        }
    }
    private var text: some View {
        VStack(alignment: .leading, spacing: 12) {
            words(cut.before)
            if !cut.line.characters.isEmpty { Text(cut.line).voice(.body).id(Self.mark) }
            words(cut.after)
        }
        .textSelection(.enabled)
    }
    private func words(_ l: [String]) -> some View { ForEach(Array(l.enumerated()), id: \.offset) { Text($0.element).voice(.body) } }

    private func load() {
        guard let m = app.store.folder(place.folder)?.mails.first(where: { $0.id == place.mail }) else { return }
        cut = Self.cut(m.text, place.quote)
        mail = m
    }
    /// The text in three parts, so that the page can go to the one in the middle: the lines of the sentence, with the sentence marked.
    private static func cut(_ text: String, _ quote: String) -> Cut {
        if text.isBlank { return Cut(before: ["This mail has no text."]) }
        guard !quote.isEmpty else { return Cut(before: LongText.lines(text, 2_000)) }
        guard let at = FolderCheck.find(text, quote) else { return Cut(before: LongText.lines(text, 2_000), found: false) }
        let whole = text as NSString, lines = whole.lineRange(for: at)
        func part(_ from: Int, _ to: Int) -> String { whole.substring(with: NSRange(location: from, length: to - from)) }
        var mark = AttributedString(part(at.location, at.upperBound))
        mark.backgroundColor = Ink.amberFill; mark.inlinePresentationIntent = .stronglyEmphasized
        let line = AttributedString(part(lines.location, at.location)) + mark + AttributedString(part(at.upperBound, lines.upperBound).trimmingCharacters(in: .newlines))
        return Cut(before: LongText.lines(part(0, lines.location), 2_000), line: line, after: LongText.lines(part(lines.upperBound, whole.length), 2_000))
    }
}
