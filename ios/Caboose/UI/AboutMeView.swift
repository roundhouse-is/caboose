import SwiftData
import SwiftUI
import UniformTypeIdentifiers

/// What Caboose knows about the person, by what it is useful for. A tap opens one thing. See docs/design/about-me.md.
struct AboutMeView: View {
    @Environment(AppModel.self) private var app
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @Query(filter: #Predicate<Entry> { $0.kindName == "bill" }, sort: \Entry.created, order: .reverse) private var bills: [Entry]
    @Query private var places: [NotSuggested]
    @State private var sheet: Sheet?
    @State private var back: AboutUndo?
    @State private var open: AboutThing.ID?
    @State private var saves = false
    @State private var file = AboutFile(text: "")
    @State private var page: Page?
    @Environment(\.dynamicTypeSize) private var type
    /// Opened by a button, so that every row has the same arrow. The one of a link is fainter.
    private enum Page: Hashable, Identifiable { case topic(String), notForMe, payees, pack, memorySummary; var id: Self { self } }
    private enum Sheet: String, Identifiable { case add, menu, backup, words; var id: String { rawValue } }
    /// So many things of a topic stand on the page. The others are behind Show all.
    private static let shown = 3

    private var backupLine: String {
        if !app.backups.short.isEmpty { return app.backups.short }
        return app.backups.state.last.map { "Last backup \(AboutMe.day($0.at))" } ?? "Not backed up yet"
    }
    var body: some View {
        let all = memories.map(\.thing), top = Insights.top(all, now: .now), parts = AboutMe.parts(all.filter { $0.id != top?.id }), never = all.count(where: \.never), packing = AboutMe.packing(all), travel = AboutMe.topics[0].0
        List {
            VStack(alignment: .leading, spacing: 10) { Display(AboutMe.title, 44); Rule(heavy: true) }.padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            if app.settings.aboutOff { off } else if parts.isEmpty, top == nil, packing.isEmpty { nothing }
            if app.settings.mem.active, !app.settings.aboutOff {
                Text("Nowledge Mem is on, and chats read that instead of this page. A new fact is kept here or, when you allow it, in your Mem.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).plainRow().listRowSeparator(.hidden)
            }
            if let top, !app.settings.aboutOff { Section { fresh(top) } header: { PlainSectionHeader("New for you") } }
            // The way to Always pack stands under Travel, also when nothing else does.
            ForEach(packing.isEmpty || parts.contains { $0.topic == travel } ? parts : [(topic: travel, things: [])] + parts, id: \.topic) { p in
                // One more row takes the place of the way to it.
                let some = p.things.count <= Self.shown + 1 ? p.things : Array(p.things.prefix(Self.shown))
                Section {
                    ForEach(some) { t in AboutRow(thing: t) { open = t.id } }
                    if some.count < p.things.count {
                        Button { page = .topic(p.topic) } label: { AboutWay(title: "Show all \(p.things.count)", chevron: true) }.buttonStyle(.plain).accessibilityLabel("Show all \(p.things.count): \(AboutMe.name(p.topic))").plainRow()
                    }
                    if p.topic == travel, !packing.isEmpty { Button { page = .pack } label: { AboutWay(title: AboutMe.alwaysPack, line: Self.packed(packing), chevron: true) }.buttonStyle(.plain).plainRow() }
                } header: { PlainSectionHeader(AboutMe.name(p.topic)) }
            }
            Section {
                Button { sheet = .words } label: { AboutWay(title: "How Caboose talks to you", line: app.settings.instructions.split(separator: "\n").first.map(String.init) ?? "Nothing written yet", chevron: true) }.buttonStyle(.plain).plainRow()
                if never + places.count > 0 { Button { page = .notForMe } label: { AboutWay(title: NotForMe.notForMe, line: AboutMe.notForMe(things: never, places: places.count), chevron: true) }.buttonStyle(.plain).plainRow() }
                let payees = BillBook.payees(bills.compactMap { e in e.chat == nil ? nil : e.bill.map { (e, $0) } })
                if !payees.isEmpty { Button { page = .payees } label: { AboutWay(title: "Payees from your bills", line: "\(payees.count) kept, for a warning when an account changes", chevron: true) }.buttonStyle(.plain).plainRow() }
                Button { sheet = .backup } label: { AboutWay(title: "Stored on this\u{00A0}phone", line: backupLine, chevron: true) }.buttonStyle(.plain).plainRow()
                Button { page = .memorySummary } label: { AboutWay(title: "Memory summary and reset", line: app.memorySummary().aboutMeStatusLine, chevron: true) }.buttonStyle(.plain).plainRow()
            } header: { PlainSectionHeader("Also here") }
        }
        .aboutList("About me", $back).aboutThing($open, $back)
        .navigationDestination(item: $page) { p in
            switch p { case .topic(let t): AboutPart(topic: t); case .notForMe: NotForMePage(); case .payees: PayeesPage(); case .pack: AlwaysPackPage(); case .memorySummary: MemorySummaryPage() }
        }
        .toolbar {
            if !parts.isEmpty || top != nil || !packing.isEmpty, !app.settings.aboutOff { ToolbarItem(placement: .topBarTrailing) { Button("Add") { sheet = .add }.tint(Ink.text).accessibilityLabel("Add something about you") } }
            ToolbarItem(placement: .topBarTrailing) { Button("More for About me", systemImage: "ellipsis") { sheet = .menu }.tint(Ink.text) }
        }
        .task(id: "\(memories.count { $0.topic.isEmpty })\(app.settings.aboutOff)") { await app.about.sort() }
        .task { await app.countInsights() }
        .fileExporter(isPresented: $saves, document: file, contentType: .plainText, defaultFilename: "About me") { r in
            back = AboutUndo(said: (try? r.get()) == nil ? "It could not be saved there." : "Saved")
        }
        .sheet(item: $sheet) { s in
            switch s {
            case .add: AboutWrite(title: "What should Caboose know?") { t, _ in if !app.about.add(t) { back = AboutUndo(said: "That is here already.") } }
            case .menu: AboutMenu(all: all, save: { file = AboutFile(text: AboutMe.file(all)); saves = true }) {
                let old = app.about.delete(all.map(\.id))
                back = AboutUndo(said: "Everything in About me is deleted.") { app.about.back(old) }
            }
            case .backup: NavigationStack { BackupView().toolbar { close } }
            case .words: NavigationStack { InstructionsPage().toolbar { close } }
            }
        }
    }
    /// "Charger, ear plugs, tripod and 1 more".
    private static func packed(_ l: [AboutThing]) -> String {
        let some = l.prefix(shown).enumerated().map { i, m in let t = AboutUndo.short(m.text); return i == 0 ? t : t.prefix(1).lowercased() + t.dropFirst() }
        return some.joined(separator: ", ") + (l.count > shown ? " and \(l.count - shown) more" : "")
    }
    private var close: some ToolbarContent { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { sheet = nil }.tint(Ink.text) } }
    private var nothing: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Nothing here yet").voice(.strong).accessibilityAddTraits(.isHeader)
            Text("Tell Caboose what it should know about you, such as what you eat, where you live or how you like to travel.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Button("Tell Caboose something") { sheet = .add }.buttonStyle(MainButton())
            Text("It also keeps what you mention in chats, and counts what repeats in your trips and bills. You see all of it here.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .plainRow().listRowSeparator(.hidden)
    }
    /// The newest thing that was counted, until the person says something to it. It counts already, so nothing has to be done.
    private func fresh(_ m: AboutThing) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Button { open = m.id } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(oneLine(m.text)).voice(.title).fixedSize(horizontal: false, vertical: true)
                    if let c = Insights.counted(m) { Text(oneLine(c.line)).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    HStack(spacing: 10) {
                        Text(AboutMe.proof(m)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: "chevron.right").imageScale(.small).foregroundStyle(Ink.soft).accessibilityHidden(true)
                    }
                    .padding(.top, 4)
                }
                .multilineTextAlignment(.leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Opens what it was counted from")
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(spacing: 10))
            l {
                if type.isAccessibilitySize { keep(m) }
                Button(NotForMe.notForMe) {
                    let old = app.about.old([m.id])
                    app.about.set(m.id, .never)
                    back = AboutUndo(said: "\"\(AboutUndo.short(m.text))\" does not count and will not come back.") { app.about.back(old) }
                }
                .buttonStyle(OutlineButton())
                if !type.isAccessibilitySize { keep(m) }
            }
        }
        .padding(14).card().plainRow().listRowSeparator(.hidden)
    }
    private func keep(_ m: AboutThing) -> some View { Button("Keep") { app.about.hold(m.id) }.buttonStyle(OutlineButton()) }
    private var off: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("About me is off").voice(.strong).accessibilityAddTraits(.isHeader)
            Text("Nothing new is kept, and answers do not use what stands here.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Button("Turn it on") { app.settings.aboutOff = false }.buttonStyle(MainButton())
        }
        .plainRow().listRowSeparator(.hidden)
    }
}

/// What was just done, and what takes it back. A second one with the same words is another one.
struct AboutUndo: Equatable {
    let said: String, undo: (() -> Void)?
    private let id = UUID()
    init(said: String, undo: (() -> Void)? = nil) { self.said = said; self.undo = undo }
    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
    /// The sheet that goes at the same time moves the screen reader, which would cut off a plain announcement.
    func speak() {
        var words = AttributedString(said); words.accessibilitySpeechAnnouncementPriority = .high
        AccessibilityNotification.Announcement(words).post()
    }
    static func short(_ s: String) -> String { s.count <= 40 ? s : s.prefix(40).trimmingCharacters(in: .whitespaces) + "…" }
}

/// On a page of About me Undo waits until the person leaves the page, swipes it away or takes out the next thing. A line without it passes.
private struct AboutUndoing: ViewModifier {
    @Binding var back: AboutUndo?
    func body(content: Content) -> some View {
        content.passing { if let back { UndoBar(said: back.said, undo: back.undo.map { u in { u(); self.back = nil } }, gone: { self.back = nil }) } }
            .task(id: back) { if let back, back.undo == nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { self.back = nil } }
            .onChange(of: back) { back?.speak() }
            .onDisappear { back = nil }
    }
}
extension View {
    /// The sheet of one thing over the page it stands on. The page holds it, as its row can move while it is open.
    func aboutThing(_ open: Binding<UUID?>, _ back: Binding<AboutUndo?>) -> some View {
        sheet(isPresented: Binding { open.wrappedValue != nil } set: { if !$0 { open.wrappedValue = nil } }) { if let id = open.wrappedValue { AboutThingSheet(id: id, back: back) } }
    }
}
/// The line for a thing of About me that was opened elsewhere, for its time.
struct AboutSaid: View {
    @Binding var back: AboutUndo?
    var body: some View {
        VStack(spacing: 0) { if let back { UndoBar(said: back.said, undo: back.undo.map { u in { u(); self.back = nil } }, gone: { self.back = nil }) } }
            .task(id: back) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
            .onChange(of: back) { back?.speak() }
            // Coming back to the page would begin its time anew.
            .onDisappear { back = nil }
    }
}
private extension View {
    func aboutList(_ title: String, _ back: Binding<AboutUndo?>) -> some View {
        listStyle(.plain).scrollContentBackground(.hidden).groundedFlush().modifier(AboutUndoing(back: back))
            .navigationTitle(title).toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
    }
}

/// An amount and its currency stay on one line. Only on the screen: what goes along keeps its plain words.
private func oneLine(_ s: String) -> String { s.replacing(/([0-9]) ([A-Z]{3})\b/) { "\($0.output.1)\u{00A0}\($0.output.2)" } }

/// One thing: its words, where it comes from, and a mark when it counts always. A tap opens it.
struct AboutRow: View {
    let thing: AboutThing, open: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let big = type.isAccessibilitySize
        Button(action: open) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(oneLine(thing.text)).voice(.strong).lineLimit(big ? 6 : 3).multilineTextAlignment(.leading)
                    Text(AboutMe.proof(thing)).voice(.small, Ink.soft).multilineTextAlignment(.leading)
                    if big { mark.padding(.top, 4) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if !big { mark }
                Image(systemName: "chevron.right").imageScale(.small).foregroundStyle(Ink.soft).accessibilityHidden(true)
            }
            .frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain).plainRow()
    }
    @ViewBuilder private var mark: some View {
        if thing.pinned { Text(AboutMe.Lever.always.rawValue).voice(.smallStrong, Ink.amberText).fixedSize().padding(.horizontal, 6).padding(.vertical, 2).overlay { RoundedRectangle(cornerRadius: 4).strokeBorder(Ink.amberText, lineWidth: 2) } }
    }
}

/// A row that leads somewhere else.
private struct AboutWay: View {
    let title: String
    var line = "", chevron = false, whole = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text(title).voice(.strong).multilineTextAlignment(.leading)
                if !line.isEmpty { Text(line).voice(.small, Ink.soft).lineLimit(whole ? nil : type.isAccessibilitySize ? 4 : 2).multilineTextAlignment(.leading) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if chevron { Image(systemName: "chevron.right").imageScale(.small).foregroundStyle(Ink.soft).accessibilityHidden(true) }
        }
        .frame(minHeight: 48).contentShape(.rect)
    }
}

/// All things of one topic.
private struct AboutPart: View {
    let topic: String
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @State private var back: AboutUndo?
    @State private var open: AboutThing.ID?
    var body: some View {
        List {
            VStack(alignment: .leading, spacing: 10) { Display(AboutMe.name(topic), 44); Rule(heavy: true) }.padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            ForEach(AboutMe.parts(memories.map(\.thing)).first { $0.topic == topic }?.things ?? []) { t in AboutRow(thing: t) { open = t.id } }
        }
        .aboutList(AboutMe.name(topic), $back).aboutThing($open, $back)
    }
}

/// What is on the packing list of each trip.
private struct AlwaysPackPage: View {
    @Environment(AppModel.self) private var app
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @State private var back: AboutUndo?
    @State private var open: AboutThing.ID?
    @State private var adding = false
    var body: some View {
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display(AboutMe.alwaysPack, 44); Rule(heavy: true)
                Text("These are on the packing list of your trips.").voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            ForEach(AboutMe.packing(memories.map(\.thing))) { t in AboutRow(thing: t) { open = t.id } }
        }
        .aboutList(AboutMe.alwaysPack, $back).aboutThing($open, $back)
        .toolbar { if !app.settings.aboutOff { ToolbarItem(placement: .topBarTrailing) { Button("Add") { adding = true }.tint(Ink.text).accessibilityLabel("Add to Always pack") } } }
        .sheet(isPresented: $adding) { PackWrite(title: "What do you want to pack?") { t, _ in for l in PackData.lines(t) { _ = app.about.pack(l) } } }
    }
}

private struct NotForMePage: View {
    @Environment(AppModel.self) private var app
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @Query(sort: [SortDescriptor(\NotSuggested.at, order: .reverse), SortDescriptor(\NotSuggested.number, order: .reverse)]) private var places: [NotSuggested]
    @State private var back: AboutUndo?
    var body: some View {
        let things = memories.map(\.thing).filter(\.never).sorted { ($0.neverAt ?? $0.created) > ($1.neverAt ?? $1.created) }
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display(NotForMe.notForMe, 44); Rule(heavy: true)
                Text(things.isEmpty && places.isEmpty ? "Nothing is turned down." : "Caboose does not use these and does not bring them up again.").voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            if !things.isEmpty {
                Section { ForEach(things) { t in
                    row(t.text, ["Since \(AboutMe.day(t.neverAt ?? t.created))"], "Use again") {
                        let old = app.about.old([t.id])
                        app.about.set(t.id, .fits)
                        back = AboutUndo(said: "\"\(AboutUndo.short(t.text))\" counts again when it fits.") { app.about.back(old) }
                    }
                } } header: { PlainSectionHeader("Things") }
            }
            if !places.isEmpty {
                Section { ForEach(places) { p in
                    row(p.name, [p.address, p.reason], NotForMe.suggestAgain) {
                        let place = p.place, undo = NotSuggestedStore(context: app.store.context).remove(place)
                        back = AboutUndo(said: NotForMe.againNote(place.name), undo: undo)
                    }
                } } header: { PlainSectionHeader("Places") }
            }
        }
        .aboutList(NotForMe.notForMe, $back)
    }
    private func row(_ name: String, _ lines: [String], _ action: String, _ act: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(name).voice(.strong).fixedSize(horizontal: false, vertical: true)
            ForEach(lines.filter { !$0.isBlank }, id: \.self) { Text($0).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            Button(action, action: act).buttonStyle(WordButton()).frame(minHeight: 44).accessibilityLabel("\(action): \(name)")
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 6).plainRow()
    }
}

private struct PayeesPage: View {
    @Environment(AppModel.self) private var app
    @Query(filter: #Predicate<Entry> { $0.kindName == "bill" }, sort: \Entry.created, order: .reverse) private var bills: [Entry]
    @State private var back: AboutUndo?
    @State private var open: BillBook.Payee?
    var body: some View {
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display("Payees from your bills", 34); Rule(heavy: true)
                Text("Payees and accounts you chose to keep from bills, to warn you when an account changes. This list is never sent to your server.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            ForEach(BillBook.payees(bills.compactMap { e in e.chat == nil ? nil : e.bill.map { (e, $0) } })) { p in
                Button { open = p } label: { AboutWay(title: p.name, line: "\(PaymentPicture.spaced(p.account))\n\(Self.last(p))", chevron: true, whole: true) }.buttonStyle(.plain).accessibilityHint("Opens it").plainRow()
                    // The swipe alone takes nothing out.
                    .swipeActions(allowsFullSwipe: false) { Button("Take it out", systemImage: "trash") { takeOut(p) }.tint(Ink.button) }
            }
        }
        .aboutList("Payees from your bills", $back)
        .sheet(item: $open) { p in
            SheetPage(title: "") {
                Text(p.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 4) { Text(PaymentPicture.spaced(p.account)).voice(.body); Text(Self.last(p)).voice(.small, Ink.soft) }.fixedSize(horizontal: false, vertical: true)
                Text("Caboose warns you when a bill from them names another account. If you take it out, the warning stops. Your bills stay where they are.").voice(.body).fixedSize(horizontal: false, vertical: true)
                Button("Take it out") { open = nil; takeOut(p) }.buttonStyle(OutlineButton())
            }
        }
    }
    private static func last(_ p: BillBook.Payee) -> String { "\(p.bills == 1 ? "1 bill" : "\(p.bills) bills"), last on \(p.last.formatted(.dateTime.day().month(.wide).year()))" }
    private func takeOut(_ p: BillBook.Payee) {
        let book = BillBook(store: app.store), old = book.forget(p)
        back = AboutUndo(said: "Taken out: \(AboutUndo.short(p.name))") { book.back(old) }
    }
}

/// One thing: where it comes from, how much it counts, Change and Delete. What was done is said on the page, with Undo.
private struct AboutThingSheet: View {
    let id: UUID
    @Binding var back: AboutUndo?
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @State private var changes = false

    var body: some View {
        let all = memories.map(\.thing)
        SheetPage(title: "") {
            if let m = all.first(where: { $0.id == id }) {
                Text(oneLine(m.text)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                from(m)
                VStack(alignment: .leading, spacing: 8) {
                    Text(AboutMe.packs(m) ? "When is it on the list?" : "How much does it count?").voice(.strong).accessibilityAddTraits(.isHeader)
                    levers(m)
                    Text(says(m, all)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(spacing: 10))
                l {
                    Button("Change") { changes = true }.buttonStyle(OutlineButton())
                    Button("Take it out") {
                        let old = app.about.delete([m.id])
                        back = AboutUndo(said: "Taken out: \(AboutUndo.short(m.text))") { app.about.back(old) }
                        dismiss()
                    }.buttonStyle(OutlineButton())
                }
                .sheet(isPresented: $changes) {
                    if AboutMe.packs(m) { PackWrite(title: "What is right?", text: m.text, button: "Save") { t, _ in
                        let old = app.about.old([m.id])
                        app.about.change(m.id, PackData.lines(t).first ?? m.text, topic: AboutMe.pack)
                        back = AboutUndo(said: "Changed") { app.about.back(old) }
                        dismiss()
                    } } else { AboutWrite(title: "What is right?", text: m.text, topic: AboutMe.topic(m.topic).isEmpty ? AboutMe.other : m.topic) { t, topic in
                        let old = app.about.old([m.id])
                        app.about.change(m.id, t, topic: topic)
                        back = AboutUndo(said: "Changed") { app.about.back(old) }
                        dismiss()
                    } }
                }
            }
        }
    }
    @ViewBuilder private func from(_ m: AboutThing) -> some View {
        if m.found { CountedFrom(thing: m) { f in if let id = f.folder { dismiss(); _ = router.open(folder: id, at: (Insights.kind(m.key) == Insights.price ? FolderSpot.bill : "booking:") + "\(f.entry)") } } } else if let c = m.chat, let chat = try? app.store.context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.id == c })).first {
            Button { dismiss(); router.open(chat) } label: {
                AboutWay(title: AboutMe.proof(m), line: ChatListRules.displayTitle(chat.title, explain: ExplainChats.of(c, app.links) != nil, locked: app.lock.lockedFolder(for: c, store: app.store, links: app.links) != nil), chevron: true)
                    .padding(.horizontal, 14).padding(.vertical, 6).card()
            }
            .buttonStyle(.plain).accessibilityHint("Opens the chat")
        } else {
            Text(AboutMe.proof(m) + (m.chat == nil ? "" : ". The chat is no longer here.")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
    }
    private func says(_ m: AboutThing, _ all: [AboutThing]) -> String {
        let l = AboutMe.lever(m), room = app.budget.memories, tells = app.tells || app.list == nil
        if AboutMe.packs(m) { return app.settings.aboutOff ? "About me is off, so it is on no list." : AboutMe.packs(l) }
        if app.settings.aboutOff { return "About me is off, so nothing goes along." }
        if app.settings.mem.active, l != .never { return "Nowledge Mem is on, and chats read that instead." }
        return AboutMe.does(l, tells: tells, room: room, out: !AboutMe.start(all, room: room, tells: tells).contains { $0.id == m.id })
    }
    /// The three words side by side, or one under the other where they do not fit. They stay one control, as the choice is one.
    private func levers(_ m: AboutThing) -> some View {
        let big = type.isAccessibilitySize, l = big ? AnyLayout(VStackLayout(spacing: 0)) : AnyLayout(HStackLayout(spacing: 0)), now = AboutMe.lever(m), shape = RoundedRectangle(cornerRadius: big ? 20 : 25, style: .circular)
        return l {
            ForEach(AboutMe.Lever.allCases) { o in
                if big, o != .always { Rule() }
                Button { if o != now { pick(m, o) } } label: {
                    Text(o.rawValue).voice(.smallStrong, o == now ? Ink.ground : Ink.text).lineLimit(big ? 2 : 1).minimumScaleFactor(big ? 1 : 0.8).padding(.horizontal, 6).padding(.vertical, 8)
                        .frame(maxWidth: .infinity, minHeight: 46).background(o == now ? Ink.text : .clear).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityAddTraits(o == now ? .isSelected : [])
            }
        }
        .clipShape(shape).overlay { shape.strokeBorder(Ink.text, lineWidth: 2) }
    }
    private func pick(_ m: AboutThing, _ l: AboutMe.Lever) {
        let old = app.about.old([m.id]), name = "\"\(AboutUndo.short(m.text))\""
        app.about.set(m.id, l)
        back = AboutUndo(said: name + (AboutMe.packs(m) ? (l == .never ? " is on no list." : l == .always ? " is on every list." : " waits under Maybe for this trip.") : l == .never ? " does not count and will not come back." : l == .always ? " counts always." : " counts when it fits.")) { app.about.back(old) }
        if l == .never { dismiss() }
    }
}

/// What a thing was counted from: the sums, then each ticket or bill. A tap opens its folder.
private struct CountedFrom: View {
    let thing: AboutThing, open: (Insights.From) -> Void
    @State private var whole = false
    @Environment(\.dynamicTypeSize) private var type
    private static let shown = 3
    private func day(_ f: Insights.From) -> String { FolderCheck.date(f.day).map { d in "\(d.full.prefix(3)) \(d.day) \(d.short.split(separator: " ")[1].prefix(3)) \(d.year)" } ?? f.day }
    var body: some View {
        if let c = Insights.counted(thing) {
            Text(oneLine(c.line)).voice(.body).fixedSize(horizontal: false, vertical: true)
            if !c.until.isEmpty { Text("Counted until \(c.day).").voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !c.groups.isEmpty {
                VStack(spacing: 0) {
                    ForEach(c.groups, id: \.self) { g in
                        if g != c.groups.first { Rule() }
                        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(spacing: 12))
                        l { Text(g.name).voice(.body).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading); Text(g.sum).voice(.strong).fixedSize(horizontal: false, vertical: true) }
                            .padding(.horizontal, 14).padding(.vertical, 12).accessibilityElement(children: .combine)
                    }
                }
                .card()
            }
            if !c.from.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(c.proof).voice(.strong).accessibilityAddTraits(.isHeader)
                    VStack(spacing: 0) {
                        // One more row takes the place of the way to it.
                        let some = whole || c.from.count <= Self.shown + 1 ? c.from : Array(c.from.prefix(Self.shown))
                        ForEach(Array(some.enumerated()), id: \.offset) { i, f in
                            if i > 0 { Rule() }
                            let row = AboutWay(title: [day(f), oneLine(f.sum)].filter { !$0.isEmpty }.joined(separator: ", "), line: [f.name, f.note].filter { !$0.isEmpty }.joined(separator: ". "), chevron: f.folder != nil).padding(.horizontal, 14).padding(.vertical, 10)
                            if f.folder == nil { row } else { Button { open(f) } label: { row }.buttonStyle(.plain).accessibilityHint("Opens the folder") }
                        }
                        if some.count < c.from.count { Rule(); Button { whole = true } label: { AboutWay(title: "Show \(c.from.count - some.count) more", chevron: true).padding(.horizontal, 14).padding(.vertical, 10) }.buttonStyle(.plain) }
                    }
                    .card()
                    Text(Insights.note(thing.key)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
        } else { Text(AboutMe.proof(thing)).voice(.small, Ink.soft) }
    }
}

/// Under an answer: what of About me went along with its question. The words open the list, and each thing opens as on the page.
struct FromAboutMe: View {
    let end: String, chat: ChatModel
    var body: some View {
        // Most answers have none, and they read nothing more.
        if end.contains("Also known: ") { WentAlong(end: end, chat: chat) }
    }
}
private struct WentAlong: View {
    let end: String
    /// What was done is said over the box of the chat, as this line can be out of sight.
    @Bindable var chat: ChatModel
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @State private var lists = false
    @State private var picked: UUID?
    @State private var open: UUID?
    var body: some View {
        let sent = AboutMe.sent(memories.map(\.thing), end)
        if !sent.isEmpty || open != nil {
            VStack(alignment: .leading, spacing: 0) {
                if !sent.isEmpty {
                    Button { lists = true } label: { Text(AboutMe.sentLine(sent.count)).underline().voice(.small, Ink.soft).multilineTextAlignment(.leading).frame(minHeight: 44).contentShape(.rect) }
                        .buttonStyle(.plain).accessibilityHint("Shows what went along")
                }
            }
            .sheet(isPresented: $lists, onDismiss: { open = picked; picked = nil }) {
                SheetPage(title: "") {
                    Text("From About me").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                    Text("\(sent.count == 1 ? "This" : "These") went to your server with your question. Open one to change it.").voice(.body).fixedSize(horizontal: false, vertical: true)
                    VStack(spacing: 0) { ForEach(sent) { t in if t.id != sent.first?.id { Rule() }; AboutRow(thing: t) { picked = t.id; lists = false }.padding(.horizontal, 14).padding(.vertical, 10) } }.card()
                }
            }
            .aboutThing($open, $chat.aboutBack)
        }
    }
}

/// Where a thing is written or changed. With `topic` it can also move to another part of the page.
private struct AboutWrite: View {
    let title: String
    @State var text = ""
    @State var topic: String?
    let save: (String, String) -> Void
    @FocusState private var typing: Bool
    @Environment(\.dismiss) private var dismiss
    init(title: String, text: String = "", topic: String? = nil, save: @escaping (String, String) -> Void) { self.title = title; _text = State(initialValue: text); _topic = State(initialValue: topic); self.save = save }
    var body: some View {
        SheetPage(title: "") {
            Text(title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            TextField(title, text: $text, prompt: Text(""), axis: .vertical).voice(.body).lineLimit(2...8).focused($typing).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(typing ? Ink.text : Ink.edge)
            if topic != nil {
                Text("Topic").voice(.strong)
                Wrap(gap: 8) { ForEach(AboutMe.topics, id: \.0) { t in Chip(text: t.1, on: topic == t.0) { topic = t.0 } } }
            } else {
                Text("One thing at a time, such as \"I eat no meat\".").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Button("Save") { dismiss(); save(text, topic ?? "") }.buttonStyle(MainButton()).disabled(text.isBlank)
        }
        .onAppear { typing = true }
    }
}

/// What Caboose may keep, and what can be done with all of it.
private struct AboutMenu: View {
    let all: [AboutThing], save: () -> Void, delete: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var sure = false
    var body: some View {
        SheetPage(title: "") {
            Text("What Caboose may keep").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) {
                pick(!app.settings.aboutOff && app.settings.aboutCount, "Chats, trips and bills", "Keeps what you mention about yourself, and counts what repeats in your trips and bills. The counting happens on this phone, and nothing is sent for it.") { count(true) }
                pick(!app.settings.aboutOff && !app.settings.aboutCount, "Only what comes up in chats", "Counts nothing. What was counted from trips and bills goes, except what you set to Always.") { count(false) }
                pick(app.settings.aboutOff, "Nothing", "Nothing new is kept and nothing is used. What is here stays until you take it out.") { app.settings.aboutOff = true }
            }
            if !all.isEmpty {
                VStack(spacing: 10) {
                    Button("Save as a file") { dismiss(); save() }.buttonStyle(OutlineButton())
                    Button("Delete everything") { sure = true }.buttonStyle(WordButton()).frame(minHeight: 44)
                }
            }
        }
        .choices($sure, all.count == 1 ? "Delete the one thing here?" : "Delete all \(all.count) things?", note: "What you turned down goes too, so it could come back. Your chats stay.") { [Choice(label: "Delete", red: true) { dismiss(); delete() }] }
    }
    private func count(_ on: Bool) { app.settings.aboutOff = false; Task { await app.countInsights(on: on) } }
    private func pick(_ on: Bool, _ name: String, _ line: String, act: @escaping () -> Void) -> some View {
        Button { if !on { act() } } label: {
            HStack(spacing: 12) {
                Image(systemName: on ? "largecircle.fill.circle" : "circle").foregroundStyle(on ? Ink.text : Ink.soft).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) { Text(name).voice(.strong); Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 8).frame(minHeight: 60).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct AboutFile: FileDocument {
    static let readableContentTypes = [UTType.plainText]
    let text: String
    init(text: String) { self.text = text }
    init(configuration: ReadConfiguration) { text = "" }
    func fileWrapper(configuration: WriteConfiguration) -> FileWrapper { FileWrapper(regularFileWithContents: Data(text.utf8)) }
}
