import SwiftData
import SwiftUI

/// The words on the card and the pages of a folder.
enum FolderWords {
    /// What is wrong with a doubtful entry of the paper, letter or mail `from`.
    nonisolated static func compare(_ from: String, dayless: Bool) -> String { dayless ? "The \(from) does not name this day." : "It does not agree with its sentence in the \(from)." }
    /// A paper whose reading went across its columns, so that `n` entries could not be held against their sentences.
    static func scrambled(_ p: FolderMail, _ n: Int) -> String {
        "Caboose read the columns of \(p.subject.isBlank ? "a paper" : p.subject) out of order, so it could not check \(n == 1 ? "1 entry" : "\(n) entries") against it."
    }
    /// Under "Is a mail missing?". With `more` the matter has more mails than one look takes, see `FolderTold.backMore`.
    static func missing(more: Bool) -> String { more ? "Only the newest 200 were taken. Find others in your mailbox" : "Find it in your mailbox" }
    /// Why the sentence `quote` of an entry is not marked in `m`.
    static func missing(_ m: FolderMail, _ quote: String) -> String {
        m.isPaper && FolderPapers.columns(m) && FolderCheck.scattered(m.text, quote) ? "Caboose read the columns of this paper out of order, so this sentence is not shown whole: \"\(quote)\""
            : "The sentence of this entry is not in the \(m.isPaper ? "paper" : "mail"): \"\(quote)\""
    }
    /// True for a paper whose picture nobody has looked at yet, so the page does not say no words were found.
    static func notLookedAt(_ m: FolderMail) -> Bool { m.isPaper && m.text.isBlank && m.photoKind.isEmpty && m.lookedAt == nil && m.reader == nil && m.file?.kind.hasPrefix("image/") == true }
    /// The words of a paper on its page, or why it has none.
    static func pageText(_ m: FolderMail) -> String { !PhotoLook.usesWords(m.photoKind) ? (m.shows.isBlank ? "Picture" : m.shows) : notLookedAt(m) ? "Not looked at yet." : (m.text.isBlank ? "This mail has no text." : m.text) }
    static func mails(_ n: Int) -> String { n == 1 ? "1 mail" : "\(n) mails" }
    static func why(_ m: FolderMail) -> String {
        switch m.why {
        case .failed: "Your mail provider says this sender may be forged"
        case .sender: "From a sender that is new to this folder"
        case .number: "It has another number: \(m.number)"
        case .two: "You have two folders with this sender"
        case .unsure, nil: "It does not say clearly what it is about"
        case .big, .full, .many: PaperWords.missing(m) ?? ""
        case .reading, .unreadable: unreadable
        case .other(let question): question
        case .grouped: ""
        }
    }
    /// A mail that was too large or too strange to read.
    static let unreadable = "Caboose could not read this mail, so nothing in the folder comes from it. Open it in your mail app."
    /// Where a tap on `e` leads, for VoiceOver.
    static func opens(_ e: FolderEntry) -> String { e.posted ? "Opens its letter" : "Opens its mail" }
    static func label(_ e: FolderEntry) -> String {
        func own(_ other: String) -> String { e.words.isBlank ? other : e.words }
        if e.kind == .number || e.kind == .person {
            return e.kind == .person ? own("Contact") : kinds.first { $0.0 == e.label }?.1 ?? own("Number")
        }
        if let name = entryLabel(e.kind) { return own(name) }
        return own("Number")
    }
    /// What the model may call a number, as the person reads it.
    static let kinds = [("case", "Case number"), ("order", "Order number"), ("booking", "Booking number"), ("serial", "Serial number"), ("tracking", "Parcel number"), ("phone", "Phone"), ("account", "Account"), ("address", "Address")]
    /// The plain label of an entry that is not a number or a person.
    private static func entryLabel(_ kind: FolderEntry.Kind) -> String? {
        switch kind {
        case .stage: "Step"
        case .expect: "Expected"
        case .returns: "Return"
        case .item: "Item"
        case .money: "Paid"
        case .act: "The carrier asks"
        case .invoice: "Invoice"
        default: nil
        }
    }
    /// The day, amount or last day of an entry.
    static func value(_ e: FolderEntry) -> String {
        switch e.kind {
        case .step:
            return FolderCheck.date(e.due).map { "By \(HealthDates.brief($0))" } ?? ""
        case .expect:
            guard let from = FolderCheck.date(e.value) else { return e.value }
            if let to = FolderCheck.date(e.due), to != from {
                return OrderWords.spanText(from, to).replacingOccurrences(of: " and ", with: " to ")
            }
            return HealthDates.brief(from)
        case .returns:
            if e.label == "none" { return "None" }
            guard let days = Int(e.value), days > 0 else { return e.value }
            return "\(days) days after \(e.label == "order" ? "the order" : "delivery")"
        case .stage:
            return OrderStep.stepName(e.value)
        case .act:
            return FolderCheck.date(e.due).map { "By \(HealthDates.brief($0))" } ?? ""
        default:
            if let d = FolderCheck.date(e.value) {
                return HealthDates.brief(d) + (FolderCheck.time(e.value).map { String(format: " at %02d:%02d", $0.hour, $0.minute) } ?? "") + (FolderState.lastDay(e).flatMap { $0 > d ? " to \(HealthDates.brief($0))" : nil } ?? "")
            }
            return FolderState.shown(e)
        }
    }
    /// The struck line under `e` for the entry `old` that it took the place of, or nil when that would only say again what `e` says, as the same day without its time does.
    static func struck(_ old: FolderEntry?, _ e: FolderEntry) -> String? { old.flatMap { FolderState.timed($0, e) ? nil : new($0, e) } }
    /// The "Now:" line under `e` for the entry `now` that took its place, or nil when that would only say again what `e` says.
    static func now(_ now: FolderEntry?, _ e: FolderEntry) -> String? { now.flatMap { new($0, e) } }
    /// True when what `e` says no longer holds, since `now` took its place.
    static func over(_ now: FolderEntry?, _ e: FolderEntry) -> Bool { now.map { new($0, e) != nil && e.kind != .step && !FolderState.timed(e, $0) } ?? false }
    /// What `x` says that `e` does not: the words of another step, else the day or amount.
    private static func new(_ x: FolderEntry, _ e: FolderEntry) -> String? {
        let s = x.kind == .step && !alike(x.words, e.words) ? x.words : value(x)
        return s.isBlank || alike(s, e.words) || alike(s, value(e)) ? nil : s
    }
    private static func alike(_ a: String, _ b: String) -> Bool { a.filter { $0.isLetter || $0.isNumber }.lowercased() == b.filter { $0.isLetter || $0.isNumber }.lowercased() }
    /// An entry in one line, as in: Repair ready: Monday 11 January 2027.
    static func line(_ e: FolderEntry) -> String {
        let v = value(e)
        if v.isEmpty || e.words.isBlank { return v.isEmpty ? e.words : v }
        return e.kind == .step ? "\(e.words), \(v.prefix(1).lowercased())\(v.dropFirst())" : "\(e.words): \(v)"
    }
    /// What gave an entry, and on which day, so that the day is not taken for the day that the entry is about.
    static func came(_ e: FolderEntry, paper: Bool, now: Date = .now, zone: TimeZone = .current) -> String {
        (e.said ? "Said on" : e.added ? "Added on" : e.posted ? "Letter of" : paper ? "Paper added" : "Mail of") + " " + day(e.at, now: now, zone: zone)
    }
    /// Where an entry comes from that the person said in a chat.
    static func said(_ e: FolderEntry) -> String { "You said this on \(day(e.at)): \"\(e.quote)\"" }
    static let consent = "Caboose keeps copies of these mails on this iPhone, and your server reads the ticked ones. New mails that fit are copied and read too, until you close or delete the folder. Deleting it also deletes the copies."
    /// What VoiceOver says of a folder in a list: all that the row shows. A locked one shows no new mails, so none are said.
    static func spokenRow(_ name: String, _ line: String, locked: Bool) -> String {
        [locked ? HealthWords.lockedRow(name) : name, line].filter { !$0.isEmpty }.joined(separator: ". ")
    }
    static func day(_ d: Date, now: Date = .now, zone: TimeZone = .current) -> String {
        let a = Day(d, zone)
        return HealthDates.day(a) + (a.year == Day(now, zone).year ? "" : " \(a.year)")
    }
    static func checked(_ d: Date, now: Date = .now, zone: TimeZone = .current) -> String {
        guard d.timeIntervalSince1970 > 0 else { return "Mail not checked yet" }
        let a = Day(d, zone), b = Day(now, zone), when = a == b ? "today" : a == b.plus(days: -1) ? "yesterday" : "on \(day(d, now: now, zone: zone))"
        var style = Date.FormatStyle.dateTime.hour().minute()
        style.timeZone = zone
        return "Mail checked \(when) at \(d.formatted(style))"
    }
    static func from(_ m: FolderMail) -> String { m.own ? "You" : BillMail.tidyWho(m.name).isBlank ? BillMail.tidyWho(m.sender) : BillMail.tidyWho(m.name) }
    /// Who wrote a mail and when, for the line under its subject in a folder.
    static func byline(_ m: FolderMail, why: String) -> String {
        why.isEmpty ? "\(from(m)), \(day(m.at))" : [m.own ? "You" : BillMail.tidyWho(m.name), day(m.at)].filter { !$0.isBlank }.joined(separator: ", ")
    }
    static func subject(_ m: FolderMail) -> String {
        if m.isPaper {
            if let title = FolderPapers.title(m) { return title }
            if m.paper == .shared { return "Paper you added on \(TripFrame.monthDay(Day(m.at, .current)))" }
        }
        return m.subject.isBlank ? "No subject" : m.subject
    }
    static func kept(_ f: Folder) -> String { (f.state == .closed ? "Closed folder" : "Folder") + (f.inside == 0 ? "" : ", \(mails(f.inside))") }
    /// Where a folder stands, in one line for the list: whose turn and by when, else when something last happened, else its kind.
    /// Under an answer or in search a locked health folder shows no line, as main did; Chats uses the shelf rule directly for "1 thing today".
    static func stands(_ f: Folder, _ s: FolderState, today: Day = Day(.now, .current), short: Bool = false, locked: Bool = false) -> String {
        let n = s.next
        let lm = s.inside.max { $0.at < $1.at }.map { Day($0.at, .current).iso }
        let changed = [s.given.map(\.at).max(), f.mails.filter(\.isPaper).map(\.at).max()].compactMap { $0 }.max()
        let kind = f.kindName == Folder.tripKind ? "trip" : f.kindName == Folder.healthKind ? "health" : f.kindName == Folder.bills ? "bills" : f.isPeople ? "people" : f.name == ShopDesk.shoppingName ? "shopping" : ""
        let frame = f.kindName == Folder.tripKind ? s.frame(f.trip, line: f.shown, today: today) : nil
        let item = ShelfFolder(id: f.id.uuidString, name: f.shown, state: f.state == .closed ? "closed" : "kept", locked: locked, order: false,
            next: n.map { FolderNext(yours: $0.yours, due: $0.by?.iso) }, activity: 0, newMails: f.fresh, newMailAt: 0, stepAt: 0, lastMail: lm, busy: false, stop: f.told.stop?.shown,
            changed: changed.map { Day($0, .current).iso }, kind: kind, tripFrom: frame?.first?.iso, tripTo: frame?.last?.iso, mails: s.inside.count,
            tripClosed: f.kindName == Folder.tripKind && f.trip.closed,
            refunded: s.given.contains { $0.kind == .money && $0.label == "refund" && $0.current },
            closedOn: f.state == .closed && !f.told.closedOn.isEmpty ? f.told.closedOn : nil,
            todayCount: f.state == .closed ? 0 : FolderShelfRules.todayCount(s, today), line: f.isPeople ? People.Book(s.given, today: today).stand : nil)
        let line = FolderShelfRules.stands(item, today: today.iso, short: short)
        return locked ? "" : line
    }
    /// The short line in the move sheet, where the row has little room.
    static func standsShort(_ f: Folder, _ s: FolderState) -> String {
        if f.state == .closed { return "Closed folder" }
        if let n = s.next { return n.yours ? "Your turn" : "Their turn" }
        return s.inside.max { $0.at < $1.at }.map { "Last mail \(day($0.at))" } ?? "No mail yet"
    }
    /// The line of a row on Chats. A locked folder does not say that its mails are read, or how many there are.
    static func shelf(_ item: ShelfFolder, busy b: FolderDesk.Busy?, today: Day, short: Bool) -> String {
        guard !item.locked, let b, b.runs else { return FolderShelfRules.stands(item, today: today.iso, short: short, above: true) }
        return (FolderShelfRules.isNew(item) ? FolderShelfRules.newMails(item.newMails) + ". " : "") + busy(b)
    }
    static func busy(_ b: FolderDesk.Busy) -> String { !b.papers.isEmpty ? b.papers : b.looking ? "Looking for new mails" : b.of == 0 || b.done == b.of ? "Writing down where it stands" : "Read \(b.done) of \(mails(b.of))" }
}

/// Who wrote a mail, what about and when. A doubtful one shows the address, since anybody can take any name.
struct MailLines: View {
    let mail: FolderMail
    var why = ""
    /// All of its folder: a mail without a subject is told by its conversation, one without words by its papers.
    var mails: [FolderMail] = []
    /// What `m` is called, also for VoiceOver.
    static func called(_ m: FolderMail, _ mails: [FolderMail]) -> String {
        if m.isPaper { return FolderWords.subject(m) }
        let title = Conversations.title(m, mails)
        return title.isEmpty ? "No subject" : title
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(Self.called(mail, mails)).voice(.strong)
            if !mail.isPaper, mail.why != .unreadable, Conversations.title(mail.subject).isEmpty { Text(ManyWords.opening(mail, [], mails)).voice(.body, Ink.soft) }
            Text(FolderWords.byline(mail, why: why)).voice(.small, Ink.soft)
            if !why.isEmpty { Text(why).voice(.small, Ink.amberText) }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The first few of some rows, and the rest after a tap.
struct FirstFew<Row: Identifiable, Content: View>: View {
    let all: [Row]
    var first = 6
    /// The button names the count of all, so that a long part says what the tap opens.
    var whole = false
    @ViewBuilder let row: (Row) -> Content
    @State private var shown = false
    private var cut: Bool { !shown && all.count > first + 1 }
    var body: some View {
        ForEach(cut ? Array(all.prefix(first)) : all) { row($0) }
        if cut { Button(whole ? "Show all \(all.count)" : "Show \(all.count - first) more") { shown = true }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 44).plainRow() }
    }
}

/// An entry that the person said, with the sentence it is from.
private struct SaidLines: View {
    let entry: FolderEntry
    /// The sentence it is from. In the sheet of a question it was just said, so it is left out.
    var quote = true
    var body: some View {
        let known = entry.kind == .number || entry.kind == .person, value = FolderWords.value(entry)
        VStack(alignment: .leading, spacing: 3) {
            if known { Text(FolderWords.label(entry)).voice(.small, Ink.soft) } else { Text(entry.words).voice(.strong) }
            if !value.isEmpty { Text(value).voice(known ? .strong : .body) }
            if quote { Text(FolderWords.said(entry)).voice(.small, Ink.soft) }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The lines of a receipt. Three or more fold into one line that opens them.
private struct Folded: View {
    let entries: [FolderEntry]
    var quote = true
    @State private var open = false
    var body: some View {
        if entries.count < 3 || open {
            // The folded line says Noted itself.
            Text(entries.isEmpty ? "Taken out again" : "Noted").voice(.small, Ink.soft)
            ForEach(entries) { SaidLines(entry: $0, quote: quote).accessibilityElement(children: .combine) }
        } else {
            Button { open = true } label: {
                HStack(spacing: 8) {
                    Text("Noted \(entries.count) things in the folder").voice(.strong).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)).foregroundStyle(Ink.soft)
                }
                .frame(minHeight: 48).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Shows them")
        }
    }
}

/// One side of a change, with its mark in front, so that colour is never the only sign.
private struct Changed: View {
    let mark: String, text: String, color: Color, said: String
    var struck = false
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(mark).voice(.strong, color)
            Text(text).voice(.body, color).strikethrough(struck, color: color).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel(said)
    }
}

/// The card in a chat: what was found, and the one button that keeps it. After that it is the way to the page. With entries on its slip it says
/// what was noted, and `undo` takes that back.
struct FolderCard: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @Environment(Router.self) private var router
    @Query private var found: [Folder]
    @State private var mails: [FolderMail] = []
    @State private var said: [FolderEntry] = []
    /// The mails whose tick the person has changed, and what they said and do not want in it.
    @State private var turned: Set<Int> = []
    @State private var without: Set<Int> = []
    /// The pictures of the person's message that go in with Keep, captured when the card shows.
    @State private var pictures: [Entry] = []
    @State private var showCalendar = false
    private let slip: FolderSlip?, noted: Set<Int>, undo: () -> Void
    /// The sheet of a question on the folder's own page, where a row that leads to the folder would lead nowhere.
    private let here: Bool

    init(_ slip: FolderSlip?, here: Bool = false, undo: @escaping () -> Void) {
        self.slip = slip; self.here = here
        noted = Set(slip?.noted ?? []); self.undo = undo
        let id = slip?.folder ?? UUID()
        _found = Query(filter: #Predicate { $0.id == id })
    }
    private var folder: Folder? { found.first.flatMap { $0.state == .removed ? nil : $0 } }

    var body: some View {
        Group {
            switch folder?.state {
            case .kept, .closed:
                if let folder {
                    VStack(alignment: .leading, spacing: 8) {
                        if let receipt = slip?.receipt { receiptPanel(folder, receipt) }
                        else if !noted.isEmpty { told(folder) }
                        if !here { FolderRow(folder: folder) { router.path.append(.folder(folder.id)) } }
                    }
                }
            case .offer: if let folder { offer(folder) }
            default: Text("This folder is no longer here.").voice(.small, Ink.soft)
            }
        }
        .onChange(of: folder?.turns, initial: true) { show() }
    }
    static func presentPictures(_ f: Folder, in store: Store) -> [Entry] {
        let fm = FileManager.default
        return ChatPictures.offered(store, f).filter { $0.file.map { fm.fileExists(atPath: store.media.appending(path: $0).path) } == true }
    }
    private func show() {
        let offered = folder?.state == .offer
        mails = offered ? folder?.mails ?? [] : []
        pictures = offered ? folder.map { Self.presentPictures($0, in: app.store) } ?? [] : []
        said = offered || !noted.isEmpty ? (folder?.entries ?? []).filter { ($0.said || slip?.receipt != nil) && !$0.gone && (noted.isEmpty || noted.contains($0.id)) }.sorted { ($0.at, $0.id) < ($1.at, $1.id) } : []
    }

    // MARK: Receipts & Noted

    private var calendarAllowed: Bool {
        Tools.named(EventPlan.name).map { app.settings.level($0) != .off } == true
    }

    private func calendarStops(for list: [FolderEntry]) -> [Stop] {
        list.compactMap { e -> Stop? in
            guard FolderCheck.date(e.value) != nil, FolderCheck.time(e.value) != nil else { return nil }
            let leg = Leg.of(e) ?? (e.kind == .appointment ? Leg(type: Leg.other, name: e.words) : nil)
            return leg.map { Stop(entry: e, leg: $0, start: e.value) }
        }
    }

    @ViewBuilder private func receiptPanel(_ f: Folder, _ r: FolderReceipt) -> some View {
        let liveEntries = f.entries.filter { r.entries.contains($0.id) && !$0.gone }.sorted { $0.id < $1.id }
        let stops = r.undone || r.action == "remove" ? [] : calendarStops(for: liveEntries)
        VStack(alignment: .leading, spacing: 8) {
            if r.undone {
                Text(r.action == "move" ? "Moved back" : "Taken out again").voice(.small, Ink.soft)
                if !r.mailTitle.isEmpty { Text(r.mailTitle).voice(.small, Ink.soft).strikethrough() }
            } else {
                switch r.action {
                case "move":
                    Text("Moved to \(r.move?.toName ?? "")").voice(.small, Ink.soft)
                    if !r.mailTitle.isEmpty { Text(r.mailTitle).voice(.strong).fixedSize(horizontal: false, vertical: true) }
                case "add":
                    Text("Added to \(f.shown)").voice(.small, Ink.soft)
                    if !r.mailTitle.isEmpty {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(r.mailTitle).voice(.strong)
                            if !r.mailMeta.isEmpty { Text(r.mailMeta).voice(.small, Ink.soft) }
                        }
                        .padding(10).frame(maxWidth: .infinity, alignment: .leading).background(Ink.ground).clipShape(.rect(cornerRadius: 8))
                    }
                    if r.reading {
                        Text("Reading it when your server answers").voice(.small, Ink.soft)
                    } else {
                        ForEach(liveEntries) { e in
                            let leg = Leg.of(e)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(leg?.title(e.words) ?? e.words).voice(.strong)
                                let v = FolderWords.value(e)
                                if !v.isEmpty { Text(v).voice(.small) }
                                if let addr = leg?.from.address.isEmpty == false ? leg?.from.address : leg?.to.address, !addr.isEmpty {
                                    Text(addr).voice(.small, Ink.soft)
                                }
                            }
                        }
                    }
                case "change":
                    Text(here ? "Changed in the folder" : "Changed in \(f.shown)").voice(.small, Ink.soft)
                    if let target = liveEntries.first {
                        let oldVal = r.oldEntries.first.map { let v = FolderWords.value($0); return v.isEmpty ? ($0.value.isEmpty ? $0.words : $0.value) : v } ?? ""
                        let newVal = { let v = FolderWords.value(target); return v.isEmpty ? (target.value.isEmpty ? target.words : target.value) : v }()
                        let named = { (v: String) in v == target.words ? v : "\(target.words) \(v)" }
                        if let old = r.oldEntries.first, !oldVal.isEmpty, oldVal != newVal, !FolderState.timed(old, target) { Changed(mark: "−", text: named(oldVal), color: Ink.redText, said: "Before: \(named(oldVal))", struck: true) }
                        if !newVal.isEmpty { Changed(mark: "+", text: named(newVal), color: Ink.green, said: "Now: \(named(newVal))") }
                    }
                case "remove":
                    Text("Taken out of \(f.shown)").voice(.small, Ink.soft)
                    let label = r.mailTitle.isEmpty ? (r.oldEntries.first.map { [$0.words, FolderState.shown($0)].filter { !$0.isBlank }.joined(separator: ", ") } ?? "") : r.mailTitle
                    if !label.isEmpty { Text(label).voice(.body, Ink.soft).strikethrough() }
                case "order":
                    Text(r.mailTitle.isEmpty ? "Kept in Your shopping" : r.mailTitle).voice(.small, Ink.soft)
                default:
                    Folded(entries: liveEntries, quote: !here)
                }
            }
            if !r.undone, f.state == .kept {
                receiptButtons(f, stops: stops)
            }
        }
        .padding(.horizontal, 14).padding(.top, 12).padding(.bottom, r.undone ? 12 : 4).frame(maxWidth: .infinity, alignment: .leading).card()
        .sheet(isPresented: $showCalendar) { TripCalendar(stops: stops) }
    }

    @ViewBuilder private func receiptButtons(_ f: Folder, stops: [Stop]) -> some View {
        let canCal = !stops.isEmpty && calendarAllowed
        let layout = type.isAccessibilitySize && canCal ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            Button("Undo") { undo(); AccessibilityNotification.Announcement("Taken out again").post() }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Undo, take this out of \(f.shown)")
            if canCal {
                Button("Add to calendar") { showCalendar = true }.buttonStyle(WordButton(color: Ink.redText))
            }
        }
    }

    private func told(_ f: Folder) -> some View {
        let stops = calendarStops(for: said)
        return VStack(alignment: .leading, spacing: 10) {
            Folded(entries: said, quote: !here)
            if !said.isEmpty, f.state == .kept {
                receiptButtons(f, stops: stops)
            }
        }
        .padding(.horizontal, 14).padding(.top, 12).padding(.bottom, said.isEmpty ? 12 : 4).frame(maxWidth: .infinity, alignment: .leading).card()
        .sheet(isPresented: $showCalendar) { TripCalendar(stops: stops) }
    }

    // MARK: Offered

    private func ticked(_ m: FolderMail) -> Bool { (m.place == .inside) != turned.contains(m.id) }
    private var kept: Set<Int> { Set(mails.filter(ticked).map(\.id)) }

    private func offer(_ f: Folder) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            head
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) { Text(f.shown).voice(.title); if !mails.isEmpty { Text(FolderWords.mails(kept.count)).voice(.small, Ink.soft) } }.accessibilityElement(children: .combine)
                ticks(mails.filter { $0.place == .inside }, first: 3)
                doubtful
                if !said.isEmpty { Stencil("What you said", Ink.soft).padding(.top, 4).accessibilityAddTraits(.isHeader); ticks(said, first: 3) { e in tick(!without.contains(e.id), { without.formSymmetricDifference([e.id]) }) { SaidLines(entry: e) } } }
                if mails.isEmpty { Text("No mail about it was found yet.").voice(.small) }
                Text(FolderWords.consent).voice(.small, Ink.soft)
                if !pictures.isEmpty { Text(pictures.count == 1 ? "The picture you sent goes in too." : "The pictures you sent go in too.").voice(.small) }
                Button("Keep this folder") { keep(f) }.buttonStyle(MainButton()).disabled(kept.isEmpty && said.allSatisfy { without.contains($0.id) })
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.amber, lineWidth: 2) }
        .accessibilityElement(children: .contain)
    }
    private var head: some View {
        Wrap(gap: 10) { Stencil("Folder", Ink.soft); HStack(spacing: 8) { Lamp(color: Ink.amber); Stencil("Not kept yet", Ink.text) } }
            .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).background(Ink.amberFill)
            .accessibilityElement(children: .ignore).accessibilityLabel("Folder. Not kept yet").accessibilityAddTraits(.isHeader)
    }
    @ViewBuilder private var doubtful: some View {
        let l = mails.filter { $0.place != .inside }
        if !l.isEmpty {
            Stencil("Not sure about", Ink.soft).padding(.top, 4).accessibilityAddTraits(.isHeader)
            ticks(l, first: 6)
        }
    }
    private func ticks(_ l: [FolderMail], first: Int) -> some View {
        ticks(l, first: first) { m in tick(ticked(m), { turned.formSymmetricDifference([m.id]) }) { MailLines(mail: m, why: m.place == .inside ? "" : FolderWords.why(m), mails: mails) } }
    }
    private func ticks<Row: Identifiable, Line: View>(_ l: [Row], first: Int, @ViewBuilder _ row: @escaping (Row) -> Line) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            FirstFew(all: l, first: first) { x in
                if x.id != l.first?.id { Rule() }
                row(x)
            }
        }
    }
    private func tick(_ on: Bool, _ turn: @escaping () -> Void, @ViewBuilder _ words: () -> some View) -> some View {
        let large = type.isAccessibilitySize
        // In large text the words need the line, or a number breaks in the middle.
        let place = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
        let words = words()
        return Button(action: turn) {
            place {
                Image(systemName: on ? "checkmark.square.fill" : "square").font(.title3).foregroundStyle(on ? Ink.redText : Ink.soft)
                words
            }
            .padding(.vertical, 10).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityAddTraits(.isToggle).accessibilityValue(on ? "On" : "Off")
    }
    private func keep(_ f: Folder) {
        let sent = pictures
        app.folders.keep(f, kept, without: without)
        if !sent.isEmpty { Task { if let why = await app.folders.bring(f, pictures: sent) { app.folders.notes[f.id] = why } } }
        router.path.append(.folder(f.id))
    }
}

/// The way to the page of a folder, under an answer.
struct FolderRow: View {
    let folder: Folder, open: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let locked = app.lock.isLocked(folder)
        Button(action: open) {
            HStack(spacing: 14) {
                // In large text the words need the line.
                if !type.isAccessibilitySize { Image(systemName: locked ? "lock.fill" : "tray.full").font(.title3).foregroundStyle(Ink.text).accessibilityHidden(true) }
                FolderLines(folder: folder, line: FolderWords.stands(folder, FolderState(folder.mails, folder.entries, cancels: folder.told.cancels, owed: folder.told.owed), today: Day(.now, .current), short: type.isAccessibilitySize, locked: locked), locked: locked, isNew: !locked && folder.state == .kept && folder.fresh > 0)
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 64).card().contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
    }
}
private struct FolderLines: View {
    let folder: Folder, line: String, locked: Bool
    /// The line tells of new mail, so it stands beside the mark of something new, as on a chat with an answer.
    let isNew: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(locked ? HealthWords.lockedRow(folder.shown) : folder.shown).voice(.strong).fixedSize(horizontal: false, vertical: true)
            if !line.isEmpty { HStack(alignment: .firstTextBaseline, spacing: 8) {
                if isNew { Lamp(color: Ink.green).firstLine(of: .smallStrong) }
                if type.isAccessibilitySize, let cut = line.range(of: ", ") {
                    VStack(alignment: .leading, spacing: 2) {
                        words(String(line[..<cut.upperBound]))
                        Text(String(line[cut.upperBound...])).voice(.small, Ink.soft)
                    }.fixedSize(horizontal: false, vertical: true)
                } else {
                    words(line).fixedSize(horizontal: false, vertical: true)
                }
            } }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
    private func words(_ s: String) -> some View { Text(s).voice(isNew ? .smallStrong : .small, isNew ? Ink.text : Ink.soft) }
}

/// One folder as the shared shelf rule sees it.
@MainActor func folderItem(_ f: Folder, app: AppModel) -> ShelfFolder {
    let s = FolderState(f.mails, f.entries, cancels: f.told.cancels, owed: f.told.owed)
    let n = s.next
    let b = app.folders.busy[f.id]
    let fresh = FolderState.fresh(f.mails, f.seen)
    let today = Day(.now, .current)
    let shopping = app.store.shopPage(for: f.id)?.isShopping == true
    let kind = f.kindName == Folder.tripKind ? "trip" : f.kindName == Folder.healthKind ? "health" : f.kindName == Folder.bills ? "bills" : f.isPeople ? "people" : shopping ? "shopping" : ""
    let orders = shopping ? app.store.shopPages.filter { $0.isOrder && $0.parentId == f.id }.count : 0
    let frame = f.kindName == Folder.tripKind ? s.frame(f.trip, line: f.shown, today: today) : nil
    let changed = [s.given.map(\.at).max(), f.mails.filter(\.isPaper).map(\.at).max()].compactMap { $0 }.max()
    return ShelfFolder(
        id: f.id.uuidString, name: f.shown, state: f.state == .closed ? "closed" : "kept",
        locked: app.lock.isLocked(f), order: false,
        next: n.map { FolderNext(yours: $0.yours, due: $0.by?.iso) },
        activity: Int64(max(f.created, max(f.mails.map(\.at).max() ?? .distantPast, s.given.map(\.at).max() ?? .distantPast)).timeIntervalSince1970),
        newMails: fresh.count, newMailAt: Int64((fresh.map(\.at).max() ?? .distantPast).timeIntervalSince1970),
        stepAt: Int64((n?.entry?.at ?? .distantPast).timeIntervalSince1970),
        lastMail: s.inside.max { $0.at < $1.at }.map { Day($0.at, .current).iso },
        busy: b?.runs == true, stop: app.folders.stop(f),
        lookedAt: f.isPeople || f.asksSome || f.checked.timeIntervalSince(f.created) < 1 ? nil : Int64(f.checked.timeIntervalSince1970),
        changed: changed.map { Day($0, .current).iso }, kind: kind,
        tripFrom: frame?.first?.iso, tripTo: frame?.last?.iso, orders: orders, mails: s.inside.count,
        tripClosed: f.kindName == Folder.tripKind && f.trip.closed,
        refunded: s.given.contains { $0.kind == .money && $0.label == "refund" && $0.current },
        closedOn: f.state == .closed && !f.told.closedOn.isEmpty ? f.told.closedOn : nil,
        todayCount: f.state == .closed ? 0 : FolderShelfRules.todayCount(s, today), line: f.isPeople ? People.Book(s.given, today: today).stand : nil)
}

/// The folders, above the chats, with the way to start one. The rule decides the rows and their order.
struct FolderShelf: View {
    let folders: [Folder]
    var home = true
    var inTurn: Set<String> = []
    var rename: (Folder) -> Void = { _ in }
    var share: (Folder) -> Void = { _ in }
    var tidy: () -> Void = {}
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var whole = false
    @State private var held: [String]? = nil

    private var today: Day { Day(.now, .current) }
    private func shownOrder(_ rows: [ShelfFolder]) -> [ShelfFolder] {
        let order = held ?? rows.map(\.id)
        return rows.sorted { a, b in
            let x = order.firstIndex(of: a.id) ?? Int.max, y = order.firstIndex(of: b.id) ?? Int.max
            return x < y
        }
    }

    var body: some View {
        let _ = app.shop.revision
        let items = folders.map { folderItem($0, app: app) }
        let byId = Dictionary(uniqueKeysWithValues: folders.map { ($0.id.uuidString, $0) })
        Group {
            if home {
                let rule = FolderShelfRules.home(items, today: today.iso, big: type.isAccessibilitySize, inTurn: inTurn)
                Section {
                    if type.isAccessibilitySize {
                        homeHeader.listRowSeparator(.hidden)
                        Rule().padding(.top, 4).listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16)).listRowBackground(Ink.ground).listRowSeparator(.hidden)
                    }
                    if folders.isEmpty {
                        Text("A folder keeps one matter, such as a repair or a trip.").voice(type.isAccessibilitySize ? .small : .body, Ink.soft).padding(.vertical, 4).plainRow().listRowSeparator(.hidden)
                        NavigationLink(value: Router.Page.newFolder) {
                            HStack(spacing: 12) {
                                if !type.isAccessibilitySize { Image(systemName: "plus").foregroundStyle(Ink.text).frame(minWidth: 24).accessibilityHidden(true) }
                                Text("New folder").voice(.strong)
                            }
                            .frame(minHeight: 48)
                        }
                        .plainRow()
                    }
                    if !folders.isEmpty, tidyAvailable(app), !tidyIdle { tidyAllRow }
                    faultLines(rule.faults)
                    ForEach(shownOrder(rule.rows)) { item in
                        if let f = byId[item.id] { row(f, item) }
                    }
                    if rule.allFolders > 0 {
                        Button { router.path.append(.folders) } label: {
                            allRow(rule)
                        }
                        .buttonStyle(.plain)
                        .plainRow()
                        .accessibilityLabel(allSpoken(rule.countLine))
                    }
                } header: {
                    // At the largest text the heading is tall; pinned, it would hide the rows under it.
                    if !type.isAccessibilitySize { homeHeader }
                }
                .onAppear { if held == nil { held = rule.rows.map(\.id) } }
                .onDisappear { held = nil }
            } else {
                if !folders.isEmpty, tidyAvailable(app) {
                    Section { tidyAllRow }
                }
                let groups = FolderShelfRules.page(items, today: today.iso)
                ForEach(groups, id: \.key) { g in
                    Section {
                        PlainSectionHeader(g.title).listRowSeparator(.hidden)
                        faultLines(g.faults)
                        let sorted = shownOrder(g.rows), rows = g.key == "closed" && !whole && sorted.count > 3 ? Array(sorted.prefix(3)) : sorted
                        ForEach(rows) { item in
                            if let f = byId[item.id] { row(f, item) }
                        }
                        if g.key == "closed" && rows.count < g.rows.count {
                            Button("Show \(g.rows.count - rows.count) more closed") { whole = true }
                                .buttonStyle(WordButton(color: Ink.text)).plainRow()
                        }
                    }
                    // A row changes its group when it must, but not its place among those that stay.
                    .onAppear { if held == nil { held = groups.flatMap(\.rows).map(\.id) } }
                    .onChange(of: router.path.last == .folders) { _, here in if here { held = groups.flatMap(\.rows).map(\.id) } }
                }
            }
        }
    }

    /// What a mailbox or the server wants, once above the folders that wait for it, with the way there.
    @ViewBuilder private func faultLines(_ all: [FolderFault]) -> some View {
        ForEach(all.prefix(FolderShelfRules.faultsShown), id: \.self) { f in
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Lamp(color: Ink.amber).firstLine(of: .small)
                VStack(alignment: .leading, spacing: 0) {
                    Text(f.words).voice(.small).fixedSize(horizontal: false, vertical: true).padding(.top, 10)
                    Button(f.action) { open(f) }.buttonStyle(WordButton()).accessibilityLabel(f.box.isEmpty ? f.action : "\(f.action). \(f.words)")
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 14).padding(.bottom, 4).background(Ink.raised, in: .rect(cornerRadius: 4)).plainRow().listRowSeparator(.hidden)
        }
        let more = FolderShelfRules.moreFaults(all)
        if !more.isEmpty {
            Button(more) { settings(.connections) }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("\(more), open Connections").plainRow().listRowSeparator(.hidden)
        }
    }
    private func open(_ f: FolderFault) {
        if f.action == FolderShelfRules.signIn, let b = app.mail.all.first(where: { String($0.id) == f.box }) { router.signingIn = b }
        else { settings(f.action == FolderShelfRules.settings ? .server : .connections) }
    }
    private func settings(_ at: ConnectionsFocus) { router.settingsFocus = at; router.showSettings = true }

    private var tidyIdle: Bool {
        if case .idle = app.folders.tidyAll { return true }
        return false
    }

    private var homeHeader: some View {
        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 2) {
                    Stencil("Folders")
                    if !folders.isEmpty {
                        Wrap(gap: 16) {
                            if tidyAvailable(app), tidyIdle { tidyAction }
                            newFolder
                        }
                    }
                }
            } else {
                HStack(spacing: 12) {
                    Stencil("Folders")
                    Spacer(minLength: 8)
                    if !folders.isEmpty {
                        if tidyAvailable(app), tidyIdle { tidyAction }
                        newFolder
                    }
                }
            }
        }
        .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 6).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.ground)
        .listRowInsets(EdgeInsets())
        .listRowBackground(Ink.ground)
    }

    private var tidyAction: some View {
        Button {
            app.folders.startTidyAll()
            tidy()
        } label: {
            Text("Tidy up").voice(.smallStrong, Ink.text).frame(minHeight: 44, alignment: .leading)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Tidy up all folders")
    }

    private var newFolder: some View {
        Button { router.path.append(.newFolder) } label: {
            Text("New folder").voice(.smallStrong, Ink.text).frame(minHeight: 44, alignment: .leading)
        }.buttonStyle(.plain)
    }
    /// The count stands beside the title. Without room for all of it the closed ones go first, then it takes the line below.
    private func allRow(_ rule: FolderHome) -> some View {
        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 2) {
                    allTitle(nil, rule)
                    ViewThatFits(in: .horizontal) { count(rule.countLine, rule); count(rule.countShort, rule) }
                }
            } else {
                ViewThatFits(in: .horizontal) {
                    allTitle(rule.countLine, rule)
                    allTitle(rule.countShort, rule)
                    VStack(alignment: .leading, spacing: 2) { allTitle(nil, rule); count(rule.countShort, rule) }
                }
            }
        }
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
    }
    private func allTitle(_ value: String?, _ rule: FolderHome) -> some View {
        HStack(spacing: 12) {
            Text("All folders").voice(.strong)
            Spacer(minLength: 8)
            if let value { count(value, rule) }
            Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
        }
    }
    private func count(_ value: String, _ rule: FolderHome) -> some View { Text(value).voice(.small, rule.moreNeed > 0 ? Ink.amberText : Ink.soft) }
    private func allSpoken(_ value: String) -> String {
        "All folders, \(value). Button"
    }

    @ViewBuilder private var tidyAllRow: some View {
        let phase = app.folders.tidyAll
        Button {
            switch phase {
            case .idle, .failed: app.folders.startTidyAll()
            default: break
            }
            tidy()
        } label: {
            HStack(spacing: 12) {
                if !type.isAccessibilitySize {
                    Image(systemName: "wand.and.stars").foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 6) {
                    Text("Tidy up all folders").voice(.strong).fixedSize(horizontal: false, vertical: true)
                    switch phase {
                    case .idle:
                        Text("Looks again at every open folder").voice(.small, Ink.soft)
                    case .reading(let d, let t):
                        Text("Reading \(d) of \(t) folders").voice(.small, Ink.soft)
                        GeometryReader { g in
                            let f = t > 0 ? max(0.04, min(1, Double(d) / Double(t))) : 0.04
                            ZStack(alignment: .leading) { Ink.line; Ink.amber.frame(width: g.size.width * f) }.frame(height: 6).clipShape(.rect(cornerRadius: 3))
                        }.frame(height: 6)
                    case .ready(let list):
                        if list.isEmpty {
                            Text("Nothing to change").voice(.small, Ink.soft)
                        } else {
                            HStack(spacing: 8) {
                                Lamp(color: Ink.amber)
                                Text(list.count == 1 ? "1 change to look at" : "\(list.count) changes to look at").voice(.smallStrong, Ink.text)
                            }
                        }
                    case .failed(let msg):
                        Text(msg).voice(.small, Ink.redText)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .plainRow()
    }

    private func row(_ f: Folder, _ item: ShelfFolder) -> some View {
        let locked = app.lock.isLocked(f)
        return HStack(spacing: 4) {
            Button { router.path.append(.folder(f.id)) } label: {
                HStack(spacing: 12) {
                    if !type.isAccessibilitySize { Image(systemName: locked ? "lock.fill" : "tray.full").foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true) }
                    FolderLines(folder: f, line: line(f, item), locked: locked, isNew: FolderShelfRules.isNew(item))
                }
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .combine)
            .accessibilityLabel(FolderWords.spokenRow(f.shown, line(f, item), locked: locked))
            .accessibilityActions {
                if locked {
                    Button(HealthWords.unlock) { Task { _ = await app.lock.unlock() } }
                    Button("Delete") { deleteLocked(f) }
                } else {
                    Button("Rename") { rename(f) }
                }
            }
            .contextMenu { menuItems(f) }
            Menu { menuItems(f) } label: {
                Image(systemName: "ellipsis").font(.body).foregroundStyle(Ink.soft).frame(width: 44, height: 44).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityLabel("More for \(f.shown)")
        }
        .plainRow()
    }
    @ViewBuilder private func menuItems(_ f: Folder) -> some View {
        if app.lock.isLocked(f) {
            Button(HealthWords.unlock, systemImage: "lock.open") { Task { _ = await app.lock.unlock() } }
            Button("Delete", systemImage: "trash", role: .destructive) { deleteLocked(f) }
        } else {
            Button("Rename", systemImage: "pencil") { rename(f) }
            if f.state == .closed { Button("Open again", systemImage: "tray.full") { app.folders.open(f) } }
            else { Button("Close folder", systemImage: "archivebox") { app.folders.close(f) } }
            if !f.isPeople { Button("Share as PDF", systemImage: "square.and.arrow.up") { share(f) } }
            Button("Delete folder", systemImage: "trash", role: .destructive) { app.folders.remove(f) }
        }
    }
    private func deleteLocked(_ f: Folder) {
        Task {
            guard await app.lock.authenticate(reason: HealthWords.lockReason) else { return }
            app.folders.remove(f)
        }
    }
    private func line(_ f: Folder, _ item: ShelfFolder) -> String {
        FolderWords.shelf(item, busy: f.state == .kept ? app.folders.busy[f.id] : nil, today: today, short: type.isAccessibilitySize)
    }
}


/// The card a tidy in a chat shows: how many changes to look at, and the way to the list.
struct TidyChatCard: View {
    let count: Int
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var over: Over?
    /// What the cover shows lives here, see `TidyList`.
    struct Over: Identifiable { let router: Router, list = TidyList(); var id: ObjectIdentifier { ObjectIdentifier(router) } }
    /// A chat that still answers goes on without the cover.
    private func leave() { over?.router.path = []; over = nil }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(count == 0 ? "Your folders look right. Nothing to change." : "Tidy up: \(count) \(count == 1 ? "change" : "changes") to look at").voice(.strong).fixedSize(horizontal: false, vertical: true)
            Button("Look at the changes") { if router.exchange == nil { router.path.append(.tidy(nil)) } else { over = Over(router: Router(app, over: router)) } }.buttonStyle(OutlineButton())
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        // The sheet of a question hides the pages under it, so there the list lies over the sheet.
        .fullScreenCover(item: Binding { over } set: { if $0 == nil { leave() } }) { TidyCover(over: $0, close: leave) }
    }
}

/// The list over the sheet of a question, with a router of its own: what is looked at there lies over the list, and Back leads to it.
private struct TidyCover: View {
    let over: TidyChatCard.Over, close: () -> Void
    @State private var path: [Router.Page]
    init(over: TidyChatCard.Over, close: @escaping () -> Void) { self.over = over; self.close = close; _path = State(initialValue: over.router.path) }
    var body: some View {
        NavigationStack(path: $path) {
            FolderTidyView(focus: nil, close: close, look: { path.append($0) }, held: over.list)
                .navigationDestination(for: Router.Page.self) { Router.pageView($0, router: over.router) }
        }
        .environment(over.router)
        .onChange(of: path) { over.router.path = path }
        .onChange(of: over.router.path) { path = over.router.path }
    }
}
