import SwiftData
import SwiftUI

/// A page of Your people behind its list: the page of a person, what was done with them, their private notes with all that was asked from them, or
/// everybody who is put away.
nonisolated struct PeoplePlace: Hashable { enum What: Hashable { case person(Int), done(Int), away, secret(Int), asked(Int) }; let folder: UUID, what: What }

/// What a sheet of Your people is for: the entry or the person `id`, 0 for the list.
struct PeopleAsk: Identifiable, Equatable {
    enum What { case person, edit, contacts, calendar, whoDate, whoNote, note, date, next, owe, allergy, like, line, change, secretNew, secret, secretChange }
    let what: What; var id = 0
}

/// The rows of the list of Your people, drawn from its recipe.
struct PeopleRows: View {
    let folder: Folder, part: RecipeParts.Part, book: People.Book, find: String
    let ask: (PeopleAsk.What) -> Void
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var calendar: [PeopleTake.Found] = []
    private func rows(_ l: [People.Row]) -> some View {
        ForEach(l) { r in GoRow(title: r.title, line: [r.line, r.extra].filter { !$0.isEmpty }.joined(separator: "\n")) { router.path.append(.people(PeoplePlace(folder: folder.id, what: .person(r.id)))) }.plainRow() }
    }
    var body: some View {
        switch part {
        case .empty:
            VStack(alignment: .leading, spacing: 14) {
                Text("Nobody here yet").voice(.title).accessibilityAddTraits(.isHeader)
                Text("Keep what you want to remember about the people in your life: names of their children, birthdays, what to ask next time.").voice(.body)
                if folder.state == .kept { Button("Add a person") { ask(.person) }.buttonStyle(MainButton())
                    VStack(alignment: .leading, spacing: 0) {
                        FolderAddRow(r: .contacts, note: FolderAdd.contacts.note) { ask(.contacts) }
                        Rule()
                        FolderAddRow(r: .birthdays, note: FolderAdd.birthdays.note) { ask(.calendar) }
                    }
                    .padding(.horizontal, 14).card()
                }
                Text("What you write in Your people is kept on your phone. When you ask from that folder, name it in a chat, or the assistant looks into it, your server gets what is written there. People you put away are left out. Only a backup that you lock with a passphrase contains Your people.").voice(.small, Ink.soft)
            }
            .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).padding(.top, 12).plainRow().listRowSeparator(.hidden)
        case .coming(let l) where find.isBlank: BillsHead("Coming up"); rows(l)
        case .everybody(let l, let away) where find.isBlank:
            let left = folder.told.leftOut, new = PeopleTake.fresh(calendar, book).filter { !left.contains($0.id) }
            if folder.state == .kept, !l.isEmpty, !new.isEmpty { CalendarOffer(new: new, no: { app.folders.work.leaveOut(folder, Set(new.map(\.id))) }, choose: { ask(.calendar) }).plainRow().listRowSeparator(.hidden) }
            if !l.isEmpty { BillsHead("A to Z", "\(l.count)").task { calendar = await CalendarOffer.found() }; rows(l) }
            if away > 0 { GoRow(title: "Put away", line: "\(away)") { router.path.append(.people(PeoplePlace(folder: folder.id, what: .away))) }.padding(.top, 18).plainRow() }
        case .everybody:
            let found = book.find(find)
            if found.isEmpty { Text("Nobody fits \u{201C}\(find.trimmingCharacters(in: .whitespaces))\u{201D}.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true).plainRow().listRowSeparator(.hidden) } else { rows(found) }
        default: EmptyView()
        }
    }
}

/// The field that finds somebody, on a list that is long or has somebody put away.
struct PeopleFind: View {
    let book: People.Book
    @Binding var text: String
    var body: some View {
        if book.people.count > People.many || !book.away.isEmpty || !text.isEmpty {
            HStack(spacing: 8) {
                TextField("Find someone", text: $text, prompt: Text("Find someone").foregroundStyle(Ink.faint)).voice(.body).submitLabel(.done).autocorrectionDisabled()
                    .accessibilityLabel("Find someone by name, or by what you wrote")
                if !text.isEmpty { Button("Clear", systemImage: "xmark.circle.fill") { text = "" }.labelStyle(.iconOnly).foregroundStyle(Ink.soft).buttonStyle(.plain).frame(minWidth: 44, minHeight: 44).contentShape(.rect) }
            }
            .padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 48).card(Ink.edge).padding(.top, 8).plainRow().listRowSeparator(.hidden)
        }
    }
}

/// Something to tick off. The box ticks it, the words open it.
private struct TickRow: View {
    let row: People.Row, done: Bool, open: Bool
    let tick: () -> Void, tap: () -> Void
    @ScaledMetric(relativeTo: .body) private var box: CGFloat = 24
    var body: some View {
        HStack(spacing: 4) {
            if open {
                Button(action: tick) { Image(systemName: done ? "checkmark.square.fill" : "square").font(.system(size: min(box, 44))).foregroundStyle(Ink.text).frame(minWidth: 44, minHeight: 48).contentShape(.rect) }
                    .buttonStyle(.plain).accessibilityLabel("Done: \(row.title)").accessibilityValue(done ? "On" : "Off").accessibilityAddTraits(.isToggle)
            }
            Button(action: tap) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(row.title).voice(.strong)
                    if !row.line.isEmpty { Text(BillWords.days(row.line)).voice(.small, Ink.soft) }
                }
                .fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .combine)
        }
        .plainRow()
    }
}

/// The page of one person, of what was done with them, or of everybody who is put away.
struct PeoplePage: View {
    let place: PeoplePlace
    @Query private var found: [Folder]
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var ask: PeopleAsk?
    @State private var adding = false
    @State private var more = false
    @State private var back: Back?
    private struct Back: Identifiable { let id = UUID(), said: String, undo: () -> Void }
    init(place: PeoplePlace) { self.place = place; let id = place.folder; _found = Query(filter: #Predicate { $0.id == id }) }

    private var folder: Folder? { found.first }
    private var open: Bool { folder?.state == .kept }
    private var id: Int { switch place.what { case .person(let n), .done(let n), .secret(let n), .asked(let n): n; case .away: 0 } }
    private var isSecret: Bool { if case .secret = place.what { true } else { false } }
    private var asking: FolderAsking { router.asking(place.folder, secret: isSecret ? id : 0) }
    private func boxed(_ p: People.Person?) -> Bool { open && p != nil && !isDone && (app.list == nil || !app.model(.chat).isEmpty) }

    @ViewBuilder var body: some View {
        if case .asked(let n) = place.what { FolderWorkAll(router.asking(place.folder, secret: n)) }
        else if isSecret { page.underLock(page: true, notes: People.Book(folder?.entries ?? [], today: Day(.now, .current)).person(id)?.name ?? "") }
        else { page }
    }
    @ViewBuilder private var page: some View {
        let book = People.Book(folder?.entries ?? [], today: Day(.now, .current)), p = book.person(id)
        VStack(spacing: 0) {
            // A list keeps its rows for a screen reader also when it is hidden, so while the lock is shut there is none.
            if isSecret, app.lock.shutNow { Spacer() } else { List {
                switch place.what {
                case .away:
                    Text("They are off the list, out of Coming up and out of your chats.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 8).plainRow().listRowSeparator(.hidden)
                    ForEach(book.away) { x in GoRow(title: x.name, line: x.role) { router.path.append(.people(PeoplePlace(folder: place.folder, what: .person(x.id)))) }.plainRow() }
                case .done:
                    ForEach(p?.done ?? []) { e in tickRow(People.Row(id: e.id, title: e.words, line: book.ticked(e)), true) }
                case .person: if let p { person(book.page(p), p, book) }
                case .secret: if let p { notes(p, book) }
                case .asked: EmptyView()
                }
            }
            .listStyle(.plain).scrollContentBackground(.hidden).cutAbove(box: boxed(p)).grounded(over: boxed(p))
            .passing { if let b = back { UndoBar(said: b.said, undo: { b.undo(); back = nil }, gone: { back = nil }) } } }
        }
        .modifier(FolderWorkHost(asking: asking, name: p.map { isSecret ? "Private, \(book.short($0))" : $0.name } ?? folder?.shown ?? People.name, box: boxed(p), person: id))
        .navigationTitle(title(p, book)).toolbarTitleDisplayMode(.inline)
        .toolbar {
            if open, let p, !isDone, !isSecret {
                if !p.away { ToolbarItem(placement: .topBarTrailing) { Button("Add") { adding = true }.tint(Ink.text) } }
                ToolbarItem(placement: .topBarTrailing) { Button("More for \(p.name)", systemImage: "ellipsis") { more = true }.tint(Ink.text) }
            }
        }
        .toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
        .background { Color.clear.choices($more, p?.name ?? "") { p.map(choices) ?? [] } }
        .modifier(PeopleSheets(folder: folder, book: book, ask: $ask, say: say))
        .sheet(isPresented: $adding) { if let p { PeopleAdd(title: "Add to \(p.name)", rows: FolderAdd.rows(kind: Folder.people, page: .person, state: .kept, locked: false, mail: false)) { r in
            switch r { case .next: ask = PeopleAsk(what: .next, id: p.id); case .owe: ask = PeopleAsk(what: .owe, id: p.id); case .close: ask = PeopleAsk(what: .person, id: p.id); case .date: ask = PeopleAsk(what: .date, id: p.id); case .allergy: ask = PeopleAsk(what: .allergy, id: p.id); default: ask = PeopleAsk(what: .like, id: p.id) }
        } } }
        // The page of somebody who was taken out has nothing left to show, and neither has an empty list.
        .onChange(of: empty(book), initial: true) { _, none in if none { router.path.removeAll { $0 == .people(place) } } }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
    }
    private var isDone: Bool { if case .done = place.what { true } else { false } }
    private func empty(_ b: People.Book) -> Bool { switch place.what { case .away: b.away.isEmpty; case .person: b.person(id) == nil; case .secret, .asked: b.person(id)?.away != false; case .done: b.person(id)?.done.isEmpty != false } }
    private func title(_ p: People.Person?, _ b: People.Book) -> String { switch place.what { case .away: "Put away"; case .done: "Done"; case .person: p?.name ?? People.name; case .secret, .asked: p.map { "Private, \(b.short($0))" } ?? People.name } }
    private func say(_ said: String, _ undo: @escaping () -> Void) { back = Back(said: said, undo: undo); AccessibilityNotification.Announcement(said).post() }

    private func tickRow(_ r: People.Row, _ done: Bool) -> some View {
        TickRow(row: r, done: done, open: open, tick: {
            guard let folder, let was = app.folders.work.tickPeople(folder, r.id, !done) else { return }
            say(done ? "Open again" : "Done") { app.folders.work.undoPeople(folder, was) }
        }) { ask = PeopleAsk(what: .line, id: r.id) }
    }
    @ViewBuilder private func person(_ page: People.Page, _ p: People.Person, _ book: People.Book) -> some View {
        if !page.role.isEmpty { Text(page.role).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.top, 8).plainRow().listRowSeparator(.hidden) }
        if let m = page.moment {
            Button { ask = PeopleAsk(what: .line, id: m.id) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(m.title).voice(.title); Text(BillWords.days(m.line)).voice(.body)
                    if !m.extra.isEmpty { Text(BillWords.days(m.extra)).voice(.small, Ink.soft) }
                }
                .fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.text).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .combine).padding(.top, 8).plainRow().listRowSeparator(.hidden)
        }
        ForEach(page.parts, id: \.head) { part in
            if !part.head.isEmpty { BillsHead(part.head) }
            ForEach(part.rows) { r in
                if part.ticks { tickRow(r, false) }
                else { GoRow(title: r.title, line: r.line) { if r.id == 0 { router.path.append(.people(PeoplePlace(folder: place.folder, what: .done(p.id)))) } else { ask = PeopleAsk(what: .line, id: r.id) } }.padding(.top, part.head.isEmpty ? 18 : 0).plainRow() }
            }
        }
        if p.all.allSatisfy({ $0.id == p.id || $0.id == p.birthday?.id }) {
            Text("Nothing else is written here yet.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 14).plainRow().listRowSeparator(.hidden)
            if open, !p.away {
                if p.birthday == nil { GoRow(title: "Birthday", line: "The day, with or without the year") { ask = PeopleAsk(what: .edit, id: p.id) }.plainRow() }
                ForEach([(FolderAdd.next, PeopleAsk.What.next), (.close, .person), (.date, .date), (.allergy, .allergy), (.like, .like)], id: \.0) { r, what in GoRow(title: r.label, line: r.note) { ask = PeopleAsk(what: what, id: p.id) }.plainRow() }
            }
        }
        // It is there for everybody, so that it does not tell of whom something is written.
        if p.away { Text("Private notes are hidden while \(p.name) is put away.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 18).plainRow().listRowSeparator(.hidden) }
        else { GoRow(title: PrivateNotes.name, line: app.lock.isEnabled ? "Behind your screen lock" : "Not locked now") { router.path.append(.people(PeoplePlace(folder: place.folder, what: .secret(p.id)))) }.padding(.top, 18).plainRow() }
        if open, !p.away, p.birthday != nil || !p.likes.isEmpty { GoRow(title: "Gift ideas", line: p.likes.isEmpty ? "In a new chat" : "In a new chat, with what you wrote that they like") { gifts(p, book) }.padding(.top, 18).plainRow() }
    }
    /// The private notes about `p`. The lock lies over all of this page while it is shut.
    @ViewBuilder private func notes(_ p: People.Person, _ book: People.Book) -> some View {
        let l = PrivateNotes.about(p, folder?.privates ?? [])
        if l.isEmpty { Text(PrivateNotes.empty).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 8).plainRow().listRowSeparator(.hidden) }
        ForEach(l) { n in GoRow(title: n.words, line: book.wrote(n)) { ask = PeopleAsk(what: .secret, id: n.id) }.plainRow() }
        if open { Button("Write a note") { ask = PeopleAsk(what: .secretNew, id: p.id) }.buttonStyle(MainButton()).padding(.top, 14).plainRow().listRowSeparator(.hidden) }
        Group {
            if app.lock.isEnabled { Text(PrivateNotes.foot).voice(.small, Ink.soft) }
            else if app.lock.canUseDeviceLock { Text(PrivateNotes.off).voice(.small, Ink.soft) }
            else {
                VStack(alignment: .leading, spacing: 10) {
                    Text(PrivateNotes.open).voice(.body)
                    Button(HealthWords.openSettings) { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } }.buttonStyle(OutlineButton())
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
            }
        }
        .fixedSize(horizontal: false, vertical: true).padding(.top, 14).plainRow().listRowSeparator(.hidden)
        FolderWorkPart(asking)
    }
    private func gifts(_ p: People.Person, _ book: People.Book) {
        let c = ChatModel(app)
        c.startGiftIdeas(GiftDays.target(p, book))
        router.open(c)
    }
    private func choices(_ p: People.Person) -> [Choice] {
        func put(_ label: String, _ said: String) { guard let folder else { return }; var e = p.entry; e.label = label; if let was = app.folders.work.savePeople(folder, change: [e]) { say(said) { app.folders.work.undoPeople(folder, was) } } }
        return [
            Choice(label: "Change", detail: "The name, who they are to you, the birthday", icon: "pencil", spoken: "Change \(p.name)") { ask = PeopleAsk(what: .edit, id: p.id) },
            p.away ? Choice(label: "Put back on the list", icon: "tray.and.arrow.up") { put("", "\(p.name) is on the list again") }
                : Choice(label: "Put away", detail: "Off the list and out of your chats. The page stays", icon: "archivebox") { put(People.away, "Put away \(p.name)") },
            Choice(label: "Take \(p.name) out", detail: "With all that is on this page", icon: "trash", red: true) { if let folder { router.path.removeAll { if case .people(let x) = $0 { x.folder == folder.id } else { false } }; PeopleSheets.takeOut(app, folder, p) } },
        ]
    }
}

/// What Add offers, for the page of a person.
private struct PeopleAdd: View {
    let title: String, rows: [[FolderAdd]]
    let pick: (FolderAdd) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var picked: FolderAdd?
    var body: some View {
        SheetPage(title: title) {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(rows.flatMap(\.self)) { r in
                    if r != rows.first?.first { Rule() }
                    FolderAddRow(r: r, note: r.note) { picked = r; dismiss() }
                }
            }
            .padding(.horizontal, 14).card()
        }
        .onDisappear { if let picked { pick(picked) } }
    }
}

/// The sheets of Your people, over its list and over the page of a person.
struct PeopleSheets: ViewModifier {
    let folder: Folder?, book: People.Book
    @Binding var ask: PeopleAsk?
    let say: (String, @escaping () -> Void) -> Void
    /// What was added from the list shows on the page of the person.
    var added: (Int) -> Void = { _ in }
    /// The sheet that comes when this one is gone.
    @State private var then: PeopleAsk?
    @Environment(AppModel.self) private var app

    func body(content: Content) -> some View {
        content.background { ContactTaker(open: Binding { ask?.what == .contacts } set: { if !$0, ask?.what == .contacts { ask = nil } }, picked: take) }
            .sheet(item: Binding { ask?.what == .contacts ? nil : ask } set: { ask = $0 }, onDismiss: { if let next = then { then = nil; ask = next } }) { a in sheet(a).underLock().presentationDragIndicator(.visible) }
    }
    /// The page goes with the person, so the list says what was done and has the way back.
    static func takeOut(_ app: AppModel, _ f: Folder, _ p: People.Person) {
        guard let was = app.folders.work.savePeople(f, drop: Set(p.all.map(\.id))) else { return }
        app.folders.peopleOut = PeopleOut(folder: f.id, said: "Taken out: \(p.name)", was: was)
    }
    private func go(_ what: PeopleAsk.What, _ id: Int) { then = PeopleAsk(what: what, id: id); ask = nil }
    private func save(_ said: String, change: [FolderEntry] = [], add: [FolderEntry] = [], drop: Set<Int> = [], open: Int? = nil) {
        ask = nil
        guard let folder, let was = app.folders.work.savePeople(folder, change: change, add: add, drop: drop) else { return }
        say(said) { app.folders.work.undoPeople(folder, was) }
        if let n = open == 0 ? was.added.first : open { added(n) }
    }
    /// Puts in whom the person picked from the contacts or the calendar. One alone opens their page.
    private func take(_ l: [PeopleTake.Found]) {
        ask = nil
        let new = PeopleTake.fresh(l, book)
        guard let folder, let first = l.first else { return }
        guard let one = new.first, let was = app.folders.work.savePeople(folder, groups: PeopleTake.entries(new, book)) else {
            if let p = book.has(first.name, first.birth).flatMap({ book.of($0.id) }) { added(p.id) }
            return
        }
        say(PeopleTake.said(new)) { app.folders.work.undoPeople(folder, was) }
        if new.count == 1, let n = book.has(one.name, one.birth).flatMap({ book.of($0.id)?.id }) ?? was.added.first { added(n) }
    }
    /// Keeps a private note about `person`, or `words` over `old`, or takes `old` out.
    private func keep(_ said: String, _ act: (Folder) -> FolderWork.PeopleWas?) {
        ask = nil
        guard let folder, let was = act(folder) else { return }
        say(said) { app.folders.work.undoPeople(folder, was) }
    }
    private func held(_ id: Int) -> PrivateNote? { folder?.privates.first { $0.id == id } }
    private func entry(_ id: Int) -> FolderEntry? { book.of(id)?.all.first { $0.id == id } }
    private func holder(_ id: Int) -> People.Person? { book.of(id).flatMap { p in p.id == id ? p : p.close.first { $0.id == id } } }
    private func new(_ kind: FolderEntry.Kind, _ label: String = "", words: String = "", value: String = "", about: Int? = nil) -> FolderEntry {
        var e = FolderEntry(kind: kind, label: label, words: words, value: value, quote: "", mail: 0, at: .distantPast); e.about = about; return e
    }

    @ViewBuilder private func sheet(_ a: PeopleAsk) -> some View {
        switch a.what {
        case .contacts: EmptyView()
        case .calendar: if let folder { CalendarBirthdays(folder: folder, book: book) { picked, off in app.folders.work.leaveOut(folder, off); take(picked) } }
        case .whoDate, .whoNote:
            SheetPage(title: a.what == .whoDate ? "Whose date is it?" : "Who is it about?") {
                if book.people.isEmpty { Text("Nobody is on the list yet. Add a person first.").voice(.body) } else {
                    list(book.people.map { ($0.name, $0.role, $0.id) }) { go(a.what == .whoDate ? .date : .note, $0) }
                }
            }
        case .note: if let p = book.person(a.id) {
            SheetPage(title: "A note about \(book.short(p))") {
                list([FolderAdd.next, .owe, .allergy, .like].enumerated().map { ($1.label, $1.note, $0) }) { go([.next, .owe, .allergy, .like][$0], p.id) }
            }
        }
        case .person:
            let about = book.person(a.id), short = about.map(book.short)
            PersonForm(title: short.map { "Someone close to \($0)" } ?? "Someone new", old: nil, about: short) { name, role, birth in
                save("Added \(name.isEmpty ? role : name)", add: [new(.person, words: role, value: name, about: about?.id)] + (birth.map { [new(.date, People.birthday, value: $0, about: FolderWork.first)] } ?? []), open: about == nil ? 0 : nil)
            }
        case .edit: if let p = holder(a.id) {
            let of = book.of(a.id).flatMap { $0.id == a.id ? nil : book.short($0) }
            PersonForm(title: "Change \(p.name)", old: p, about: of) { name, role, birth in
                var e = p.entry; e.value = name; e.words = role
                var change = [e]
                if let birth, var b = p.birthday, b.value != birth { b.value = birth; b.at = .distantPast; change.append(b) }
                save("Changed", change: change, add: p.birthday == nil ? birth.map { [new(.date, People.birthday, value: $0, about: p.id)] } ?? [] : [], drop: birth == nil ? Set([p.birthday?.id].compactMap(\.self)) : [])
            }
        }
        case .date: if let p = book.person(a.id) { DateForm(title: "A date for \(book.short(p))", old: nil) { d in var e = d; e.about = p.id; save("Added \(e.words)", add: [e], open: p.id) } }
        case .next, .owe: if let p = book.person(a.id) {
            StepForm(title: a.what == .next ? "For next time with \(book.short(p))" : "Open between you and \(book.short(p))", kind: a.what == .next ? .next : .owe, old: nil) { d in var e = d; e.about = p.id; save("Added", add: [e], open: p.id) }
        }
        case .allergy: if let p = book.person(a.id) { AllergyForm(title: "An allergy for \(book.short(p))", old: nil) { d in var e = d; e.about = p.id; save("Added", add: [e], open: p.id) } }
        case .like: if let p = book.person(a.id) { LikeForm(title: "What \(book.short(p)) likes", old: nil) { d in var e = d; e.about = p.id; save("Added", add: [e], open: p.id) } }
        case .change: if let e = entry(a.id) {
            switch e.kind {
            case .date: DateForm(title: "Change the date", old: e) { save("Changed", change: [$0]) }
            case .allergy: AllergyForm(title: "Change it", old: e) { save("Changed", change: [$0]) }
            case .like: LikeForm(title: "Change it", old: e) { save("Changed", change: [$0]) }
            default: StepForm(title: "Change it", kind: e.kind, old: e) { save("Changed", change: [$0]) }
            }
        }
        case .line: if let e = entry(a.id) { line(e) }
        case .secretNew: if let p = book.person(a.id) { PrivateForm(title: "A private note about \(book.short(p))", old: "") { w in keep("Kept") { app.folders.work.keepPrivate($0, p.id, w) } } }
        case .secretChange: if let n = held(a.id) { PrivateForm(title: "Change it", old: n.words) { w in keep("Changed") { app.folders.work.keepPrivate($0, n.about, w, over: n) } } }
        case .secret: if let n = held(a.id) {
            SheetPage(title: "Private note") {
                VStack(alignment: .leading, spacing: 4) { Text(n.words).voice(.body); Text(BillWords.days(book.wrote(n))).voice(.small, Ink.soft) }.fixedSize(horizontal: false, vertical: true)
                if folder?.state == .kept {
                    ActionPair { Button("Take it out") { keep("Taken out") { app.folders.work.dropPrivate($0, n.id) } }.buttonStyle(OutlineButton()) } main: { Button("Change it") { go(.secretChange, n.id) }.buttonStyle(MainButton()) }
                }
            }
        }
        }
    }
    private func list(_ l: [(String, String, Int)], _ tap: @escaping (Int) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 0) { ForEach(l, id: \.2) { r in if r.2 != l.first?.2 { Rule() }; GoRow(title: r.0, line: r.1) { tap(r.2) }.padding(.vertical, 4) } }.padding(.horizontal, 14).card()
    }
    private func kind(_ e: FolderEntry) -> String { switch e.kind { case .next: FolderAdd.next.label; case .owe: FolderAdd.owe.label; case .date: FolderAdd.date.label; case .allergy: "Allergies"; default: "Likes" } }
    /// What is known of one line, with Change it and Take it out.
    @ViewBuilder private func line(_ e: FolderEntry) -> some View {
        let whose = e.kind == .person ? holder(e.id) : e.label == People.birthday ? holder(e.about ?? 0) : nil
        let words = e.kind == .person || e.label == People.birthday ? "" : e.words
        // The bar has room for one line, so the words of the person stand under it.
        SheetPage(title: words.isEmpty ? e.kind == .person ? whose?.name ?? "" : "Birthday" : kind(e)) {
            VStack(alignment: .leading, spacing: 4) {
                if !words.isEmpty { Text(words).voice(.title).padding(.bottom, 2) }
                ForEach(book.details(e), id: \.self) { Text(BillWords.days($0)).voice(.body) }
                Text(BillWords.days(book.wrote(e))).voice(.small, Ink.soft)
            }
            .fixedSize(horizontal: false, vertical: true)
            if folder?.state == .kept {
                ActionPair {
                    Button("Take it out") { if e.kind == .person { save("Taken out: \(whose?.name ?? "")", drop: Set((whose?.all ?? [e]).map(\.id))) } else { save("Taken out", drop: [e.id]) } }.buttonStyle(OutlineButton())
                } main: { Button("Change it") { if let whose { go(.edit, whose.id) } else { go(.change, e.id) } }.buttonStyle(MainButton()) }
            }
        }
    }
}

/// A person who was taken out from their own page, for the line with Undo on the list.
struct PeopleOut { let folder: UUID, said: String, was: FolderWork.PeopleWas }

// MARK: The forms

/// Cancel and Keep under the fields of a form.
private struct FormPage<Fields: View>: View {
    let title: String, ready: Bool
    let keep: () -> Void
    @ViewBuilder let fields: () -> Fields
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        SheetPage(title: title, showClose: false) {
            fields()
            ActionPair { Button("Cancel") { dismiss() }.buttonStyle(OutlineButton()) } main: { Button("Keep", action: keep).buttonStyle(MainButton()).disabled(!ready) }
        }
    }
}

/// A person, or with `about` somebody close to them. A name is enough, and for somebody close what they are.
private struct PersonForm: View {
    let title: String, old: People.Person?, about: String?
    let keep: (_ name: String, _ role: String, _ birth: String?) -> Void
    @State private var name: String
    @State private var role: String
    @State private var birth: String
    private let typed: String, held: String
    init(title: String, old: People.Person?, about: String?, keep: @escaping (String, String, String?) -> Void) {
        self.title = title; self.old = old; self.about = about; self.keep = keep
        held = old?.birthday?.value ?? ""; typed = People.typed(held)
        _name = State(initialValue: old?.entry.value ?? ""); _role = State(initialValue: old?.entry.words ?? ""); _birth = State(initialValue: typed)
    }
    /// The region writes the month before the day, as 6/14/2019.
    private var monthFirst: Bool {
        guard let f = DateFormatter.dateFormat(fromTemplate: "Md", options: 0, locale: .current), f.contains("/"), let m = f.firstIndex(of: "M"), let d = f.firstIndex(of: "d") else { return false }
        return m < d
    }
    var body: some View {
        let read = People.birth(birth, today: Day(.now, .current), monthFirst: monthFirst)
        // What was not touched stays as it is: an age that was written long ago is no age of today.
        let value = birth == typed && !held.isEmpty ? held : read?.value
        let note = birth.isBlank ? "Leave it empty if you do not know it." : birth == typed ? "" : read?.echo ?? "Write it like 14 June, 14 June 1950, May 2021, 2021 or 5."
        FormPage(title: title, ready: (!name.isBlank || about != nil && !role.isBlank) && (birth.isBlank || value != nil), keep: { keep(trim(name), trim(role), birth.isBlank ? nil : value) }) {
            LabelledField(label: "Name", placeholder: about == nil ? "Sam Okafor" : "Mira", text: $name, capitalization: .words, autocorrect: false, first: true)
            LabelledField(label: about.map { "Who is this to \($0)?" } ?? "Who is this to you?", placeholder: about == nil ? "A friend from school" : "Daughter", text: $role)
            LabelledField(label: "Birthday or age", placeholder: "14 June, May 2021 or 5", text: $birth, autocorrect: false)
            if !note.isEmpty { Text(note).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        }
    }
}
private func trim(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

private struct DateForm: View {
    let title: String, old: FolderEntry?
    let keep: (FolderEntry) -> Void
    @State private var words: String
    @State private var day: Date
    @State private var yearly: Bool
    @State private var timed: Bool
    @State private var time: Date
    init(title: String, old: FolderEntry?, keep: @escaping (FolderEntry) -> Void) {
        self.title = title; self.old = old; self.keep = keep
        let day = old.flatMap { FolderCheck.date($0.value) } ?? Day(.now, .current), t = old.flatMap { FolderCheck.time($0.value) }
        _words = State(initialValue: old?.words ?? ""); _day = State(initialValue: Moment(day, 720).date()); _yearly = State(initialValue: old?.label == People.yearly)
        _timed = State(initialValue: t != nil); _time = State(initialValue: Moment(day, t.map { 60 * $0.hour + $0.minute } ?? 600).date())
    }
    var body: some View {
        FormPage(title: title, ready: !words.isBlank, keep: {
            var e = old ?? FolderEntry(kind: .date, quote: "", mail: 0, at: .distantPast)
            let m = Moment(time), d = Day(day, .current)
            e.words = trim(words); e.label = yearly ? People.yearly : People.once; e.value = timed && !yearly ? Moment(d, m.minute).iso : d.iso
            keep(e)
        }) {
            LabelledField(label: "What is it?", placeholder: "Moving, or your wedding day", text: $words, first: true)
            DatePicker("Day", selection: $day, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
            Toggle("Every year", isOn: $yearly).tint(Ink.button).frame(minHeight: 48)
            if !yearly {
                Toggle("Add a time", isOn: $timed).tint(Ink.button).frame(minHeight: 48)
                if timed { DatePicker("Time", selection: $time, displayedComponents: .hourAndMinute).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48) }
            }
        }
    }
}

private struct StepForm: View {
    let title: String, kind: FolderEntry.Kind, old: FolderEntry?
    let keep: (FolderEntry) -> Void
    @State private var words: String
    @State private var due: Bool
    @State private var day: Date
    init(title: String, kind: FolderEntry.Kind, old: FolderEntry?, keep: @escaping (FolderEntry) -> Void) {
        self.title = title; self.kind = kind; self.old = old; self.keep = keep
        let d = old.flatMap { FolderCheck.date($0.due) }
        _words = State(initialValue: old?.words ?? ""); _due = State(initialValue: d != nil); _day = State(initialValue: Moment(d ?? Day(.now, .current), 720).date())
    }
    var body: some View {
        FormPage(title: title, ready: !words.isBlank, keep: {
            var e = old ?? FolderEntry(kind: kind, quote: "", mail: 0, at: .distantPast)
            e.words = trim(words); e.due = due ? Day(day, .current).iso : ""
            keep(e)
        }) {
            LabelledField(label: kind == .next ? "What to ask or tell" : "What is open", placeholder: kind == .next ? "Ask how the interview went" : "I lent them my drill", text: $words, lines: 6, first: true)
            Toggle("By a day", isOn: $due).tint(Ink.button).frame(minHeight: 48)
            if due { DatePicker("Day", selection: $day, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48) }
            Text("With a day it comes to Your turn as well.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// One field for as many words as the person wants. The lock lies over it when it shuts, and what is typed stays.
private struct PrivateForm: View {
    let title: String
    let keep: (String) -> Void
    @State private var words: String
    init(title: String, old: String, keep: @escaping (String) -> Void) { self.title = title; self.keep = keep; _words = State(initialValue: old) }
    var body: some View {
        FormPage(title: title, ready: !words.isBlank, keep: { keep(trim(words)) }) { LabelledField(label: "Note", placeholder: "What only you should read", text: $words, lines: 12, first: true) }
    }
}

private struct AllergyForm: View {
    let title: String, old: FolderEntry?
    let keep: (FolderEntry) -> Void
    @State private var words: String
    init(title: String, old: FolderEntry?, keep: @escaping (FolderEntry) -> Void) { self.title = title; self.old = old; self.keep = keep; _words = State(initialValue: old?.words ?? "") }
    var body: some View {
        FormPage(title: title, ready: !words.isBlank, keep: { var e = old ?? FolderEntry(kind: .allergy, quote: "", mail: 0, at: .distantPast); e.words = trim(words); keep(e) }) {
            LabelledField(label: "Allergy or cannot eat", placeholder: "Peanuts, lactose", text: $words, lines: 6, first: true)
        }
    }
}

private struct LikeForm: View {
    let title: String, old: FolderEntry?
    let keep: (FolderEntry) -> Void
    @State private var words: String
    init(title: String, old: FolderEntry?, keep: @escaping (FolderEntry) -> Void) { self.title = title; self.old = old; self.keep = keep; _words = State(initialValue: old?.words ?? "") }
    var body: some View {
        FormPage(title: title, ready: !words.isBlank, keep: { var e = old ?? FolderEntry(kind: .like, quote: "", mail: 0, at: .distantPast); e.words = trim(words); keep(e) }) {
            LabelledField(label: "What they like, or do not", placeholder: "Dark chocolate, no nuts", text: $words, lines: 6, first: true)
        }
    }
}
