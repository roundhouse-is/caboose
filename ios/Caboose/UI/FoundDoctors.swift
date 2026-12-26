import SwiftUI
import UIKit

/// One found doctor of a list: `key` is its entry id in a folder.
struct FoundDoctor: Identifiable { let key: Int, info: DoctorFind.CandidateInfo; var id: Int { key } }

/// Found doctors, folded: one row each, one opened at a time, and the far or unknown ones and those not for the person in last rows.
/// The same parts as on Android, see docs/design/not-for-me.md.
struct FoundDoctorList: View {
    let shown: DoctorFind.Shown<FoundDoctor>
    let origin: Spot?
    let open: Bool
    /// In a card of its own; false inside a card that has one.
    var boxed = true
    let onMyDoctor: (FoundDoctor) -> Void
    let onBook: (FoundDoctor) -> Void
    let onNotForMe: (FoundDoctor) -> Void
    let onSuggestAgain: (NotForMe.Place) -> Void

    @State private var opened: Int?
    @State private var restOpen = false
    @State private var hiddenOpen = false

    var body: some View {
        let rows = shown.rows
        let first = shown.fold.shown.map { rows[$0] }, rest = shown.fold.rest.map { rows[$0] }
        let list = restOpen ? first + rest : first
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(list.enumerated()), id: \.element.key) { i, d in
                if i > 0 { Rule() }
                if opened == d.key {
                    OpenedDoctor(d: d, origin: origin, open: open, onClose: { opened = nil }, onMyDoctor: { onMyDoctor(d) }, onBook: { onBook(d) },
                                 onNotForMe: { opened = nil; onNotForMe(d) })
                } else {
                    FoldedDoctor(d: d, origin: origin) { opened = d.key }
                }
            }
            if !rest.isEmpty && !restOpen {
                if !list.isEmpty { Rule() }
                LastRow(text: shown.fold.restLine, down: false) { restOpen = true }
            }
            if !shown.hidden.isEmpty {
                if !list.isEmpty || !rest.isEmpty { Rule() }
                LastRow(text: NotForMe.hiddenLine(shown.hidden.count), down: hiddenOpen) { hiddenOpen.toggle() }
                if hiddenOpen {
                    ForEach(shown.hidden, id: \.self) { p in
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 8) { hiddenName(p); Spacer(minLength: 8); again(p) }
                            VStack(alignment: .leading, spacing: 0) { hiddenName(p); again(p) }
                        }
                        .padding(.horizontal, 14).padding(.bottom, 8)
                    }
                }
            }
        }
        .modifier(Boxed(on: boxed))
    }

    private struct Boxed: ViewModifier {
        let on: Bool
        func body(content: Content) -> some View { if on { content.card() } else { content.padding(.horizontal, -14) } }
    }

    private func hiddenName(_ p: NotForMe.Place) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(p.name).voice(.body).fixedSize(horizontal: false, vertical: true)
            if !p.address.isEmpty { Text(p.address).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        }
    }
    private func again(_ p: NotForMe.Place) -> some View {
        Button(NotForMe.suggestAgain) { onSuggestAgain(p) }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("\(NotForMe.suggestAgain): \(p.name)")
    }
}

private struct Chevron: View {
    var down = false
    var body: some View { Image(systemName: down ? "chevron.down" : "chevron.right").voice(.small, Ink.soft).accessibilityHidden(true) }
}

private struct LastRow: View {
    let text: String, down: Bool, action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Text(text).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                Chevron(down: down)
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

private struct FlagLine: View {
    let title: String
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Image(systemName: "exclamationmark.triangle").foregroundStyle(Ink.redText).accessibilityHidden(true)
            Text(title).voice(.smallStrong, Ink.redText).fixedSize(horizontal: false, vertical: true)
        }
    }
}

private struct FoldedDoctor: View {
    let d: FoundDoctor, origin: Spot?, onOpen: () -> Void
    var body: some View {
        let f = DoctorFind.folded(d.info, origin)
        Button(action: onOpen) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(Hyphens.soft(f.name)).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityLabel(f.name)
                    if !f.line.isEmpty { Text(f.line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    if !f.flag.isEmpty { FlagLine(title: f.flag) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Chevron()
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint("Open")
        .id("doctor:\(f.name)")
    }
}

private struct OpenedDoctor: View {
    let d: FoundDoctor, origin: Spot?, open: Bool
    let onClose: () -> Void, onMyDoctor: () -> Void, onBook: () -> Void, onNotForMe: () -> Void
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type

    private func fact(_ label: String, _ value: String, _ flag: DoctorFind.Flag?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Stencil(label, Ink.soft)
            if let flag { FlagLine(title: value); if !flag.detail.isEmpty { Text(flag.detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) } }
            else { Text(value).voice(.body).fixedSize(horizontal: false, vertical: true) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func maps() {
        let info = d.info
        let q = info.lat != nil && info.lon != nil ? "\(info.lat!),\(info.lon!)" : info.address
        guard !q.isEmpty, let u = URL(string: "http://maps.apple.com/?daddr=\(QueryText.of(q))") else { return }
        openURL(u)
    }

    var body: some View {
        let info = d.info, rows = DoctorFind.card(info, origin: origin), km = DoctorFind.km(info, origin)
        let name = info.name.isBlank ? info.practice.trimmingCharacters(in: .whitespacesAndNewlines) : info.name.trimmingCharacters(in: .whitespacesAndNewlines)
        let blocked = DoctorFind.isExcluded(info)
        VStack(alignment: .leading, spacing: 7) {
            Button(action: onClose) {
                HStack(spacing: 8) {
                    Text(Hyphens.soft(name)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityLabel(name).frame(maxWidth: .infinity, alignment: .leading)
                    Chevron(down: true)
                }
                .frame(minHeight: 44).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Fold").id("doctor:\(name)")
            let kind = DoctorFind.kindLine(info, rows)
            if !kind.isEmpty { Text(kind).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if !info.address.isBlank { Text(info.address.trimmingCharacters(in: .whitespacesAndNewlines)).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if let km {
                HStack(spacing: 0) {
                    Text("\(NotForMe.km(km * 1000)) \u{00B7} ").voice(.body)
                    Button(HealthWords.directions, action: maps).buttonStyle(WordButton())
                }
            }
            if rows.newPatients != HealthWords.newPatientsUnknown { fact(HealthWords.newPatients, rows.newPatients, rows.rowFlags["new_patients"]) }
            if rows.hours != HealthWords.hoursNotFound {
                let now = DoctorFind.openNow(info)
                fact(HealthWords.openNow, now.isEmpty ? rows.hours : now.prefix(1).uppercased() + now.dropFirst(), rows.rowFlags["hours"])
            }
            if rows.insurance != HealthWords.notStated { fact(HealthWords.insuranceQ, rows.insurance, rows.rowFlags["insurance"]) }
            if rows.booking != HealthWords.notStated { fact(HealthWords.howToBook, rows.booking, rows.rowFlags["booking"]) }
            if rows.languages != HealthWords.notStated { fact(HealthWords.languagesQ, rows.languages, rows.rowFlags["languages"]) }
            if rows.reviews.first != HealthWords.noReviews {
                VStack(alignment: .leading, spacing: 2) {
                    Stencil(HealthWords.reviews, Ink.soft)
                    ForEach(rows.reviews, id: \.self) { Text($0).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    ForEach(rows.themes, id: \.self) { t in
                        Text("\(HealthWords.peopleReport): \(t.prefix(1).lowercased() + t.dropFirst())").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            if !rows.flags.isEmpty {
                VStack(alignment: .leading, spacing: 3) {
                    Stencil(HealthWords.redFlags, Ink.soft)
                    ForEach(rows.flags, id: \.title) { f in
                        FlagLine(title: f.title)
                        if !f.detail.isEmpty { Text(f.detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    }
                }
            }
            let notFound = DoctorFind.notFound(info, rows)
            if !notFound.isEmpty { Text(notFound).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if open {
                Group {
                    if type.isAccessibilitySize {
                        VStack(spacing: 8) { book(blocked, name); mine(name) }
                    } else {
                        HStack(spacing: 8) { mine(name); book(blocked, name) }
                    }
                }
                .padding(.top, 2)
                Button(action: onNotForMe) { Text(NotForMe.notForMe).underline() }
                    .buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("\(NotForMe.notForMe): \(name)")
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 8)
    }

    @ViewBuilder private func book(_ blocked: Bool, _ name: String) -> some View {
        let fill = type.isAccessibilitySize
        if blocked {
            Button(HealthWords.book, action: onBook).buttonStyle(OutlineButton(fill: fill, inline: !fill)).accessibilityLabel("\(HealthWords.book) \(name)")
        } else {
            Button(HealthWords.book, action: onBook).buttonStyle(MainButton()).accessibilityLabel("\(HealthWords.book) \(name)")
        }
    }
    private func mine(_ name: String) -> some View {
        Button(HealthWords.myDoctor, action: onMyDoctor).buttonStyle(OutlineButton(fill: type.isAccessibilitySize, inline: !type.isAccessibilitySize))
            .accessibilityLabel("\(HealthWords.myDoctor): \(name)")
    }
}

/// An exact string a person may copy: an address or a number, in a box, copied with a tap.
struct CopyBox: View {
    let text: String
    var body: some View {
        Button {
            UIPasteboard.general.string = text
            AccessibilityNotification.Announcement(Chips.copied(text)).post()
        } label: {
            Text(text).voice(.mono).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
                .padding(.horizontal, 6).padding(.vertical, 3)
                .background(Ink.raised, in: .rect(cornerRadius: 6)).overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.edge, lineWidth: 1) }
                .frame(minHeight: 44).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityHint(Chips.copy(text))
    }
}

/// Your doctors: Your practice first, then one row per kind, each opening its sheet, and Add a doctor.
struct YourDoctorsPart: View {
    let folder: Folder
    let open: Bool
    let onPractice: () -> Void
    let onDoctor: (FolderEntry) -> Void
    let onAdd: () -> Void
    @Environment(\.openURL) private var openURL

    private struct Row: Identifiable { let id: String, label: String, name: String, under: String, address: String, phone: String, site: String, away: String?, tap: () -> Void }

    private var rows: [Row] {
        var out: [Row] = []
        let all = FolderPapers.counted(folder.mails, folder.entries)
        if let p = all.first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone && !$0.value.isBlank }) {
            let i = HealthOrders.parsePractice(p)
            out.append(Row(id: "practice", label: HealthWords.yourPractice, name: p.value, under: p.words, address: i.address, phone: i.phone, site: i.site.isEmpty ? i.page : i.site, away: nil, tap: onPractice))
        }
        let own = all.filter(HealthPeople.isOwnDoctor).sorted { a, b in
            let ga = HealthPeople.parse(a).role == "gp", gb = HealthPeople.parse(b).role == "gp"
            return ga != gb ? ga : a.id < b.id
        }
        let notices = HealthPage.currentNotices(all, today: Day(.now, .current))
        for e in own {
            let i = HealthPeople.parse(e)
            out.append(Row(id: "doctor:\(e.id)", label: HealthPeople.roleLabel(i.role), name: e.value.isBlank ? e.words : e.value, under: e.value.isBlank ? "" : e.words,
                           address: i.address, phone: i.phone, site: i.site, away: HealthPeople.awayLine(e, notices: notices), tap: { onDoctor(e) }))
        }
        return out
    }

    var body: some View {
        if open || !rows.isEmpty { part }
    }

    @ViewBuilder private var part: some View {
        Stencil(HealthWords.yourDoctors).fixedSize(horizontal: false, vertical: true).padding(.top, 24).accessibilityAddTraits(.isHeader)
            .plainRow().listRowSeparator(.hidden).id(HealthWords.yourDoctors)
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(rows.enumerated()), id: \.element.id) { n, r in
                if n > 0 { Rule() }
                VStack(alignment: .leading, spacing: 4) {
                    Button(action: r.tap) {
                        VStack(alignment: .leading, spacing: 4) {
                            Stencil(r.label, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            Text(Hyphens.soft(r.name)).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityLabel(r.name)
                            if !r.under.isBlank { Text(r.under).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            if let away = r.away { Text(away).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).disabled(!open).accessibilityHint(open ? "Change" : "")
                    if !r.address.isBlank || !r.phone.isBlank {
                        Wrap(gap: 8) {
                            if !r.address.isBlank { CopyBox(text: r.address) }
                            if !r.phone.isBlank { CopyBox(text: r.phone) }
                        }
                    }
                    if !r.site.isBlank {
                        let host = NotForMe.host(r.site)
                        Button(host) { if let u = URL(string: r.site.hasPrefix("http") ? r.site : "https://\(r.site)") { openURL(u) } }
                            .buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("\(HealthWords.webPage): \(host)")
                    }
                }
                .padding(14)
            }
            if open {
                if !rows.isEmpty { Rule() }
                Button(HealthWords.addDoctor, action: onAdd).buttonStyle(OutlineButton(inline: true)).padding(14)
            }
        }
        .card()
        .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
    }
}

/// What the doctor sheet saves.
struct DoctorFields { let kind: String, name: String, words: String, address: String, phone: String, site: String }

/// Add a doctor, or change one of Your doctors: Paste their details first, then the fields.
struct DoctorSheet: View {
    let current: FolderEntry?
    let paste: (String) async throws -> HealthPeople.Pasted
    let onTakeOut: (() -> Void)?
    let onSaved: (DoctorFields) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var kind: String
    @State private var name: String
    @State private var words: String
    @State private var address: String
    @State private var phone: String
    @State private var site: String
    @State private var busy = false
    @State private var fault = ""

    init(current: FolderEntry?, paste: @escaping (String) async throws -> HealthPeople.Pasted, onTakeOut: (() -> Void)?, onSaved: @escaping (DoctorFields) -> Void) {
        self.current = current; self.paste = paste; self.onTakeOut = onTakeOut; self.onSaved = onSaved
        let info = current.map(HealthPeople.parse) ?? PersonInfo()
        _kind = State(initialValue: info.role.isEmpty ? "" : HealthWords.kindLabel(info.role))
        _name = State(initialValue: current?.value ?? ""); _words = State(initialValue: current?.words ?? "")
        _address = State(initialValue: info.address); _phone = State(initialValue: info.phone); _site = State(initialValue: info.site)
    }

    private func pasteNow() {
        guard !busy else { return }
        let text = UIPasteboard.general.string ?? ""
        if text.isBlank { fault = HealthWords.nothingToPaste; return }
        busy = true; fault = ""
        Task {
            defer { busy = false }
            do {
                let p = try await paste(text)
                if p == HealthPeople.Pasted() { fault = HealthWords.pasteFailed }
                if !p.kind.isEmpty { kind = p.kind }
                if !p.name.isEmpty { name = p.name } else if !p.practice.isEmpty { name = p.practice }
                if !p.practice.isEmpty && !p.name.isEmpty { words = p.practice }
                if !p.address.isEmpty { address = p.address }
                if !p.phone.isEmpty { phone = p.phone }
                if !p.site.isEmpty { site = p.site }
            } catch { fault = HealthWords.pasteFailed }
        }
    }

    private func field(_ label: String, _ text: Binding<String>, _ hint: String, keys: UIKeyboardType = .default) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Stencil(label, Ink.soft)
            TextField(label, text: text, prompt: Text(hint).foregroundStyle(Ink.faint)).voice(.body).keyboardType(keys).padding(12).card(Ink.edge).accessibilityLabel(label)
        }
    }

    private var buttons: some View {
        ButtonPairView {
            Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton(fill: true))
            Button(HealthWords.save) {
                let t = { (s: String) in s.trimmingCharacters(in: .whitespacesAndNewlines) }
                onSaved(DoctorFields(kind: t(kind), name: t(name), words: t(words), address: t(address), phone: t(phone), site: t(site)))
                dismiss()
            }.buttonStyle(MainButton()).disabled(name.isBlank)
        }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Button(action: pasteNow) {
                        VStack(alignment: .leading, spacing: 4) {
                            if busy {
                                HStack(spacing: 8) { ProgressView().controlSize(.small).tint(Ink.soft); Text(HealthWords.pasteDetails).voice(.strong) }
                            } else { Text(HealthWords.pasteDetails).voice(.strong) }
                            Text(HealthWords.pasteDetailsLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).padding(14).background(Ink.raised, in: .rect(cornerRadius: 14)).contentShape(.rect)
                    }
                    .buttonStyle(.plain).disabled(busy).accessibilityElement(children: .combine)
                    if !fault.isEmpty { Text(fault).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
                    field(HealthWords.whatTheyAre, $kind, HealthWords.whatTheyAreHint)
                    field(HealthWords.doctorName, $name, "Dr Jonas Feld")
                    field(HealthWords.address, $address, HealthWords.addressHint)
                    field(HealthWords.phoneNumber, $phone, "0555 2290 75", keys: .phonePad)
                    field(HealthWords.webPage, $site, HealthWords.webPageHint, keys: .URL)
                    if let onTakeOut {
                        Button(HealthWords.takeOutDoctor) { onTakeOut(); dismiss() }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("\(HealthWords.takeOutDoctor): \(name)")
                    }
                    if type.isAccessibilitySize { buttons.padding(.top, 6) }
                }.padding(20).id("end")
            }
            #if DEBUG
            .seedScroll()
            #endif
            .grounded().navigationTitle(current == nil ? HealthWords.addDoctor : HealthWords.editDoctor).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !type.isAccessibilitySize { buttons.padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() } }
            }
        }
        .presentationDetents([.large])
    }
}

/// A name with soft hyphens at the places the hyphenation dictionary allows, so a long word such as "Hausarztpraxis" wraps
/// with a hyphen at the largest text instead of breaking anywhere. Screen readers skip the soft hyphens.
enum Hyphens {
    static func soft(_ s: String) -> String {
        let locales = [Locale.current, Locale(identifier: "de_DE"), Locale(identifier: "en_GB")].map { $0 as CFLocale }.filter { CFStringIsHyphenationAvailableForLocale($0) }
        guard !locales.isEmpty else { return s }
        return s.split(separator: " ", omittingEmptySubsequences: false).map { word in
            let w = String(word)
            guard w.count >= 8 else { return w }
            for locale in locales {
                let cf = w as CFString
                var marks: [Int] = [], before = CFStringGetLength(cf)
                while before > 0 {
                    let at = CFStringGetHyphenationLocationBeforeIndex(cf, before, CFRange(location: 0, length: CFStringGetLength(cf)), 0, locale, nil)
                    if at == kCFNotFound || at <= 0 { break }
                    marks.append(at); before = at
                }
                if marks.isEmpty { continue }
                let n = NSMutableString(string: w)
                for m in marks where m >= 2 && m <= n.length - 2 { n.insert("\u{00AD}", at: m) }
                return n as String
            }
            return w
        }.joined(separator: " ")
    }
}
