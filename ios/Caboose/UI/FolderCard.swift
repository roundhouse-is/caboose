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
    static func label(_ e: FolderEntry) -> String {
        func own(_ other: String) -> String { e.words.isBlank ? other : e.words }
        if e.kind == .person { return own("Contact") }
        return switch e.label {
        case "case": "Case number"
        case "order": "Order number"
        case "serial": "Serial number"
        case "tracking": "Parcel number"
        case "phone": "Phone"
        case "account": "Account"
        case "address": "Address"
        default: own("Number")
        }
    }
    static func day(_ d: Date, now: Date = .now, zone: TimeZone = .current) -> String { let a = Day(d, zone); return a.year == Day(now, zone).year ? a.short : a.long }
    static func checked(_ d: Date, now: Date = .now, zone: TimeZone = .current) -> String {
        let a = Day(d, zone), b = Day(now, zone), when = a == b ? "today" : a == b.plus(days: -1) ? "yesterday" : "on \(day(d, now: now, zone: zone))"
        var style = Date.FormatStyle.dateTime.hour().minute()
        style.timeZone = zone
        return "Mail checked \(when) at \(d.formatted(style))"
    }
    static func from(_ m: FolderMail) -> String { m.own ? "You" : m.name.isBlank ? m.sender : m.name }
    static func subject(_ m: FolderMail) -> String { m.subject.isBlank ? "No subject" : m.subject }
    static func busy(_ b: FolderDesk.Busy) -> String { b.of == 0 || b.done == b.of ? "Writing down where it stands" : "Read \(b.done) of \(mails(b.of))" }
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
            case .kept: if let folder { row(folder) }
            case .offer: if let folder { offer(folder) }
            default: Text("This folder is no longer here.").voice(.small, Ink.soft)
            }
        }
        .onChange(of: folder?.turns, initial: true) { mails = folder?.state == .offer ? folder?.mails ?? [] : [] }
    }

    // MARK: Kept

    private func row(_ f: Folder) -> some View {
        Button { router.path.append(.folder(f.id)) } label: {
            HStack(spacing: 14) {
                Image(systemName: "tray.full").font(.title3).foregroundStyle(Ink.text).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) { Text(f.name).voice(.strong); Text("Folder, \(FolderWords.mails(f.inside))").voice(.small, Ink.soft) }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 64).card().contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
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
                Text("Caboose keeps copies of these mails on this iPhone, and your server reads the ticked ones. Delete the folder and the copies go too.").voice(.small, Ink.soft)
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

/// The folders, above the chats. Nothing when there are none.
struct FolderShelf: View {
    let folders: [Folder]
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if !folders.isEmpty { Section { ForEach(folders) { row($0) } } header: { Stencil("Folders").padding(.top, 8) } }
    }
    private func row(_ f: Folder) -> some View {
        NavigationLink(value: Router.Page.folder(f.id)) {
            HStack(spacing: 12) {
                // In large text the words need the line.
                if !type.isAccessibilitySize { Image(systemName: "tray.full").foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true) }
                VStack(alignment: .leading, spacing: 3) { Text(f.name).voice(.strong); Text(line(f)).voice(.small, Ink.faint) }.frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(minHeight: 48)
        }
        .plainRow()
    }
    private func line(_ f: Folder) -> String {
        guard let b = app.folders.busy[f.id] else { return FolderWords.mails(f.inside) }
        return b.fault.isEmpty ? FolderWords.busy(b) : "Not finished. Open it to try again."
    }
}
