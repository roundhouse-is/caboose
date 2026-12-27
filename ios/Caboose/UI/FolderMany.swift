import SwiftUI

/// The words for a folder with many mails, the same as on Android. See docs/design/folder-many.md.
enum ManyWords {
    private static func nbDay(_ d: Date, now: Date = .now) -> String { FolderWords.day(d, now: now).replacingOccurrences(of: " ", with: "\u{00A0}") }
    /// "Last mail 14 December, from Kestrel Laptops. 31 mails, 2 papers."
    static func facts(_ threads: [Conversation], papers: Int, now: Date = .now, hasMail: Bool = true, omitDate: Bool = false) -> String {
        let last = threads.flatMap(\.people).max { $0.at < $1.at }, mails = threads.reduce(0) { $0 + $1.mails.count }
        if mails == 0 && papers == 0 && !hasMail { return "" }
        if mails == 0 { return papers == 0 ? "0 mails." : papers == 1 ? "1 paper." : "\(papers) papers." }
        let papersPart = papers > 0 ? (papers == 1 ? ", 1 paper" : ", \(papers) papers") : ""
        if omitDate, let last {
            return "\(last.own ? "From you" : "From \(FolderWords.from(last))") \u{00B7} \(FolderWords.mails(mails))\(papersPart)."
        }
        var out = last.map { "Last mail \(nbDay($0.at, now: now)), \($0.own ? "from you" : "from \(FolderWords.from($0))"). " } ?? ""
        out += FolderWords.mails(mails) + papersPart
        return out + "."
    }
    /// "You and Kestrel Laptops", or "You, Kestrel Laptops and 2 more".
    static func who(_ t: Conversation) -> String {
        let names = (t.people.isEmpty ? t.mails : t.people).map(FolderWords.from).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        let l = names.filter { $0 == "You" } + names.filter { $0 != "You" }
        return switch l.count { case 1: l[0]; case 2: "\(l[0]) and \(l[1])"; default: "\(l[0]), \(l[1]) and \(l.count - 2) more" }
    }
    /// "12 mails, 1 automatic reply".
    static func count(_ t: Conversation) -> String {
        [t.people.isEmpty ? nil : FolderWords.mails(t.people.count), t.auto == 0 ? nil : t.auto == 1 ? "1 automatic reply" : "\(t.auto) automatic replies"].compactMap(\.self).joined(separator: ", ")
    }
    static let noText = "No text of its own"
    /// The start of what `m` says itself, without the history it carries or the sender its first words repeat, as one preview that is cut at a word.
    /// A mail that says nothing itself is told by its papers among `mails`, or by `noText`.
    static func opening(_ m: FolderMail, _ earlier: [FolderMail], _ mails: [FolderMail] = []) -> String {
        let own = MailBody.own(m.text, earlier: earlier.map(\.text))
        if own.isEmpty {
            let papers = mails.filter { $0.isPaper && $0.part == m.id && $0.place != .out && !$0.subject.isBlank }.map(\.subject).grouped { $0 }.map(\.key)
            return papers.isEmpty ? noText : papers.joined(separator: ", ")
        }
        let text = preview(own)
        let name = FolderWords.from(m).trimmingCharacters(in: .whitespaces)
        guard !name.isEmpty, text.lowercased().hasPrefix(name.lowercased()) else { return text }
        let rest = String(text.dropFirst(name.count))
        guard let first = rest.first, ",.:;-".contains(first) else { return text }
        let words = Set(name.lowercased().split(whereSeparator: { $0.isWhitespace }).map(String.init))
        let trim: (String) -> String = { String($0.drop { $0.isWhitespace || ",.:;-".contains($0) }) }
        var kept = trim(rest)
        while !kept.isEmpty {
            let end = kept.firstIndex { !$0.isLetter && !$0.isNumber && $0 != "'" && $0 != "-" } ?? kept.endIndex
            guard end > kept.startIndex else { break }
            let word = String(kept[..<end])
            if !words.contains(word.lowercased()) { break }
            kept = trim(String(kept[end...]))
        }
        return kept.isEmpty ? text : kept
    }
    /// The first paragraph of `own` without its quoted lines, in at most 120 signs, cut at the last space before that and ended with an ellipsis.
    /// A word of more than 30 signs, such as a web address, is left out. Shared cases are in `mail-view.json`.
    static func preview(_ own: String) -> String {
        let lines = own.split(separator: "\n", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
        let first = lines.drop { $0.isEmpty }.prefix { !$0.isEmpty }.filter { !$0.hasPrefix(">") }.joined(separator: " ")
        let said = first.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty && $0.count <= 30 }.joined(separator: " ")
        if said.count <= 120 { return said }
        let head = String(said.prefix(120))
        let cut = said[said.index(said.startIndex, offsetBy: 120)] == " " ? head : (head.lastIndex(of: " ").map { String(head[..<$0]) } ?? head)
        return cut.trimmingCharacters(in: .whitespaces) + "\u{2026}"
    }
    private static let fileExts = #"\.(pdf|jpe?g|png|webp|heic|pkpass)$"#
    private static func displayName(_ s: String) -> String {
        s.replacingOccurrences(of: fileExts, with: "", options: [.regularExpression, .caseInsensitive])
    }
    /// What leads a paper: its name when it says something, else its kind and where it is from.
    static func title(_ g: PaperGroup) -> String {
        let p = g.speaker, k = g.file.map { kind(g, $0) } ?? "Paper"
        if let title = FolderPapers.title(p) { return title }
        if p.isPaper, p.paper == .shared { return "Paper you added on \(TripFrame.monthDay(Day(p.at, .current)))" }
        if FolderPapers.named(p.subject) || p.paper != .mail {
            let clean = displayName(p.subject)
            return clean.isBlank ? k : clean
        }
        return p.own ? "\(k) you sent" : "\(k) from \(FolderWords.from(p))"
    }
    /// A PDF that the camera made is a scan.
    private static func kind(_ g: PaperGroup, _ f: PaperFile) -> String { g.speaker.paper == .camera && f.kind == PaperFile.pdf ? PaperMarks.scan : PaperWords.kind(f) }
    /// The name when the title is not the name, else the kind, then the pages once they are known, and the size.
    static func detail(_ g: PaperGroup, pages: Int? = nil) -> String {
        let page = g.speaker, name = page.subject
        if [PhotoLook.thing, PhotoLook.unsure, PhotoLook.screen, PhotoLook.label].contains(page.photoKind) { return "" }
        let shown = !name.isBlank && title(g) != displayName(name)
        guard let f = g.file else { return shown ? name : "" }
        // A picture's kind and size tell a person nothing, so a picture says only its name.
        if kind(g, f) == "Picture" { return shown ? name : "" }
        return PaperMarks.detail(name: shown ? name : nil, kind: kind(g, f), pages: pages, size: PaperWords.size(f))
    }
    static func from(_ g: PaperGroup) -> String { g.mails <= 1 ? PaperWords.from(g.latest) : "In \(g.mails) mails, \(nbDay(g.first.at)) to \(nbDay(g.latest.at))" }
    /// What **Not this** takes out.
    static func out(_ t: Conversation) -> String { t.mails.count == 1 ? "Takes out the mail, its dates and amounts. You can undo." : "Takes out \(t.mails.count) mails, their dates and amounts. You can undo." }
    static func out(_ g: PaperGroup) -> String { g.mails <= 1 ? "Takes out the paper, its dates and amounts. You can undo." : "Takes out this paper from \(g.mails) mails, its dates and amounts. You can undo." }
    /// The numbers to quote: case, order and booking first. An account is never one: it decides nothing in a list, and it is checked where it is paid.
    /// The numbers on top, as the row kind `note` shows them, see `RowKinds.key`.
    static func key(_ numbers: [FolderEntry]) -> [FolderEntry] { RowKinds.key(numbers) }
}

/// The panel on top: where it stands, the numbers to quote, and the facts that the rows give. Nothing in it is written for it.
struct FolderSummary: View {
    /// The size of body text at this text size, so that a number in a chip can be set in the bold face of the same font. `.bold()` does not change the app's own face.
    @ScaledMetric(relativeTo: .body) private var body17: CGFloat = 17
    let said: String?, numbers: [FolderEntry], threads: [Conversation], papers: Int, reading: Bool
    var hasMail = true
    /// Puts a number right, as the menu of a row does. A number on top is in no list. Nil in a closed folder.
    var fix: ((FolderEntry) -> Void)?
    /// This is right, for a warned number. Nil in a closed folder.
    var sure: ((FolderEntry) -> Void)?
    @State private var copied: Int?
    var body: some View {
        let warned = RowKinds.warned(numbers)
        let key = ManyWords.key(numbers)
        let factsText = ManyWords.facts(threads, papers: papers, hasMail: hasMail, omitDate: said?.hasPrefix("The last mail came on ") == true)
        let showSaid = said.map { !$0.isBlank } ?? false
        if showSaid || !warned.isEmpty || !key.isEmpty || !factsText.isEmpty || reading {
            VStack(alignment: .leading, spacing: 8) {
                Stencil("Where it stands").fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 12) {
                    if let said, !said.isBlank { Text(said).voice(.lead).fixedSize(horizontal: false, vertical: true) }
                    // A field shown only when it is wrong: it comes before the numbers, as the thing to check first.
                    // One warning for each, with what to do and the word that it is right; its row does not say it again.
                    ForEach(warned) { e in
                        VStack(alignment: .leading, spacing: 8) {
                            Text(RowKinds.warning(e) ?? "").voice(.strong, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                            Text(RowKinds.check).voice(.body).fixedSize(horizontal: false, vertical: true)
                            if let sure { Button("This is right") { sure(e) }.buttonStyle(OutlineButton()).accessibilityLabel("This is right: \(FolderWords.label(e)) \(e.value)") }
                        }
                    }
                    if !key.isEmpty { Wrap(gap: 8) { ForEach(key) { number($0) } } }
                    if !factsText.isEmpty && factsText != said { Text(factsText).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    if reading { Text("Caboose is still reading these mails.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
            }
            .task(id: copied) { if copied != nil, (try? await Task.sleep(for: .seconds(2))) != nil { copied = nil } }
        }
    }
    private func number(_ e: FolderEntry) -> some View {
        let label = FolderWords.label(e)
        let copy = {
            UIPasteboard.general.string = e.value
            copied = e.id
            AccessibilityNotification.Announcement("Copied").post()
        }
        let text = (Text(copied == e.id ? "Copied " : "\(label) ") + Text(e.value).font(Voice.strong.font(body17))).voice(.body).multilineTextAlignment(.leading)
        // Every chip uses the same rounded box, border and padding whatever the value's length.
        return chip(text)
            // A tap copies and a long press puts it right. A button would copy as well when the long press ends.
            .onTapGesture(perform: copy).onLongPressGesture { fix?(e) }
            .accessibilityElement(children: .ignore).accessibilityAddTraits(.isButton)
            .accessibilityLabel(copied == e.id ? "Copied, \(label) \(e.value)" : "\(label) \(e.value)").accessibilityHint("Copies it")
            .accessibilityAction { copy() }
            .accessibilityActions { if let fix { Button("Not right") { fix(e) } } }
    }
    private func chip(_ text: some View) -> some View {
        text.fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 48)
            .overlay { RoundedRectangle(cornerRadius: 10, style: .circular).strokeBorder(Ink.edge, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 10, style: .circular))
    }
}

/// One conversation in the list of a folder: the subject, who and when, and a short line (model-read summary for bills, else opening preview).
struct ConversationRow: View {
    let conversation: Conversation
    var shortDates = false
    var mailLine: ((FolderMail) -> String)? = nil
    /// The name of its medical bill while the lock is shut: all that the row says then.
    var locked: String? = nil
    /// All of its folder, for the papers of a mail without words.
    var mails: [FolderMail] = []
    /// How many of its mails came since the last visit.
    var fresh = 0
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static func shortMailDay(_ at: Date, now: Date = .now) -> String {
        let d = Day(at, .current), t = Day(now, .current)
        let base = "\(d.day) \(shortMonths[d.month - 1])"
        return d.year == t.year ? base : "\(base) \(d.year)"
    }
    var body: some View {
        let t = conversation, latest = t.latest
        let first = mailLine.map { $0(latest) } ?? (latest.why == .unreadable ? "" : ManyWords.opening(latest, t.mails.filter { $0.at < latest.at }, mails))
        let date = (shortDates ? Self.shortMailDay(latest.at) : FolderWords.day(latest.at)).replacingOccurrences(of: " ", with: "\u{00A0}")
        let who = [ManyWords.who(t), t.mails.count > 1 ? ManyWords.count(t) : nil, date].compactMap(\.self).joined(separator: ", ")
        let title = locked ?? (t.subject.isBlank ? "No subject" : t.subject), new = fresh > 0 ? FolderShelfRules.newMails(fresh) : ""
        VStack(alignment: .leading, spacing: 3) {
            Text(title).voice(.strong)
            if locked == nil, !new.isEmpty { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.green).firstLine(of: .smallStrong); Text(new).voice(.smallStrong) } }
            if locked == nil { Text(who).voice(.small, Ink.soft) }
            if locked == nil, !first.isEmpty { Text(mailLine != nil ? BillCasePage.keep(first) : first).voice(.body, Ink.soft).padding(.top, 4).fixedSize(horizontal: false, vertical: true) }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        // The subject is cut on the screen, never for VoiceOver.
        .accessibilityElement(children: .ignore).accessibilityLabel((locked == nil ? [title, new, who, first] : [title]).filter { !$0.isEmpty }.joined(separator: ". "))
    }
}

/// A small picture of a paper: a photo as itself, a PDF or a scan as the top of its first page, else the sign of its kind. It grows with the
/// text, and at the largest sizes it stands wide above the words.
struct PaperMark: View {
    let file: PaperFile?
    var large = false
    /// Under the lock, which is shut: a lock and no picture.
    var locked = false
    /// Told how many pages a PDF has once its first page is drawn.
    var pages: (Int) -> Void = { _ in }
    @Environment(AppModel.self) private var app
    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var scale
    @ScaledMetric(relativeTo: .body) private var scaled = PaperMarks.side
    @State private var picture: UIImage?
    private var image: Bool { file?.kind.hasPrefix("image/") == true }
    var body: some View {
        let size = PaperMarks.size(scaled, large: large), mark = PaperMarks.mark(file?.kind), page = mark == .page && picture != nil
        ZStack {
            page ? Color.white : Ink.ground
            if let picture {
                // A letter is never cut in the middle: its letterhead is at the top.
                Image(uiImage: picture).resizable().aspectRatio(contentMode: .fill).frame(width: size.width, height: size.height, alignment: page ? .top : .center).clipped()
            } else if locked {
                Image(systemName: "lock.fill").font(.title3).foregroundStyle(Ink.text)
            } else {
                Image(systemName: image ? "photo" : file?.kind == PaperFile.pass ? "wallet.pass" : "doc.text").font(.title3).foregroundStyle(Ink.soft)
            }
        }
        // A white page on the light ground needs the darker edge to be seen.
        .frame(width: size.width, height: size.height).clipShape(.rect(cornerRadius: 8)).overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(page && scheme == .light ? Ink.edge : Ink.line, lineWidth: 1) }
        .accessibilityHidden(true)
        .task(id: "\(file?.name ?? "") \(size.width)x\(size.height)") {
            picture = nil
            if let file, mark != .icon, let made = await PaperMarks.picture(FolderFiles.url(app.store, file), file, size, scale: scale) {
                picture = made.image
                made.pages.map(pages)
            }
        }
    }
}

/// One paper of the folder, also when it came with many mails.
struct PaperGroupLine: View {
    let group: PaperGroup
    var covered = false
    /// What every paper says about why it is not here, when it is said once above the list instead of on each row.
    var said: String? = nil
    var noBill = false
    /// Its name, or that of its medical bill, while the lock is shut: beside "Private" all that the row says then, and it has no picture.
    var locked: String? = nil
    /// Under the lock, which is open.
    var isPrivate = false
    @Environment(\.dynamicTypeSize) private var type
    @Environment(AppModel.self) private var app
    /// Known once the first page is drawn, and kept with its picture.
    @State private var pages: Int?
    var body: some View {
        let g = group, gone = said != nil ? nil : PaperWords.missing(g.latest), about = ManyWords.detail(g, pages: pages), detail = isPrivate ? PrivacyWords.line(about) : about
        // In large text the picture goes above the words, which need the whole line.
        let line = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
        line {
            PaperMark(file: locked == nil ? g.file : nil, large: type.isAccessibilitySize, locked: locked != nil) { pages = $0 }.id(locked == nil)
            VStack(alignment: .leading, spacing: 3) {
                Text(locked ?? ManyWords.title(g)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                if locked != nil { Text(PrivacyWords.private).voice(.small, Ink.soft).accessibilityHidden(true) } else {
                if !detail.isEmpty { Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                Text(ManyWords.from(g)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                if noBill { Text(BillMail.noBill).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true) }
                if covered { Text(HealthWords.codesCovered).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                if let gone { Text(gone).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true) }
                if let n = app.folders.rereading, g.rows.contains(where: { $0.id == n }) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Reading again").voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
                }
                }
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
        .background(Ink.ground, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.edge, lineWidth: 2) }
        .contentShape(.rect)
    }
}

// MARK: Reading a conversation

/// A mail of a folder: its conversation, or the page of a paper or of a mail without one.
struct FolderReading: View {
    let place: FolderPlace
    @Environment(AppModel.self) private var app
    @State private var conversation: Conversation?
    @State private var papers: [FolderMail] = []
    @State private var looked = false
    var body: some View {
        Group {
            if let conversation { ConversationPage(folder: place.folder, conversation: conversation, target: place.mail, quote: place.quote, papers: papers, locked: covered) } else if looked { FolderMailPage(place: place) } else { Ink.ground }
        }
        .onAppear(perform: load)
        .underLock(covered, page: true, paper: app.store.folder(place.folder).map { !app.store.privates.ofHealth($0, place.mail) } == true)
    }
    /// Asked here and not where the page is opened, so that every way to a private paper and to a mail of a medical bill has the lock.
    private var covered: Bool {
        guard !place.locked, let f = app.store.folder(place.folder) else { return place.locked }
        return f.isHealth || app.store.privates.covered(f)[place.mail] != nil
    }
    private func load() {
        defer { looked = true }
        guard let f = app.store.folder(place.folder) else { return }
        let all = f.mails
        guard let m = all.first(where: { $0.id == place.mail }), !m.isPaper else { return }
        let state = FolderState(all, f.entries)
        conversation = Conversations.of(state.inside + state.waiting.filter { !$0.isPaper } + (m.place == .out ? [m] : [])).first { $0.mails.contains { $0.id == m.id } }
        papers = state.papers
    }
}

/// One conversation: older mails closed to a line, the one it was opened at open, each with its own words and the history it carries folded.
struct ConversationPage: View {
    let folder: UUID, conversation: Conversation, target: Int, quote: String, papers: [FolderMail]
    var locked = false
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    @State private var opened: Set<Int> = []
    @State private var laid = false
    @State private var opening: FolderMail?

    private var aim: Int { conversation.mails.contains { $0.id == target } ? target : conversation.latest.id }
    var body: some View {
        let t = conversation, groups = FolderPapers.groups(papers), groupOf = Dictionary(groups.flatMap { g in g.rows.map { ($0.id, g.id) } }) { a, _ in a }
        ScrollViewReader { reader in
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(t.subject.isBlank ? "No subject" : t.subject).voice(.title).accessibilityAddTraits(.isHeader)
                        if t.mails.count > 1 { Text("\(ManyWords.who(t)), \(ManyWords.count(t))").voice(.small, Ink.soft) }
                    }
                    Rule(heavy: true)
                    // The day each paper was first shown in this conversation, so that a reply that carries it again only says so.
                    let shown = first(t, groupOf)
                    ForEach(Array(t.mails.enumerated()), id: \.element.id) { i, m in
                        let mine = papers.filter { $0.part == m.id && $0.file != nil }
                        panel(m, Array(t.mails.prefix(i)), mine.map { p in Carried(paper: p, again: shown[groupOf[p.id] ?? p.id].flatMap { $0.mail == m.id ? nil : $0.at }) })
                            .id(m.id)
                            .onGeometryChange(for: Bool.self) { $0.size.height > 0 } action: { if m.id == aim, $0 { laid = true } }
                    }
                }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .onChange(of: laid) { if laid { reader.scrollTo(aim, anchor: .top) } }
        }
        .grounded().navigationTitle("Mail").toolbarTitleDisplayMode(.inline)
        .paperOpen($opening) { router.path.append(.mail(FolderPlace(folder: folder, mail: $0.id, locked: locked))) }
        .onAppear { if opened.isEmpty { opened = [aim] } }
    }
    /// Where each paper was first shown: its mail and day.
    private func first(_ t: Conversation, _ groupOf: [Int: Int]) -> [Int: (mail: Int, at: Date)] {
        var out: [Int: (mail: Int, at: Date)] = [:]
        for m in t.mails { for p in papers where p.part == m.id && p.file != nil { let k = groupOf[p.id] ?? p.id; if out[k] == nil { out[k] = (m.id, m.at) } } }
        return out
    }

    /// A paper of a mail, and the day it was first shown in the conversation when that was another mail.
    private struct Carried: Identifiable { let paper: FolderMail, again: Date?; var id: Int { paper.id } }
    @ViewBuilder private func panel(_ m: FolderMail, _ earlier: [FolderMail], _ mine: [Carried]) -> some View {
        let open = opened.contains(m.id)
        VStack(alignment: .leading, spacing: 10) {
            Button { if open { opened.remove(m.id) } else { opened.insert(m.id) } } label: { head(m, earlier, open) }
                .buttonStyle(.plain)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("From \(m.own ? "you" : FolderWords.from(m)), \(FolderWords.day(m.at))" + (m.auto ? ", automatic reply" : ""))
                .accessibilityValue(open ? "open" : "closed").accessibilityHint(open ? "Closes this mail" : "Opens this mail")
            if open {
                VStack(alignment: .leading, spacing: 10) {
                    ForEach(mine) { paperButton($0.paper, $0.again) }
                    if m.why == .unreadable { EmptyView() } else {
                        let split = MailBody.split(MailBody.reflow(m.text), earlier: earlier.map(\.text))
                        MailLookView(mail: m, entries: FolderPapers.counted(app.store.folder(folder)?.mails ?? [], app.store.folder(folder)?.entries ?? []).filter { $0.mail == m.id }, quote: m.id == target ? quote : "", own: split.own, quoted: split.quoted) { mark in
                            MailWords(text: m.text, earlier: earlier.map(\.text), quote: mark)
                        }
                    }
                }
                .padding(.horizontal, 14).padding(.bottom, 14)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).card()
    }
    private func head(_ m: FolderMail, _ earlier: [FolderMail], _ open: Bool) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            if open {
                Text(FolderWords.from(m)).voice(.strong)
                if !m.own { Text(MailCard.breakable(m.sender)).voice(.small, Ink.soft) }
                Text(FolderWords.day(m.at) + (m.auto ? ", automatic reply" : "")).voice(.small, Ink.soft)
                if m.place == .waits { Text(FolderWords.why(m)).voice(.small, Ink.amberText) }
                if m.why == .unreadable { Text(FolderWords.unreadable).voice(.body) }
            } else {
                Text("\(FolderWords.from(m)), \(FolderWords.day(m.at))").voice(.strong)
                let first = m.why == .unreadable ? FolderWords.unreadable : m.auto ? "Automatic reply" : ManyWords.opening(m, earlier, papers)
                if !first.isEmpty { Text(first).voice(.body, Ink.soft) }
            }
        }
        .multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(.rect)
    }
    /// A paper of a mail as a button: a small picture or its kind, its name, kind and size. One that an earlier mail of the conversation showed,
    /// on the day `again`, says so instead.
    private func paperButton(_ p: FolderMail, _ again: Date?) -> some View {
        let covered = app.store.privates.asks(p)
        return Covered(covered: covered) { paperButton(p, again, shut: false) } shut: { paperButton(p, again, shut: true) }
    }
    private func paperButton(_ p: FolderMail, _ again: Date?, shut: Bool) -> some View {
        Button { opening = p } label: {
            HStack(spacing: 12) {
                if shut { PaperMark(file: nil, locked: true) } else if again != nil { Image(systemName: "paperclip").font(.title3).foregroundStyle(Ink.soft).frame(width: 48, height: 48).accessibilityHidden(true) } else { PaperMark(file: p.file) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(p.subject.isBlank ? "Paper" : p.subject).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if shut { Text(PrivacyWords.private).voice(.small, Ink.soft).accessibilityHidden(true) } else if let f = p.file { Text(again.map { "\(PaperWords.kind(f)), also in the mail of \(FolderWords.day($0))" } ?? "\(PaperWords.kind(f)), \(PaperWords.size(f))").voice(.small, Ink.soft) }
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(6).frame(minHeight: 56).card(Ink.edge).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityValue(shut ? PrivacyWords.lockedValue : "").accessibilityHint(shut ? PrivacyWords.lockedHint : "Opens this paper")
    }
}

/// The words of a mail: reflowed, quotes between its own lines with a bar, and the history behind **Show quoted text**. `quote` is marked.
struct MailWords: View {
    let text: String, earlier: [String], quote: String
    @State private var more: Bool?
    private var split: MailBody.Split { MailBody.split(MailBody.reflow(text), earlier: earlier) }
    var body: some View {
        let s = split, found = quote.isEmpty ? true : FolderCheck.find(text, quote) != nil || FolderCheck.find(s.own, quote) != nil || FolderCheck.find(s.quoted, quote) != nil
        // A sentence of an entry that stands in the history opens it.
        let hit = !quote.isEmpty && FolderCheck.find(s.own, quote) == nil && FolderCheck.find(s.quoted, quote) != nil, shows = more ?? hit
        VStack(alignment: .leading, spacing: 10) {
            if !found { Text("The sentence of this entry is not in the mail: \"\(quote)\"").voice(.body, Ink.amberText) }
            MailBlocks(text: s.own.isBlank ? "This mail has no text." : s.own, quote: quote)
            if !s.quoted.isEmpty {
                Button(shows ? "Hide quoted text" : "Show quoted text") { more = !shows }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 44)
                if shows { MailBlocks(text: s.quoted, quote: quote) }
            }
        }
        .textSelection(.enabled)
    }
}

/// The history a reply carries, folded behind **Show quoted text**. `quote` opens it and is marked.
struct QuotedHistory: View {
    let quoted: String, quote: String, own: String
    @State private var more: Bool?
    private var hit: Bool { !quote.isEmpty && FolderCheck.find(own, quote) == nil && FolderCheck.find(quoted, quote) != nil }
    var body: some View {
        let shows = more ?? hit
        VStack(alignment: .leading, spacing: 10) {
            Button(shows ? "Hide quoted text" : "Show quoted text") { more = !shows }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 44)
            if shows { MailBlocks(text: quoted, quote: quote) }
        }
    }
}

/// Plain lines, and runs of `>` lines as a quote with a bar at the side. `quote` is marked.
struct MailBlocks: View {
    let text: String, quote: String
    var body: some View {
        var parts: [(quoted: Bool, text: String)] = []
        for l in text.split(separator: "\n", omittingEmptySubsequences: false) {
            let q = MailBody.quoted(l), body = q ? String(l.drop { $0 == ">" || $0 == " " || $0 == "\t" }) : String(l)
            if let last = parts.last, last.quoted == q { parts[parts.count - 1].text += "\n" + body } else { parts.append((q, body)) }
        }
        let shown = parts.map { ($0.quoted, $0.text.trimmingCharacters(in: .newlines)) }.filter { !$0.1.isBlank }
        return VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(shown.enumerated()), id: \.offset) { _, p in
                if p.0 {
                    HStack(alignment: .top, spacing: 12) {
                        Rectangle().fill(Ink.edge).frame(width: 3).accessibilityHidden(true)
                        Text(marked(p.1)).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    .fixedSize(horizontal: false, vertical: true).accessibilityElement(children: .combine).accessibilityLabel("Quote: \(p.1)")
                } else { Text(marked(p.1)).voice(.body).fixedSize(horizontal: false, vertical: true) }
            }
        }
    }
    private func marked(_ s: String) -> AttributedString {
        guard !quote.isEmpty, let at = FolderCheck.find(s, quote) else { return AttributedString(s) }
        let whole = s as NSString
        var mark = AttributedString(whole.substring(with: at))
        mark.backgroundColor = Ink.amberFill; mark.inlinePresentationIntent = .stronglyEmphasized
        return AttributedString(whole.substring(to: at.location)) + mark + AttributedString(whole.substring(from: at.upperBound))
    }
}

// MARK: Starting a folder

/// The three steps of a new folder, see "Starting a folder" in docs/design/folder-many.md. A page, so that it has room at the largest text.
struct NewFolderPage: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var connecting = false
    @State private var locking = false
    @State private var again: Mailbox?
    /// The place in the line, as the geocoder knows it.
    @State private var tripPlace: String?
    private static let examples = ["My laptop repair", "Lisbon trip in May", "Flat deposit"]

    private var desk: FolderDesk { app.folders }
    private var s: FolderStart { desk.start ?? FolderStart() }
    private var busy: Bool { !s.line.isEmpty }
    private func set(_ change: (inout FolderStart) -> Void) { var x = desk.start ?? FolderStart(); change(&x); desk.start = x }
    private var today: Day { Day(.now, .current) }
    private var months: Int { s.months ?? FolderSpan.closest(FolderSpan.of(s.about, today: today), today: today) }
    /// Read again each time, so that a mailbox connected meanwhile is there on the way back.
    private var boxes: [Mailbox] { desk.mailboxes }
    /// A trip has no How far back: step 3 is Where to?, and only when the line names no place.
    private var steps: Int { s.trip ? TripSetup.steps(tripPlace) : 3 }
    /// The window of a trip is the usual one of its line, until the search knows its days.
    private var tripSince: String { FolderSpan.of(s.about, today: today).iso }
    /// Your calendar is offered when a calendar can be read, or can be asked for.
    private var calendarOffered: Bool { CalendarRead.phoneExists || CalendarRead.phoneMayAsk || app.calendars.hasReadable(off: app.settings.calendarsOff) }
    private var any: Bool { boxes.contains { desk.usable($0) && s.boxes.contains($0.id) } }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if s.healthSomeone {
                    healthSomeoneCard
                } else if s.healthCard && s.healthStep == 2 {
                    healthMailStep
                } else if s.healthCard {
                    healthStartCard
                } else {
                    Stencil("Step \(s.step) of \(steps)", Ink.soft)
                    Group {
                        switch s.step {
                        case 1: about
                        case 2: look
                        default: s.trip ? AnyView(whereTo) : AnyView(span)
                        }
                    }
                    .disabled(busy)
                    if busy { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(s.line).voice(.body, Ink.soft) }.accessibilityElement(children: .combine) }
                    if !s.fault.isEmpty { NoteCard(color: Ink.amber, title: s.fault) }
                }
                if type.isAccessibilitySize { buttons.padding(.top, 8) }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively)
        .scrollIndicators(.visible)
        // Read again as the line changes: the place in it, as the geocoder knows it, for the steps of a trip too.
        .task(id: s.about) { [app] in
            let line = s.about
            tripPlace = line.isBlank ? nil : await TripKind.place(line, said: "") { await app.position.isPlace($0) }
        }
        .grounded().navigationTitle("New folder").toolbarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(true)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("Close", systemImage: "xmark") { if !busy { dismiss() } }.tint(Ink.text)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if !type.isAccessibilitySize { buttons.padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() } }
        }
        .sheet(isPresented: $connecting) { AddMailView() }
        .sheet(isPresented: $locking) { LockSheet() }
        .sheet(item: $again) { AddMailView(old: $0) }
        .onAppear { if desk.start == nil { desk.start = FolderStart() } }
        // Left before gathering, it starts from the first step next time.
        .onDisappear { if desk.start?.line.isEmpty != false { desk.start = nil; desk.carried = nil } }
    }

    private func heading(_ question: String, _ note: String) -> some View {
        let size: CGFloat = s.step == 2 && s.bills && type.isAccessibilitySize ? 38 : 30
        return VStack(alignment: .leading, spacing: 8) { Display(question, size); if !note.isEmpty { Text(note).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) } }
    }

    private var about: some View {
        VStack(alignment: .leading, spacing: 14) {
            heading("What is it about?", "One line is enough. Caboose names the folder and looks for what belongs to it.")
            if let b = desk.carried { Text("It starts with \u{201C}\(b.name)\u{201D} in it.").voice(.body).fixedSize(horizontal: false, vertical: true) }
            TextField("What it is about", text: Binding { s.about } set: { v in set { $0.about = v.replacing("\n", with: " "); $0.months = nil } },
                      prompt: prompt("Like: my laptop repair", "Like: a repair", type), axis: .vertical)
                .voice(.body).lineLimit(1...3).submitLabel(.next).onSubmit { if !s.about.isBlank { set { $0.step = 2 } } }
                .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 48)
                .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
                .accessibilityLabel("What it is about")
            // At the largest text each example has a line of its own, so none is wrapped inside its pill.
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) { examples }
            } else {
                Wrap(gap: 8) { examples }
            }
            Stencil("Or keep track of", Ink.soft).padding(.top, 10).accessibilityAddTraits(.isHeader)
            // A line with a place puts the trip first, since that is what it most likely is.
            if tripPlace != nil { tripButton }
            healthRowButton
            if existingHealth != nil {
                startRow(HealthWords.someoneElse, HealthWords.someoneElseDetail, label: HealthWords.someoneElseSpoken) {
                    set { $0.healthSomeone = true; $0.healthCard = false; $0.healthStep = 1; $0.healthPatient = "" }
                }
            }
            billsRowButton
            peopleRowButton
            shoppingButton
            if tripPlace == nil { tripButton }
        }
    }

    private var examples: some View {
        ForEach(Self.examples, id: \.self) { e in
            Chip(text: e, on: s.about == e, tall: true) { set { $0.about = e; $0.months = nil } }.accessibilityLabel("Take the example \(e)")
        }
    }

    private var tripButton: some View {
        let title = tripPlace.map { "A trip to \($0)" } ?? "A trip"
        return startRow(title, "Days, stops and bookings in one place") {
            set { $0.trip = true; if $0.about.isBlank { $0.about = "Trip" }; $0.months = nil; $0.step = 2 }
        }
    }

    private var existingHealth: Folder? {
        let kept = app.store.folders.filter(\.isHealth)
        return kept.first(where: { $0.name == HealthWords.yourHealth }) ?? kept.first
    }

    private struct RowLabel: ViewModifier {
        let label: String?, detail: String
        @ViewBuilder func body(content: Content) -> some View {
            if let label { content.accessibilityLabel("\(label). \(detail)") } else { content.accessibilityElement(children: .combine) }
        }
    }

    /// A whole-row choice of what the folder is for, the same for each.
    private func startRow(_ title: String, _ detail: String, label: String? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).voice(.strong)
                    Text(detail).voice(.small, Ink.soft)
                }
                .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 64, alignment: .leading)
            .card(Ink.edge).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .modifier(RowLabel(label: label, detail: detail))
    }

    private var healthRowButton: some View {
        let existing = existingHealth
        return startRow(existing == nil ? HealthWords.yourHealth : HealthWords.openYourHealth, HealthWords.startDetail,
                        label: existing == nil ? HealthWords.startSpoken : HealthWords.openYourHealth) {
            if let existing { openFolder(existing) } else { set { $0.healthCard = true } }
        }
    }

    private var billsRowButton: some View {
        let existing = desk.bills, title = existing == nil ? FolderBill.yours : "Open Your bills"
        return startRow(title, "Bills and what is left to pay", label: title) {
            if let existing { openFolder(existing) }
            else if boxes.contains(where: { desk.usable($0) }) { set { $0.bills = true; $0.step = 2; $0.boxes = []; $0.months = 12 } }
            else { openFolder(desk.startBills()) }
        }
    }

    private var peopleRowButton: some View {
        let there = app.store.shelf.contains(where: \.isPeople), title = there ? "Open \(People.name)" : People.name
        return startRow(title, "Birthdays, children's names, what to ask next time", label: title) { openFolder(desk.work.startPeople()) }
    }

    private var healthServerName: String {
        let chatServer = app.settings.of(.chat)
        return chatServer.name.isBlank ? app.serverLineName : chatServer.name
    }

    private var healthMailStep: some View {
        VStack(alignment: .leading, spacing: 14) {
            heading(HealthWords.lookInMailTitle, HealthWords.lookInMailNote)
            MailboxRows(boxes: boxes, on: s.boxes, onChange: { id, on in
                set { if on { $0.boxes.insert(id) } else { $0.boxes.remove(id) } }
            }, usable: { desk.usable($0) }, showAddress: true).card()
            if let b = boxes.first(where: { !desk.usable($0) }) { Button("Sign in again") { again = b }.buttonStyle(OutlineButton()) }
        }
    }

    private var healthSomeoneCard: some View {
        let hasLock = app.lock.canUseDeviceLock
        let line = AppLock.startLine(canLock: hasLock, on: app.settings.lockOn)
        return VStack(alignment: .leading, spacing: 14) {
            Display(HealthWords.whoseHealth, 30).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            TextField(HealthWords.whoseHealth, text: Binding { s.healthPatient } set: { v in set { $0.healthPatient = v.replacing("\n", with: " ") } },
                      prompt: prompt(HealthWords.whoseHealthHint, HealthWords.whoseHealthHint, type))
                .voice(.body).submitLabel(.done)
                .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 48)
                .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
                .accessibilityLabel(HealthWords.whoseHealth)
            VStack(alignment: .leading, spacing: 12) {
                Text(HealthWords.startServerLine(healthServerName)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                if let line {
                    Rule()
                    Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if !hasLock {
                        OpenSettings(title: HealthWords.openSettings).buttonStyle(OutlineButton())
                    } else {
                        Button(HealthWords.openSettings) { locking = true }.buttonStyle(OutlineButton())
                    }
                }
            }
            .padding(16).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
        }
    }

    private var healthStartCard: some View {
        let hasLock = app.lock.canUseDeviceLock
        let line = AppLock.startLine(canLock: hasLock, on: app.settings.lockOn)
        return VStack(alignment: .leading, spacing: 12) {
            Display(HealthWords.yourHealth, 30).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            Text(HealthWords.startBody).voice(.body).fixedSize(horizontal: false, vertical: true)
            Text(HealthWords.startServerLine(healthServerName)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if let line {
                Rule()
                Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                if !hasLock {
                    OpenSettings(title: HealthWords.openSettings).buttonStyle(OutlineButton())
                } else {
                    Button(HealthWords.openSettings) { locking = true }.buttonStyle(OutlineButton())
                }
            }
        }
        .padding(16).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
    }

    private func openFolder(_ f: Folder) {
        if let i = router.path.lastIndex(of: .newFolder) {
            router.path[i] = .folder(f.id)
        } else {
            router.path.append(.folder(f.id))
        }
    }

    private var shoppingButton: some View {
        let title = app.store.shoppingFolder() == nil ? "Your shopping" : "Open Your shopping"
        return startRow(title, "Orders, deliveries and prices you watch") {
            openFolder(app.shop.openOrCreateShopping())
        }
    }

    private var look: some View {
        VStack(alignment: .leading, spacing: 14) {
            heading("Where to look?", boxes.isEmpty || s.bills ? "" : "Caboose searches these mailboxes for the matter and keeps what fits.")
            if boxes.isEmpty {
                Text("Caboose can look in your mail once a mailbox is connected.").voice(.body).fixedSize(horizontal: false, vertical: true)
                Button("Connect mail") { connecting = true }.buttonStyle(OutlineButton())
            } else {
                // Read before a mailbox can be turned on.
                if s.bills { Text(FolderWhereToLook.bills).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                MailboxRows(boxes: boxes, on: s.boxes, onChange: { id, on in
                    set { if on { $0.boxes.insert(id) } else { $0.boxes.remove(id) } }
                }, usable: { desk.usable($0) }, showAddress: true).card()
                if let b = boxes.first(where: { !desk.usable($0) }) { Button("Sign in again") { again = b }.buttonStyle(OutlineButton()) }
            }
            // Off until turned on; iOS asks for the calendar on that tap.
            if s.trip, calendarOffered {
                toggle(TripSetup.calendar, TripSetup.calendarNote, Binding { s.calendar } set: { on in
                    if !on { set { $0.calendar = false } } else { Task { if await CalendarRead.ask() || app.calendars.hasReadable(off: app.settings.calendarsOff) { set { $0.calendar = true } } } }
                }).card()
            }
            if !s.bills {
                toggle("Photos and files", "Add your own once the folder is made.", Binding { s.photos } set: { on in set { $0.photos = on } }).card()
            }
        }
    }

    /// Step 3 of a trip whose line names no place.
    private var whereTo: some View {
        VStack(alignment: .leading, spacing: 14) {
            heading("Where to?", "The line names no place. Caboose looks for bookings there.")
            TextField("Where are you going?", text: Binding { s.place } set: { v in set { $0.place = v.replacing("\n", with: " ") } }, prompt: Text(type.isAccessibilitySize ? "Where to?" : "Where are you going?").foregroundStyle(Ink.faint), axis: .vertical)
                .voice(.body).lineLimit(1...3).submitLabel(.done)
                .padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 48)
                .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
                .accessibilityLabel("Where are you going?")
            // Not sure yet gathers with no place: the bookings in the mail give it.
            Button("Not sure yet") { var x = s; x.place = ""; gatherTrip(x) }.buttonStyle(OutlineButton())
        }
    }
    @ViewBuilder private func toggle(_ title: String, _ note: String, _ on: Binding<Bool>, warn: Bool = false) -> some View {
        let words = VStack(alignment: .leading, spacing: 2) { Text(title).voice(.strong); Text(note).voice(.small, warn ? Ink.amberText : Ink.soft) }.fixedSize(horizontal: false, vertical: true)
        // In large text an address beside the switch would break inside its words.
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 8) { words; Toggle(title, isOn: on).labelsHidden().tint(Ink.green) }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 10)
                .accessibilityElement(children: .combine)
        } else {
            Toggle(isOn: on) { words }.tint(Ink.green).frame(minHeight: 56).padding(.horizontal, 14).padding(.vertical, 6)
        }
    }

    private var span: some View {
        let read = s.months == nil && FolderSpan.of(s.about, today: today) != today.plus(months: -FolderSpan.usual)
        return VStack(alignment: .leading, spacing: 14) {
            heading("How far back?", read ? "Chosen from what you wrote. Change it if you like." : "A year finds most repairs, claims and trips. Change it if you like.")
            VStack(spacing: 0) {
                ForEach(FolderSpan.choices, id: \.self) { m in
                    if m != FolderSpan.choices[0] { Rule() }
                    Button { set { $0.months = m } } label: {
                        HStack(spacing: 12) {
                            Image(systemName: m == months ? "largecircle.fill.circle" : "circle").font(.title3).foregroundStyle(m == months ? Ink.text : Ink.soft).accessibilityHidden(true)
                            Text(FolderSpan.words(m)).voice(.body).frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .padding(.horizontal, 14).frame(minHeight: 56).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityAddTraits(m == months ? .isSelected : [])
                }
            }
            .card(Ink.edge)
        }
    }

    @ViewBuilder private var buttons: some View {
        if s.step == 2 && s.bills {
            let only = boxes.count == 1 && desk.usable(boxes[0]) ? boxes[0] : nil
            let mainLabel: String = if any {
                "Next"
            } else if let b = only {
                "Look in \(MailName.of(MailName.Box(address: b.address, provider: b.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) }))"
            } else {
                "Start without mail"
            }
            let go: () -> Void = {
                if any { set { $0.step = 3 } }
                else if let b = only { set { $0.boxes = [b.id]; $0.step = 3 } }
                else { openFolder(desk.startBills(boxes: [], since: "", photos: s.photos)) }
            }
            let back: () -> Void = { set { $0.step = 1; $0.bills = false; $0.boxes = [] } }
            Group {
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        Button(mainLabel, action: go).buttonStyle(MainButton())
                        Button("Back", action: back).buttonStyle(OutlineButton())
                    }
                } else {
                    HStack(spacing: 8) {
                        Button(action: back) {
                            Text("Back").voice(.strong).padding(.horizontal, 20).padding(.vertical, 12)
                                .frame(minHeight: 50)
                                .overlay { RoundedRectangle(cornerRadius: 25, style: .circular).strokeBorder(Ink.text, lineWidth: 2) }
                                .contentShape(.rect(cornerRadius: 25, style: .circular))
                        }
                        .buttonStyle(.plain)
                        Button(mainLabel, action: go).buttonStyle(MainButton())
                    }
                }
            }
            .disabled(busy)
        } else {
            Pair {
                if s.healthSomeone {
                    Button(HealthWords.back) { set { $0.healthSomeone = false; $0.healthPatient = "" } }.buttonStyle(OutlineButton())
                    if !s.healthPatient.isBlank {
                        Button(HealthWords.start) { openFolder(desk.startHealth(patient: s.healthPatient)) }.buttonStyle(MainButton())
                    }
                } else if s.healthCard && s.healthStep == 2 {
                    Button(HealthWords.back) { set { $0.healthStep = 1 } }.buttonStyle(OutlineButton())
                    Button(HealthWords.start) {
                        let chosen = Set(boxes.filter { desk.usable($0) && s.boxes.contains($0.id) }.map(\.id))
                        openFolder(desk.startHealth(boxes: chosen))
                    }.buttonStyle(MainButton())
                } else if s.healthCard {
                    let usableBoxes = boxes.filter { desk.usable($0) }
                    Button(HealthWords.back) { set { $0.healthCard = false; $0.healthStep = 1 } }.buttonStyle(OutlineButton())
                    if !usableBoxes.isEmpty {
                        Button(HealthWords.next) { set { $0.healthStep = 2; $0.boxes = Set(usableBoxes.map(\.id)) } }.buttonStyle(MainButton())
                    } else {
                        Button(HealthWords.start) { openFolder(desk.startHealth()) }.buttonStyle(MainButton())
                    }
                } else {
                    switch s.step {
                    case 1:
                        Button("Start empty") { gather(empty: true) }.buttonStyle(OutlineButton())
                        if !s.about.isBlank {
                            Button("Next") { set { $0.step = 2 } }.buttonStyle(MainButton())
                        }
                    case 2 where s.trip:
                        // A trip goes on to Where to? when its line names no place, and gathers from here when it does.
                        Button("Back") { set { $0.step = 1 } }.buttonStyle(OutlineButton())
                        let only = boxes.count == 1 && desk.usable(boxes[0]) ? boxes[0] : nil
                        let name = only.map { b in MailName.of(MailName.Box(address: b.address, provider: b.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) }) }
                        Button(name.map { "Look in \($0)" } ?? (steps == 3 ? "Next" : TripSetup.go(mail: any))) {
                            var x = s
                            if let only { x.boxes = [only.id] }
                            if steps == 3 { desk.start = x; set { $0.step = 3 } } else { gatherTrip(x) }
                        }.buttonStyle(MainButton())
                    case 2:
                        Button("Back") { set { $0.step = 1 } }.buttonStyle(OutlineButton())
                        if any { Button("Next") { set { $0.step = 3 } }.buttonStyle(MainButton()) }
                        else if boxes.count == 1, desk.usable(boxes[0]) {
                            let b = boxes[0], name = MailName.of(MailName.Box(address: b.address, provider: b.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) })
                            Button("Look in \(name)") { set { $0.boxes = [b.id]; $0.step = 3 } }.buttonStyle(MainButton())
                        } else { Button("Start empty") { gather() }.buttonStyle(MainButton()) }
                    default:
                        Button("Back") { set { $0.step = 2 } }.buttonStyle(OutlineButton())
                        if s.bills {
                            let since = months == 0 ? "" : today.plus(months: -months).iso
                            Button("Start Your bills") { openFolder(desk.startBills(boxes: s.boxes, since: since, photos: s.photos)) }.buttonStyle(MainButton())
                        } else if s.trip { if !s.place.isBlank { Button(TripSetup.go(mail: any)) { gatherTrip(s) }.buttonStyle(MainButton()) } } else { Button("Gather") { gather() }.buttonStyle(MainButton()) }
                    }
                }
            }
            .disabled(busy)
        }
    }
    private func gatherTrip(_ x: FolderStart) {
        desk.gather(x, since: tripSince) { f in
            guard let i = router.path.lastIndex(of: .newFolder) else { return }
            router.path[i] = .folder(f.id)
        }
    }
    private func gather(empty: Bool = false) {
        var x = s
        if empty { x.about = "" }
        let since = empty || months == 0 ? "" : (s.months == nil ? FolderSpan.of(s.about, today: today) : today.plus(months: -months)).iso
        desk.gather(x, since: since) { f in
            // Left meanwhile, the folder waits in the list.
            guard let i = router.path.lastIndex(of: .newFolder) else { return }
            router.path[i] = .folder(f.id)
        }
    }
}
