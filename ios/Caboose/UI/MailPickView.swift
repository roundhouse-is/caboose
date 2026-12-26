import SwiftUI

/// "Add mails": the newest mails of the mailboxes with a search, to tick one or several. `here` says of a mail that it is there already, and `known`
/// are senders to offer while typing. `add` gets the whole mails, in a chat the files that the person left out, by the row and the part, and what says
/// before each mail whether the person still wants it.
struct MailPickView: View {
    typealias Skip = Set<String>
    let purpose: PickFor
    var words = ""
    /// How many more may be ticked, all that go at once without it.
    var room: Int?
    var known: [MailPick.Sender] = []
    let here: (PickRow) -> String?
    let add: ([(box: Int, mail: Mail)], Skip, _ alive: @escaping () -> Bool) async throws -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var picker: MailPicker?
    @State private var typed = ""
    @State private var reading: PickRow?
    @State private var skip = Skip()
    @State private var busy = ""
    @State private var fault = ""
    @State private var full = false
    @State private var run: Run?
    @State private var asksTime = false
    @State private var asksDays = false
    @State private var signing: Mailbox?
    @FocusState private var writes: Bool
    private var big: Bool { type.isAccessibilitySize }
    /// One time that mails are added. `stopped` when the person closed the page while they went in.
    private final class Run { var task: Task<Void, Never>?, putting = false, stopped = false }
    static func key(_ box: Int, _ uid: Int, _ f: Parsed.Attachment) -> String { "\(box) \(uid) \(f.part) \(f.name)" }

    var body: some View {
        NavigationStack {
            Group { if let picker { list(picker) } else { Color.clear } }
                .background(Ink.ground).navigationTitle("Add mails").toolbarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { if let run { if run.putting { run.stopped = true } else { run.task?.cancel() } }; dismiss() }.tint(Ink.text) } }
                .navigationDestination(item: $reading) { r in
                    if let picker { MailPickRead(row: r, picker: picker, purpose: purpose, here: here(r), busy: busy, fault: fault, skip: $skip) { if picker.others(r) { let fits = picker.hold(r); if fits { reading = nil }; return fits }; put([r]); return true } }
                }
        }
        .interactiveDismissDisabled(!busy.isEmpty || picker?.picked.isEmpty == false)
        .onAppear {
            guard picker == nil else { return }
            let p = MailPicker(app.mail.desk, purpose, room: room)
            picker = p; typed = words
            if words.isBlank { p.look() } else { p.find(words) }
        }
        .onDisappear { picker?.close() }
        .sheetUnderLock(item: $signing, onDismiss: { picker?.boxes.filter { $0.state == .signIn }.forEach { picker?.again($0.id) } }) { AddMailView(old: $0) }
        .sheetUnderLock(isPresented: $asksDays) { if let picker { PickDays(had: picker.time) { picker.set(PickTime(span: .dates, from: $0, to: $1)) } } }
        .sheetUnderLock(isPresented: $asksTime) { if let picker { PickTimes(now: picker.time.span) { time($0, picker) } } }
    }

    private func time(_ s: PickSpan, _ p: MailPicker) { if s == .dates { asksDays = true } else { p.set(PickTime(span: s)) } }
    private func find(_ p: MailPicker, _ words: String, address: String = "") { writes = false; typed = words; p.find(words, address: address) }
    private func put(_ rows: [PickRow]) {
        guard let picker, busy.isEmpty, !rows.isEmpty else { return }
        busy = "Getting \(MailPick.mails(rows.count))"; fault = ""
        let mine = Run()
        run = mine
        mine.task = Task {
            defer { busy = ""; run = nil }
            do {
                var got: [(box: Int, mail: Mail)] = []
                for r in rows { got.append((r.box, try await picker.read(r))) }
                busy = "Adding \(MailPick.mails(rows.count))"
                mine.putting = true
                try await add(got, skip) { !mine.stopped }
                if !mine.stopped { dismiss() }
            } catch { fault = "\(MailPick.notAdded(rows.count)) \(app.folders.told(error))" }
        }
    }

    // MARK: The list

    private func list(_ p: MailPicker) -> some View {
        // While the words are not looked for yet, the page offers whom they may mean.
        let typing = !typed.isBlank && typed.trimmingCharacters(in: .whitespacesAndNewlines) != p.typed
        return ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    SearchBox(label: "Address or subject", words: $typed, focus: $writes).onSubmit { if !typed.isBlank { find(p, typed) } }
                        .onChange(of: typed) { if typed.isEmpty, p.asked { p.find("") } }.id("top")
                    if typing { offers(p) } else { results(p) }
                }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: p.time) { reader.scrollTo("top", anchor: .top) }.onChange(of: p.typed) { reader.scrollTo("top", anchor: .top) }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            // Also in large text: the list can be long, and what a tick did must be in sight.
            if !typing, shows(p) { VStack(spacing: 0) { Rule(heavy: true); foot(p).padding(big ? 12 : 16) }.dynamicTypeSize(...DynamicTypeSize.accessibility3).background { Ink.ground.ignoresSafeArea(edges: .bottom) } }
        }
        .toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
    }
    private func shows(_ p: MailPicker) -> Bool { !p.picked.isEmpty || !busy.isEmpty || !fault.isEmpty }
    @ViewBuilder private func foot(_ p: MailPicker) -> some View { if shows(p) { PickFoot(n: p.picked.count, purpose: purpose, busy: busy, fault: fault, full: full) { put(p.picked) } } }

    @ViewBuilder private func offers(_ p: MailPicker) -> some View {
        let l = MailPick.senders(typed, p.rows.map { MailPick.Sender(name: MailText.header($0.mail.name), address: $0.mail.from) } + known)
        if !l.isEmpty {
            Stencil("People and senders").accessibilityAddTraits(.isHeader)
            Panel { ForEach(l, id: \.self) { o in
                if o != l.first { Rule() }
                GoRow(title: o.name.isBlank ? o.address : o.name, line: o.name.isBlank ? "" : o.address) { find(p, o.name.isBlank ? o.address : o.name, address: o.address) }.inPanel()
                    .accessibilityHint("Looks for mails from and to this address")
            } }
        }
        Button("Search your mail") { find(p, typed) }.buttonStyle(MainButton())
        Text("Only your mailbox gets these words.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private func results(_ p: MailPicker) -> some View {
        if big { Panel { GoRow(title: MailPick.line(p.time, .current)) { asksTime = true }.inPanel().accessibilityHint("Changes the time") } }
        else {
            // One row where it fits, and else two that are even: one button alone looks lost.
            ViewThatFits(in: .horizontal) { chips(PickSpan.buttons, p); VStack(alignment: .leading, spacing: 8) { chips(PickSpan.buttons.prefix(3), p); chips(PickSpan.buttons.dropFirst(3), p) } }
            if p.time.span == .dates || !PickSpan.buttons.contains(p.time.span) { Text(MailPick.line(p.time, .current)).voice(.small, Ink.soft) }
        }
        if !p.address.isEmpty { Text("From and to \(p.address)").voice(.small, Ink.soft) }
        if p.inside { Text("Looked inside the mails too.").voice(.small, Ink.soft) }
        ForEach(p.boxes, id: \.id) { b in card(p, b.id, b.name, b.state) }
        if p.waiting { PickBusy(text: p.asked ? "Searching your mail" : "Getting your newest mails") }
        else if p.rows.isEmpty, !p.open, p.boxes.contains(where: { $0.state == .done }) { nothing(p) }
        else if !p.rows.isEmpty {
            HStack { Stencil(MailPick.mails(p.total)).accessibilityAddTraits(.isHeader); Spacer(); if !big { Stencil("Newest first") } }
            LazyVStack(spacing: 0) {
                ForEach(p.rows) { r in
                    if r != p.rows.first { Rule() }
                    MailPickLine(row: r, box: p.boxes.count > 1 ? p.name(r.box) : "", here: here(r), on: p.picked.contains(r)) { full = !p.tick(r) } read: { writes = false; reading = r }
                        .onAppear { if r == p.rows.last { p.next() } }
                }
            }
            .card()
            if p.loadingMore { PickBusy(text: "Getting older mails") }
            else if !p.open, let w = MailPick.wider(p.time).first { Button("Look further back") { p.set(PickTime(span: w)) }.buttonStyle(OutlineButton()).accessibilityLabel("Look further back: \(w.line)") }
        }
    }

    private func chips(_ l: some Sequence<PickSpan>, _ p: MailPicker) -> some View { HStack(spacing: 5) { ForEach(Array(l), id: \.self) { s in Chip(text: s.label, on: p.time.span == s, slim: true) { time(s, p) } } } }

    /// What a mailbox needs when it did not answer. Nothing for one that did.
    @ViewBuilder private func card(_ p: MailPicker, _ box: Int, _ name: String, _ how: PickBox) -> some View {
        let only = p.boxes.count == 1, shown = MailPick.from(p.boxes.filter { b in b.state == .done && p.rows.contains { $0.box == b.id } }.map(\.name))
        switch how {
        case .asking, .done: EmptyView()
        case .slow: trouble("\(name) is slow to answer", shown.isEmpty ? "Its mails come here when it does." : shown, "Try now", name) { p.again(box) }
        case .offline: trouble(only ? "No connection" : "No connection to \(name)", only ? "Your mails are in your mailbox, not on this phone. The list comes when the connection is back." : shown, "Try again", name) { p.again(box) }
        case .down: trouble("\(name) did not answer", shown.isEmpty ? "Your mails are safe in your mailbox." : shown, "Try again", name) { p.again(box) }
        case .noSearch: trouble("\(name) cannot search for these letters", "Use other words, or pick a time and look through the mails.", "", name) {}
        case .signIn: trouble("\(name) needs you to sign in again", only ? "Then your mails are here." : shown.isEmpty ? "Then its mails are here." : shown, "Sign in", name) { signing = app.mail.desk.boxes().first { $0.id == box } }
        }
    }
    private func trouble(_ title: String, _ line: String, _ button: String, _ name: String, _ act: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 4) { Text(title).voice(.strong); if !line.isEmpty { Text(line).voice(.body) } }.fixedSize(horizontal: false, vertical: true).accessibilityElement(children: .combine)
            if !button.isEmpty { Button(button, action: act).buttonStyle(OutlineButton()).accessibilityLabel("\(button): \(name)") }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.surface)
        .onAppear { AccessibilityNotification.Announcement("\(title). \(line)").post() }
    }

    @ViewBuilder private func nothing(_ p: MailPicker) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(MailPick.none(p.time, asked: p.asked)).voice(.title).accessibilityAddTraits(.isHeader)
            if let m = p.more {
                Text(MailPick.more(p.time, m.span, m.count, inside: p.inside, asked: p.asked)).voice(.body)
                if let s = m.span { Button(MailPick.show(m.count)) { p.set(PickTime(span: s)) }.buttonStyle(MainButton()) }
                if !p.typed.isEmpty, p.address.isEmpty, !p.inside { Button("Look inside the mails too") { p.lookInside() }.buttonStyle(OutlineButton()) }
            } else { PickBusy(text: "Looking further back") }
            Text(MailPick.reach(p.boxes.filter { p.inboxOnly.contains($0.id) }.map(\.name), p.boxes.count)).voice(.small, Ink.soft)
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// Something is being done, with a lamp.
struct PickBusy: View {
    let text: String
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(text).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }.accessibilityElement(children: .combine)
    }
}

private struct PickFoot: View {
    let n: Int, purpose: PickFor, busy: String, fault: String, full: Bool, add: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !fault.isEmpty { Text(fault).voice(.body, Ink.redText).fixedSize(horizontal: false, vertical: true) }
            if !busy.isEmpty { PickBusy(text: busy) } else {
                Text(full ? MailPick.full(purpose.most) : purpose.line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                if n > 0 { Button(MailPick.button(n), action: add).buttonStyle(MainButton()) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onChange(of: full) { if full { AccessibilityNotification.Announcement(MailPick.full(purpose.most)).post() } }
    }
}

private struct MailTick: View {
    let on: Bool
    var dim = false
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 24
    var body: some View {
        let s = min(size, 40)
        RoundedRectangle(cornerRadius: 6).fill(on && !dim ? Ink.text : Ink.surface).strokeBorder(dim ? Ink.line : Ink.text, lineWidth: 2).frame(width: s, height: s)
            .overlay { if on { Image(systemName: "checkmark").font(.system(size: s * 0.55, weight: .bold)).foregroundStyle(dim ? Ink.soft : Ink.ground) } }.accessibilityHidden(true)
    }
}

/// One mail of the list: a tap ticks it, and the arrow opens it to read.
private struct MailPickLine: View {
    let row: PickRow, box: String, here: String?, on: Bool, tick: () -> Void, read: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    private var time: String { row.mail.date.map { BillWords.days(MailPick.at($0, now: .now, .current)) } ?? "" }
    private var small: String { [box, MailPick.fileCount(row.files.count)].filter { !$0.isEmpty }.joined(separator: ", ") }
    /// What a screen reader says for the row. The arrow is a button of its own.
    private var said: String { [row.who, row.subject, time, small, here ?? ""].filter { !$0.isEmpty }.joined(separator: ", ") }
    private var state: String { here != nil ? "" : on ? "Ticked" : "Not ticked" }
    var body: some View {
        let big = type.isAccessibilitySize
        ZStack(alignment: big ? .topTrailing : .trailing) {
            Button { if here == nil { tick() } } label: { line(big) }
                .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityAddTraits(here == nil ? .isButton : [])
                .accessibilityLabel(said).accessibilityValue(state).accessibilityIdentifier("pick-\(row.mail.uid)")
            arrow
        }
    }
    @ViewBuilder private func line(_ big: Bool) -> some View {
        let tick = MailTick(on: on || here != nil, dim: here != nil)
        if big {
            VStack(alignment: .leading, spacing: 10) { tick; words(big) }.padding(14).frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect)
        } else {
            HStack(alignment: .top, spacing: 12) { tick; words(big) }.padding(.leading, 14).padding(.trailing, 48).padding(.vertical, 12).contentShape(.rect)
        }
    }
    private var arrow: some View {
        Button("Read this mail: \(row.subject)", systemImage: "chevron.right", action: read).labelStyle(.iconOnly).font(.system(size: 16, weight: .bold)).foregroundStyle(Ink.text)
            .buttonStyle(.plain).frame(width: 48).frame(minHeight: 48).contentShape(.rect)
    }
    private func words(_ big: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            if big { Text(row.who).voice(.strong); Text(time).voice(.small, Ink.soft) }
            else { HStack(alignment: .firstTextBaseline, spacing: 8) { Text(row.who).voice(.strong).lineLimit(1); Spacer(minLength: 0); Text(time).voice(.small, Ink.soft).fixedSize() } }
            Text(row.subject).voice(.body).lineLimit(big ? 4 : 2)
            if !small.isEmpty { Text(small).voice(.small, Ink.soft) }
            if let here { Text(here).voice(.smallStrong) }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// One mail to read before it goes in.
private struct MailPickRead: View {
    let row: PickRow, picker: MailPicker, purpose: PickFor, here: String?, busy: String, fault: String
    @Binding var skip: MailPickView.Skip
    /// False when no more go at once.
    let add: () -> Bool
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var full = false
    @State private var mail: Mail?
    @State private var missing = ""
    @State private var turn = 0

    var body: some View {
        let big = type.isAccessibilitySize
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                MailTop(row: row)
                let files = MailPick.files(mail?.parsed.attachments ?? row.mail.parsed.attachments)
                if !files.isEmpty { Panel { ForEach(Array(files.enumerated()), id: \.offset) { i, f in if i > 0 { Rule() }; file(f) } } }
                if let mail { Rule(); MailShape(mail: mail) } else if !missing.isEmpty { Text(missing).voice(.body); Button("Try again") { turn += 1 }.buttonStyle(OutlineButton()) } else { PickBusy(text: "Getting the mail") }
            }
            .fixedSize(horizontal: false, vertical: true).padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { VStack(spacing: 0) { Rule(heavy: true); foot.padding(big ? 12 : 16) }.dynamicTypeSize(...DynamicTypeSize.accessibility3).background { Ink.ground.ignoresSafeArea(edges: .bottom) } }
        .background(Ink.ground).navigationTitle("Mail").toolbarTitleDisplayMode(.inline).toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
        .task(id: turn) { guard mail == nil else { return }; missing = ""; do { mail = try await picker.read(row) } catch is CancellationError {} catch { missing = app.folders.told(error) } }
    }
    @ViewBuilder private var foot: some View {
        if let here { Text(here).voice(.strong).frame(maxWidth: .infinity, alignment: .leading) } else {
            VStack(alignment: .leading, spacing: 8) {
                if !fault.isEmpty { Text(fault).voice(.body, Ink.redText).fixedSize(horizontal: false, vertical: true) }
                if !busy.isEmpty { PickBusy(text: busy) } else {
                    Text(full ? MailPick.full(purpose.most) : purpose.line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    Button("Add this mail") { full = !add(); if full { AccessibilityNotification.Announcement(MailPick.full(purpose.most)).post() } }.buttonStyle(MainButton()).disabled(mail == nil)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
    @ViewBuilder private func file(_ f: Parsed.Attachment) -> some View {
        let name = MailFile.named(f), size = MailPick.size(f.size), key = MailPickView.key(row.box, row.mail.uid, f), on = !skip.contains(key)
        if purpose == .chat, here == nil, MailFile.refusal(name, f.size) == nil {
            Button { if on { _ = skip.insert(key) } else { _ = skip.remove(key) } } label: {
                HStack(alignment: .top, spacing: 12) {
                    MailTick(on: on)
                    VStack(alignment: .leading, spacing: 2) { Text(name).voice(.strong); Text((on ? "Goes along, " : "Stays in your mailbox, ") + size).voice(.small, Ink.soft) }.multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                .padding(14).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
        } else {
            VStack(alignment: .leading, spacing: 2) { Text(name).voice(.strong); Text(size).voice(.small, Ink.soft) }.padding(14).frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
        }
    }
}

/// What a mail is about, who wrote it and when.
struct MailTop: View {
    let row: PickRow
    var body: some View {
        Text(row.subject).voice(.title).accessibilityAddTraits(.isHeader)
        VStack(alignment: .leading, spacing: 2) {
            Text(row.who).voice(.strong)
            if row.who != row.mail.from { Text(row.mail.from).voice(.small, Ink.soft) }
            if let d = row.mail.date { let day = MailPick.at(d, now: .now, .current), t = Self.clock(d); Text(BillWords.days(day == t ? "Today, \(t)" : "\(day), \(t)")).voice(.small, Ink.soft) }
        }
    }
    private static func clock(_ d: Date) -> String { d.formatted(Date.VerbatimFormatStyle(format: "\(hour: .twoDigits(clock: .twentyFourHour, hourCycle: .zeroBased)):\(minute: .twoDigits)", locale: Locale(identifier: "en_US_POSIX"), timeZone: .current, calendar: .current)) }
}

/// The words of a mail, those of older mails in it folded away.
struct MailShape: View {
    let mail: Mail
    var body: some View {
        let kept = { var k = FolderMail(); k.sender = mail.from; k.text = MailText.clean(mail.parsed.text); k.look = mail.parsed.look; return k }()
        return MailLookView(mail: kept, entries: [], quote: "") { _ in Text(kept.text).voice(.body).textSelection(.enabled) }
    }
}

/// The times as a list, where the buttons do not fit.
private struct PickTimes: View {
    let now: PickSpan, pick: (PickSpan) -> Void
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        SheetPage(title: "How far back") {
            Panel { ForEach(PickSpan.buttons, id: \.self) { s in
                if s != PickSpan.buttons.first { Rule() }
                GoRow(title: s == .dates ? "From day to day" : s.line, line: s == now ? "Shown now" : "") { dismiss(); Task { pick(s) } }.inPanel()
            } }
        }
    }
}

/// Two days, both included.
private struct PickDays: View {
    let show: (Date, Date) -> Void
    @State private var from: Date
    @State private var to: Date
    @Environment(\.dismiss) private var dismiss
    init(had: PickTime, show: @escaping (Date, Date) -> Void) {
        self.show = show
        _from = State(initialValue: had.from ?? Calendar.current.date(byAdding: .month, value: -1, to: .now) ?? .now); _to = State(initialValue: had.to ?? .now)
    }
    var body: some View {
        SheetPage(title: "From day to day") {
            VStack(spacing: 0) {
                DatePicker("From", selection: $from, in: ...Date.now, displayedComponents: .date).voice(.strong).tint(Ink.redText).padding(14)
                Rule()
                DatePicker("To", selection: $to, in: ...Date.now, displayedComponents: .date).voice(.strong).tint(Ink.redText).padding(14)
            }
            .card()
            Button("Show mails") { dismiss(); show(from, to) }.buttonStyle(MainButton())
            Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
        }
    }
}
