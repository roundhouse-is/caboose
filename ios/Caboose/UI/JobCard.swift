import SwiftUI

/// What goes on at a computer, or went on there. It follows the computer as long as it is on the screen, and says at once what is known.
struct JobCardRow: View {
    let entry: Entry, kept: JobNote
    init(entry: Entry, note: JobNote) { self.entry = entry; kept = note }
    @State private var busy: JobTap?
    @State private var said: ComputerDesk.Said?
    @State private var list: CardList?
    @State private var now = Int(Date().timeIntervalSince1970)

    var body: some View {
        let desk = ComputerShelf.shared.desk(kept.computer), work = desk.work(kept.work)
        // The app was closed while it began, and the computer knows nothing of it: the same one can be asked for again.
        let left = work == nil && kept.last == nil && kept.refused == nil && desk.view.reach == .here && !JobRun.starts.contains(kept.work)
        let note: JobNote = if left { { var n = kept; n.refused = .unreachable; return n }() } else { kept }
        let known = JobRun.known(work, note.last)
        let card: ComputerOkCard? = if case .needsOk(let c)? = known?.state { c } else { nil }
        let paired = desk.view.computer?.access == .in
        let here = desk.view.reach == .here || desk.view.reach == .asking
        let loaded = desk.view.reach == .here && desk.view.computer?.state != nil && paired && !JobRun.starts.contains(note.work)
        let face = JobFace.of(note, work, here: here, paired: paired, now: now, loaded: loaded)
        let open = desk.view.computer != nil && (face.tone == .going || face.tone == .asks || note.refused != nil && work == nil)
        let gate = JobNotes.waiting(note.work)?.approval
        let mine = list?.ok == card?.ok ? list : nil
        JobCard(face: face, yes: card.map(JobWords.yes), always: gate.flatMap { $0.once ? nil : $0.alwaysLabel }, other: gate?.other?.label, busy: busy, list: mine,
                fault: said.flatMap { ComputerPageWords.said($0, ComputerWords.name(note.name), now: now) }.map { "\($0.title) \($0.rest)".trimmingCharacters(in: .whitespaces) },
                onAlways: { JobNotes.waiting(note.work)?.resolve(.always) }, onOther: { JobNotes.other(note.work) }) { tap in
            guard busy == nil else { return }
            busy = tap; said = nil
            // It goes on when the chat is left: a yes must reach the computer.
            Task {
                if tap == .showList, let card {
                    let next = try? await CardLists { await desk.hear(.showList(.init(work: $0, after: $1))).result }.next(note.work, card, mine)
                    if let next { list = next } else { said = .notReached }
                } else { said = await JobNotes.tap(entry, note, tap, mine) }
                busy = nil
            }
        }
        .task(id: open) { if open { await desk.watch() } }
        .task(id: card?.until) {
            now = Int(Date().timeIntervalSince1970)
            guard let until = card?.until, Int(until) > now else { return }
            try? await Task.sleep(for: .seconds(Int(until) - now + 1))
            now = Int(Date().timeIntervalSince1970)
        }
        .onChange(of: work, initial: true) {
            if let work, work != note.last, note.last.map(WorkRules.isOver) != true || WorkRules.isOver(work), let c = entry.modelContext {
                JobNotes.change(c, note.work) { $0.last = work }
            }
        }
    }
}

struct JobCard: View {
    let face: JobFace
    /// `other` is the other folder that may be meant.
    var yes: String?, always: String?, other: String?, busy: JobTap?, list: CardList?, fault: String?
    var onAlways: () -> Void = {}
    var onOther: () -> Void = {}
    var onTap: (JobTap) -> Void = { _ in }
    @Environment(\.dynamicTypeSize) private var type

    private var lamp: Color { switch face.tone { case .going, .asks: Ink.amber; case .done: Ink.green; case .bad: Ink.red; case .over: Ink.faint } }
    private var rows: [String] {
        guard let list else { return face.rows }
        let moves = list.moves.map { "\($0.from.split(separator: "/").last.map(String.init) ?? $0.from) to \($0.to)" }
        return list.count > moves.count ? moves + ["and \(list.count - moves.count) more"] : moves
    }

    var body: some View {
        let asks = face.tone == .asks, more = face.taps.contains(.showList) && (list == nil || list?.more != nil)
        let others = face.taps.filter { ![.yes, .no, .showList].contains($0) }
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Lamp(color: lamp, pulse: face.tone == .going || asks).firstLine(of: .body)
                    Text(face.title).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                }
                ForEach(face.lines, id: \.self) { Text($0).voice(.small, asks ? Ink.text : Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading).background(asks ? Ink.amberFill : .clear)
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                Rule()
                Text(row).voice(.small).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
            }
            if !rows.isEmpty, !face.taps.isEmpty || fault != nil { Rule() }
            if let fault { Text(fault).voice(.small, Ink.redText).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 14).padding(.vertical, 10) }
            if more {
                Button(busy == .showList ? "Getting the list" : list == nil ? "Show the whole list" : "Show more") { onTap(.showList) }
                    .buttonStyle(WordButton(color: Ink.text)).disabled(busy != nil).padding(.horizontal, 14)
            }
            if let other, face.taps.contains(.yes) { Button(other, action: onOther).buttonStyle(WordButton(color: Ink.text)).disabled(busy != nil).padding(.horizontal, 14) }
            if type.isAccessibilitySize, !rows.isEmpty, !face.at.isEmpty, face.taps.contains(.yes) { Text(face.at).voice(.small).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 14).padding(.top, 8) }
            if face.taps.contains(.yes) {
                VStack(spacing: type.isAccessibilitySize ? 0 : 2) {
                    Pair {
                        Button("Not now") { onTap(.no) }.buttonStyle(OutlineButton())
                        Button(yes ?? "Go on") { onTap(.yes) }.buttonStyle(MainButton())
                    }
                    if let always { Button(always, action: onAlways).buttonStyle(WordButton(color: Ink.text)) } else { Color.clear.frame(height: 8) }
                }
                .disabled(busy != nil).padding(.horizontal, 14).padding(.top, 10).padding(.bottom, 4)
            }
            if !others.isEmpty {
                Pair { ForEach(others, id: \.self) { t in Button(busy == t ? going(t) : word(t)) { onTap(t) }.buttonStyle(OutlineButton()) } }
                    .disabled(busy != nil).padding(.horizontal, 14).padding(.top, rows.isEmpty ? 0 : 12).padding(.bottom, 14)
            }
        }
        .clipShape(.rect(cornerRadius: 14)).card(asks ? Ink.amber : Ink.line)
    }

    private func word(_ t: JobTap) -> String { switch t { case .stop: "Stop it"; case .undo: "Undo"; case .goOn, .yes: "Go on"; case .tryAgain: "Try again"; case .tryAgainWarned: "Try again (may run twice)"; case .without: "Start without them"; case .no: "Not now"; case .showList: "Show the whole list" } }
    private func going(_ t: JobTap) -> String { switch t { case .stop: "Stopping"; case .undo: "Taking it back"; default: "Starting" } }
}

/// A website that asked for a password, where the phone types nothing. It follows the list of the computer while it is on the screen, and starts nothing by itself.
struct SignInCardRow: View {
    let note: SignInNote, onAgain: () -> Void
    var body: some View {
        let desk = ComputerShelf.shared.desk(note.computer), view = desk.view, known = view.computer != nil
        let connected = view.computer?.access == .in, now = Int(Date().timeIntervalSince1970), links = BrowserLinks.shared
        SignInCard(face: note.noBrowser == nil ? ComputerWebsites.face(note, view.sites, connected: connected, now: now) : ComputerWebsites.browserFace(note, links.said[note], connected: connected),
                   onAgain: onAgain) { Task { await links.tap(note, desk, now: now) } }
            .disabled(links.said[note] == .asking)
            .task(id: known) { if known { await desk.watch() } }
    }
}

struct SignInCard: View {
    let face: ComputerWebsites.Face
    var onAgain: () -> Void = {}, onShow: () -> Void = {}
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text(ComputerWebsites.whole(face.title)).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityLabel(face.title).accessibilityAddTraits(.isHeader)
                ForEach(face.lines, id: \.self) { Text($0).voice(.small).fixedSize(horizontal: false, vertical: true) }
            }
            if !face.show.isEmpty { Button(face.show, action: onShow).buttonStyle(MainButton()) }
            if face.again {
                let again = Button(ComputerPageWords.tryAgain, action: onAgain)
                if face.ready { again.buttonStyle(MainButton()) } else { again.buttonStyle(OutlineButton(inline: true)) }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line)
        .onChange(of: face.title) { AccessibilityNotification.Announcement("\(face.title) \(face.lines.joined(separator: " "))").post() }
    }
}

/// Words that can name a website: the name breaks only after a dot, see `ComputerWebsites.fitted`.
struct SiteWords: View {
    let text: String, voice: Voice
    @ScaledMetric private var size: CGFloat
    @State private var room: CGFloat = 0
    init(_ text: String, _ voice: Voice) { self.text = text; self.voice = voice; _size = ScaledMetric(wrappedValue: voice.size, relativeTo: voice.style) }
    var body: some View {
        let fit = ComputerWebsites.fitted(text, room: room) { Face.ruled($0, size, 700).size().width.rounded(.up) }
        Text(fit.text).font(voice.font(size * fit.scale)).foregroundStyle(Ink.text).frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { room = $0 }.accessibilityLabel(text)
    }
}

/// The field of a card that asks for a password or a code of a website, see `TypedSecret`.
struct SecretEntry: View {
    @Bindable var secret: TypedSecret
    /// In Live the bar of the card names the website.
    var names = true
    let done: () -> Void
    @FocusState private var typing: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        // With large text the keyboard leaves no room for the whole card. The chat then shows this part of it, so it says itself where the words go.
        VStack(alignment: .leading, spacing: 4) {
            if names, type.isAccessibilitySize, secret.typing, !secret.website.isEmpty { SiteWords(secret.website, .smallStrong).lineLimit(2).truncationMode(.head).minimumScaleFactor(0.8) }
            field
        }
        .onChange(of: typing) { secret.typing = typing }
        .onDisappear { secret.typing = false }
        .id(ObjectIdentifier(secret))
    }
    private var field: some View {
        let name = secret.code ? "Code" : "Password"
        return SecureField("", text: $secret.text, prompt: Text(name).foregroundStyle(Ink.faint)).textContentType(secret.code ? .oneTimeCode : .password).submitLabel(.done)
            .onSubmit { if secret.ready { done() } }.padding(.horizontal, 16).padding(.vertical, 6).frame(minHeight: 50).voice(.body).fixedSize(horizontal: false, vertical: true).card(Ink.edge).accessibilityLabel(name).focused($typing)
    }
}
