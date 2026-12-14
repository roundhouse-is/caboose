import SwiftData
import SwiftUI

/// The words on the card and the pages of a folder.
enum FolderWords {
    static func mails(_ n: Int) -> String { n == 1 ? "1 mail" : "\(n) mails" }
    static func why(_ m: FolderMail) -> String {
        switch m.why {
        case .failed: "Your mail provider says this sender may be forged"
        case .sender: "From a sender that is new to this folder"
        case .number: "It has another number: \(m.number)"
        case .two: "You have two folders with this sender"
        case .unsure, nil: "It does not say clearly what it is about"
        }
    }
    /// Where a tap on `e` leads, for VoiceOver.
    static func opens(_ e: FolderEntry) -> String { e.posted ? "Opens its letter" : "Opens its mail" }
    static func label(_ e: FolderEntry) -> String {
        func own(_ other: String) -> String { e.words.isBlank ? other : e.words }
        return e.kind == .person ? own("Contact") : kinds.first { $0.0 == e.label }?.1 ?? own("Number")
    }
    /// What the model may call a number, as the person reads it.
    static let kinds = [("case", "Case number"), ("order", "Order number"), ("serial", "Serial number"), ("tracking", "Parcel number"), ("phone", "Phone"), ("account", "Account"), ("address", "Address")]
    /// The day, amount or last day of an entry.
    static func value(_ e: FolderEntry) -> String { e.kind == .step ? FolderCheck.date(e.due).map { "By \($0.full)" } ?? "" : FolderState.shown(e) }
    /// An entry in one line, as in: Repair ready: Monday 11 January 2027.
    static func line(_ e: FolderEntry) -> String {
        let v = value(e)
        if v.isEmpty || e.words.isBlank { return v.isEmpty ? e.words : v }
        return e.kind == .step ? "\(e.words), \(v.prefix(1).lowercased())\(v.dropFirst())" : "\(e.words): \(v)"
    }
    /// Where an entry comes from that the person said in a chat.
    static func said(_ e: FolderEntry) -> String { "You said this on \(day(e.at)): \"\(e.quote)\"" }
    static let consent = "Caboose keeps copies of these mails on this iPhone, and your server reads the ticked ones. New mails that fit are copied and read too, until you close or delete the folder. Deleting it also deletes the copies."
    static func news(_ n: Int) -> String { n == 1 ? "1 new mail" : "\(n) new mails" }
    static func day(_ d: Date, now: Date = .now, zone: TimeZone = .current) -> String { let a = Day(d, zone); return a.year == Day(now, zone).year ? a.short : a.long }
    static func checked(_ d: Date, now: Date = .now, zone: TimeZone = .current) -> String {
        let a = Day(d, zone), b = Day(now, zone), when = a == b ? "today" : a == b.plus(days: -1) ? "yesterday" : "on \(day(d, now: now, zone: zone))"
        var style = Date.FormatStyle.dateTime.hour().minute()
        style.timeZone = zone
        return "Mail checked \(when) at \(d.formatted(style))"
    }
    static func from(_ m: FolderMail) -> String { m.own ? "You" : m.name.isBlank ? m.sender : m.name }
    static func subject(_ m: FolderMail) -> String { m.subject.isBlank ? "No subject" : m.subject }
    static func kept(_ f: Folder) -> String { (f.state == .closed ? "Closed folder" : "Folder") + (f.inside == 0 ? "" : ", \(mails(f.inside))") }
    static func busy(_ b: FolderDesk.Busy) -> String { b.looking ? "Looking for new mails" : b.of == 0 || b.done == b.of ? "Writing down where it stands" : "Read \(b.done) of \(mails(b.of))" }
}

/// Who wrote a mail, what about and when. A doubtful one shows the address, since anybody can take any name.
struct MailLines: View {
    let mail: FolderMail
    var why = ""
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(FolderWords.subject(mail)).voice(.strong)
            Text("\(FolderWords.from(mail)), \(FolderWords.day(mail.at))").voice(.small, Ink.soft)
            if !why.isEmpty { Text(mail.sender).voice(.small, Ink.soft); Text(why).voice(.small, Ink.amberText) }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The first few of some rows, and the rest after a tap.
struct FirstFew<Row: Identifiable, Content: View>: View {
    let all: [Row]
    var first = 6
    @ViewBuilder let row: (Row) -> Content
    @State private var whole = false
    private var cut: Bool { !whole && all.count > first + 1 }
    var body: some View {
        ForEach(cut ? Array(all.prefix(first)) : all) { row($0) }
        if cut { Button("Show \(all.count - first) more") { whole = true }.buttonStyle(WordButton(color: Ink.text)).plainRow() }
    }
}

/// The card in a chat: what was found, and the one button that keeps it. After that it is the way to the page.
struct FolderCard: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @Environment(Router.self) private var router
    @Query private var found: [Folder]
    @State private var mails: [FolderMail] = []
    /// The mails whose tick the person has changed.
    @State private var turned: Set<Int> = []

    init(id: UUID?) {
        let id = id ?? UUID()
        _found = Query(filter: #Predicate { $0.id == id })
    }
    private var folder: Folder? { found.first.flatMap { $0.state == .removed ? nil : $0 } }

    var body: some View {
        Group {
            switch folder?.state {
            case .kept, .closed: if let folder { FolderRow(folder: folder) { router.path.append(.folder(folder.id)) } }
            case .offer: if let folder { offer(folder) }
            default: Text("This folder is no longer here.").voice(.small, Ink.soft)
            }
        }
        .onChange(of: folder?.turns, initial: true) { mails = folder?.state == .offer ? folder?.mails ?? [] : [] }
    }

    // MARK: Offered

    private func ticked(_ m: FolderMail) -> Bool { (m.place == .inside) != turned.contains(m.id) }
    private var kept: Set<Int> { Set(mails.filter(ticked).map(\.id)) }

    private func offer(_ f: Folder) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            head
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) { Text(f.name).voice(.title); Text(FolderWords.mails(kept.count)).voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
                ticks(mails.filter { $0.place == .inside }, first: 3)
                doubtful
                Text(FolderWords.consent).voice(.small, Ink.soft)
                Button("Keep this folder") { keep(f) }.buttonStyle(MainButton()).disabled(kept.isEmpty)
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
        VStack(alignment: .leading, spacing: 0) {
            FirstFew(all: l, first: first) { m in
                if m.id != l.first?.id { Rule() }
                tick(m)
            }
        }
    }
    private func tick(_ m: FolderMail) -> some View {
        let on = ticked(m), large = type.isAccessibilitySize
        // In large text the words need the line, or a number breaks in the middle.
        let place = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
        return Button { turned.formSymmetricDifference([m.id]) } label: {
            place {
                Image(systemName: on ? "checkmark.square.fill" : "square").font(.title3).foregroundStyle(on ? Ink.redText : Ink.soft)
                MailLines(mail: m, why: m.place == .inside ? "" : FolderWords.why(m))
            }
            .padding(.vertical, 10).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityAddTraits(.isToggle).accessibilityValue(on ? "On" : "Off")
    }
    private func keep(_ f: Folder) {
        app.folders.keep(f, kept)
        router.path.append(.folder(f.id))
    }
}

/// The way to the page of a folder, under an answer.
struct FolderRow: View {
    let folder: Folder, open: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        Button(action: open) {
            HStack(spacing: 14) {
                // In large text the words need the line.
                if !type.isAccessibilitySize { Image(systemName: "tray.full").font(.title3).foregroundStyle(Ink.text).accessibilityHidden(true) }
                FolderLines(folder: folder, line: FolderWords.kept(folder))
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 64).card().contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
    }
}
private struct FolderLines: View {
    let folder: Folder, line: String
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(folder.name).voice(.strong)
            Text(line).voice(.small, Ink.soft)
            if folder.state == .kept, folder.fresh > 0 { HStack(spacing: 8) { Lamp(color: Ink.amber); Text(FolderWords.news(folder.fresh)).voice(.smallStrong) } }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The folders, above the chats. Nothing when there are none.
struct FolderShelf: View {
    /// The open ones first.
    let folders: [Folder]
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var whole = false
    /// Closed ones come last and may be many.
    private static let closed = 2
    private var shown: ArraySlice<Folder> {
        let most = folders.count { $0.state == .kept } + Self.closed
        return folders.prefix(whole || folders.count <= most + 1 ? folders.count : most)
    }
    var body: some View {
        if !folders.isEmpty {
            Section {
                ForEach(shown) { row($0) }
                if shown.count < folders.count { Button("Show \(folders.count - shown.count) more closed") { whole = true }.buttonStyle(WordButton(color: Ink.text)).plainRow() }
            } header: { Stencil("Folders").padding(.top, 8) }
        }
    }
    private func row(_ f: Folder) -> some View {
        NavigationLink(value: Router.Page.folder(f.id)) {
            HStack(spacing: 12) {
                if !type.isAccessibilitySize { Image(systemName: "tray.full").foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true) }
                FolderLines(folder: f, line: line(f))
            }
            .frame(minHeight: 48)
        }
        .plainRow()
    }
    private func line(_ f: Folder) -> String {
        guard f.state == .kept, let b = app.folders.busy[f.id] else { return f.state == .closed ? FolderWords.kept(f) : FolderWords.mails(f.inside) }
        return b.runs ? FolderWords.busy(b) : "Not finished. Open it to try again."
    }
}
