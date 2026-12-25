import Network
import SwiftUI

/// One step into a folder. The path goes back to the computer as it came, and only the name is for the eye.
nonisolated struct ComputerStep: Hashable, Sendable { let name: String, path: String }

/// Where a person is on the pages of a computer.
nonisolated enum ComputerAt: Hashable, Sendable {
    /// Connecting when there is none, the computer when there is one, else all of them.
    case home
    /// `again` is the one that the person connects again.
    case connect(again: ComputerId? = nil)
    case one(ComputerId), folders(ComputerId), leave(ComputerId)
    case folder(ComputerId, ComputerId, [ComputerStep])
    case file(ComputerId, ComputerId, ComputerItem)

    /// The computer that the page is about.
    var id: ComputerId? {
        switch self {
        case .home: nil
        case .connect(let again): again
        case .one(let id), .folders(let id), .leave(let id), .folder(let id, _, _), .file(let id, _, _): id
        }
    }
}

private var seconds: Int { Int(Date().timeIntervalSince1970) }

/// Connecting a computer, and its folders. No release has a way here, see `ComputerSwitch`.
struct ComputerPages: View {
    let place: ComputerAt
    @Binding var path: [SettingsPage]
    /// A file went to a chat, so these pages get out of its way.
    var onAsked: () -> Void = {}
    @State private var shelf = ComputerShelf.shared
    /// The first page connects one. It stays until the person has read how that ended, also when there is a computer by then.
    @State private var connecting = false

    var body: some View {
        if ComputerSwitch.on {
            Group {
                switch place {
                case .home: home
                case .connect(let again): ConnectPage(shelf: shelf, again: again, onLater: back, onRemove: { leave($0, told: false) }, onDone: start)
                case .one(let id): OnePage(shelf: shelf, id: id, open: open) { leave(id, told: false) }
                case .folders(let id): FoldersOfComputer(shelf: shelf, id: id, open: open)
                case .leave(let id): LeavePage(shelf: shelf, id: id, onStay: back) { leave(id, told: true) }
                case .folder(let id, let folder, let steps): ComputerFolderPage(shelf: shelf, id: id, folder: folder, steps: steps, open: open, onGone: back)
                case .file(let id, let folder, let item): ComputerFilePage(ComputerFetch(shelf.desk(id), folder, item), desk: shelf.desk(id), computer: shelf.name(id), onBack: back, onAsked: onAsked)
                }
            }
        }
    }

    /// Two quick taps on a row are one.
    private func open(_ place: ComputerAt) { shelf.note = ""; shelf.fault = false; if path.last != .computer(place) { path.append(.computer(place)) } }
    private func back() { if !path.isEmpty { path.removeLast() } }
    /// To the first page of this part, which looks anew what there is.
    private func start() { shelf.load(); connecting = false; path = [.computer(.home)]; shelf.round += 1 }

    /// Takes this computer off the phone, and says it when the computer could not be `told`. Whoever is somewhere else by then stays there.
    private func leave(_ id: ComputerId, told: Bool) {
        let name = shelf.name(id)
        Task {
            guard let knows = await shelf.leave(id) else { return }
            if told, !knows { shelf.note = ComputerPageWords.notTold(name) }
            if path.contains(where: { if case .computer(let at) = $0 { at.id == id } else { false } }) { start() } else { shelf.load(); shelf.round += 1 }
        }
    }

    @ViewBuilder private var home: some View {
        if shelf.failed {
            ComputerFrame(title: ComputerPageWords.title) { SaidPanel(.init(title: ComputerPageWords.unread, rest: ComputerPageWords.unreadHow)) }
        } else if let all = shelf.computers {
            Group {
                if all.isEmpty || connecting { ConnectPage(shelf: shelf, again: nil, onLater: back, onRemove: { _ in }, onDone: start).onAppear { connecting = true } }
                else if all.count == 1 { OnePage(shelf: shelf, id: all[0].id, open: open) { leave(all[0].id, told: false) } }
                else { AllPage(shelf: shelf, all: all, open: open) }
            }
            .id(shelf.round)
        } else { ComputerFrame(title: ComputerPageWords.title) {}.onAppear { shelf.load() } }
    }
}

/// A page of this part. The buttons stand at the thumb, and at the end of the words when large text needs the room.
struct ComputerFrame<Content: View, Buttons: View>: View {
    let title: String
    @ViewBuilder let content: Content
    @ViewBuilder let buttons: Buttons
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let big = type.isAccessibilitySize
        ScrollView {
            VStack(alignment: .leading, spacing: 14) { content; if big { buttons } }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize)
        .safeAreaInset(edge: .bottom, spacing: 0) { if !big, Buttons.self != EmptyView.self { VStack(spacing: 0) { buttons }.padding(16).background(Ink.ground) } }
        .grounded().navigationTitle(title).toolbarTitleDisplayMode(.inline)
    }
}
extension ComputerFrame where Buttons == EmptyView {
    init(title: String, @ViewBuilder content: () -> Content) { self.init(title: title, content: content) { EmptyView() } }
}

/// The one that leaves stands left and the main one right. With large text the main one stands on top.
struct TwoButtons<Leave: View, Main: View>: View {
    @ViewBuilder let leave: Leave
    @ViewBuilder let main: Main
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if type.isAccessibilitySize { VStack(spacing: 10) { main; leave } } else { HStack(spacing: 10) { leave; main }.fixedSize(horizontal: false, vertical: true) }
    }
}

struct SaidPanel<Button: View>: View {
    let line: ComputerPageWords.Line
    @ViewBuilder let button: Button
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 4) { Text(line.title).voice(.strong); if !line.rest.isEmpty { Text(line.rest).voice(.small) } }.accessibilityElement(children: .combine)
            button
        }
        .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
        // VoiceOver says it when it comes, wherever it stands.
        .onAppear { AccessibilityNotification.Announcement("\(line.title) \(line.rest)").post() }
    }
}
extension SaidPanel where Button == EmptyView { init(_ line: ComputerPageWords.Line) { self.init(line: line) { EmptyView() } } }

/// What is being done right now.
struct GoingLine: View {
    let words: String
    init(_ words: String) { self.words = words }
    var body: some View { HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true, size: 10); Text(words).voice(.body) }.accessibilityElement(children: .combine).accessibilityAddTraits(.updatesFrequently) }
}

/// A line that leads on.
private struct RowInto: View {
    let title: String
    var detail = "", dim = false
    let act: () -> Void
    var body: some View {
        Button(action: act) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) { Text(title).voice(.strong, dim ? Ink.soft : Ink.text); if !detail.isEmpty { Text(detail).voice(.small, Ink.soft) } }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .padding(.horizontal, 14).padding(.vertical, 10).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
    }
}

/// The heading that says how it ended, with a lamp for the colour.
private struct Ended: View {
    let words: String, color: Color
    var body: some View { HStack(spacing: 12) { Lamp(color: color, size: 14); Display(words, 32) }.onAppear { AccessibilityNotification.Announcement(words).post() } }
}

/// How far taking a computer off this phone is.
private struct Leaving: View {
    let shelf: ComputerShelf
    var body: some View { if shelf.leaving { GoingLine(ComputerPageWords.disconnecting) } else if shelf.fault { SaidPanel(.init(title: ComputerPageWords.failed)) } }
}

// MARK: Connecting

private nonisolated struct NoMeeting: ComputerMeeting { func meet(_ code: String) async throws -> ComputerMet { .not(.other) } }

private struct ConnectPage: View {
    let shelf: ComputerShelf, onLater: () -> Void, onRemove: (ComputerId) -> Void, onDone: () -> Void
    @State private var pairing: ComputerPairing
    @State private var run: Task<Void, Never>?
    init(shelf: ComputerShelf, again: ComputerId?, onLater: @escaping () -> Void, onRemove: @escaping (ComputerId) -> Void, onDone: @escaping () -> Void) {
        self.shelf = shelf; self.onLater = onLater; self.onRemove = onRemove; self.onDone = onDone
        _pairing = State(initialValue: shelf.pairing(ComputerBuild.meeting ?? NoMeeting(), again: again))
    }
    private func scanned(_ code: String) { guard case .hold = pairing.step else { return }; run = Task { await pairing.run(code) } }

    var body: some View {
        ComputerFrame(title: ComputerPageWords.connect) { content } buttons: { buttons }
            // Left: it is over here, and the computer hears of it.
            .onDisappear { run?.cancel() }
    }

    @ViewBuilder private var content: some View {
        switch pairing.step {
        case .hold(let other):
            if !shelf.note.isEmpty || shelf.lostOne { SaidPanel(.init(title: shelf.note.isEmpty ? ComputerPageWords.lost : shelf.note)).onAppear { shelf.toldLost() } }
            Display(ComputerPageWords.hold, 28)
            Text(shelf.computers?.isEmpty == true ? "\(ComputerPageWords.needsHow) \(ComputerPageWords.holdHow)" : ComputerPageWords.holdHow).voice(.body)
            if other { SaidPanel(.init(title: ComputerPageWords.otherCode)) }
            ComputerCamera(ComputerBuild.standIn, onCode: scanned)
            Text(ComputerPageWords.holdCamera).voice(.small, Ink.soft)
        case .asking: GoingLine(ComputerPageWords.asking)
        case .words(let name, let words, let replaces):
            Display(ComputerPageWords.compare, 28)
            let box = VStack(alignment: .leading, spacing: 8) { ForEach(words, id: \.self) { Text($0).voice(.display(34)).minimumScaleFactor(0.5).lineLimit(1) } }.padding(18).frame(maxWidth: .infinity, alignment: .leading).card(Ink.text)
            if let standIn = ComputerBuild.standIn { Button { standIn.yes() } label: { box }.buttonStyle(.plain) } else { box.accessibilityElement(children: .combine) }
            Text(ComputerPageWords.compareHow).voice(.body)
            if let replaces { Text(ComputerPageWords.replaces(replaces)).voice(.body) }
            GoingLine(ComputerPageWords.waiting(ComputerWords.name(name)))
        case .connected(let new, _, let old):
            Ended(words: ComputerPageWords.connected, color: Ink.green)
            Text(ComputerPageWords.connected(shelf.name(new))).voice(.body)
            if let old {
                let asks = ComputerPageWords.old(shelf.name(old))
                VStack(alignment: .leading, spacing: 6) { Text(asks.title).voice(.strong); Text(asks.rest).voice(.body) }.accessibilityElement(children: .combine)
            }
            Leaving(shelf: shelf)
        case .not(let why):
            let line = ComputerPageWords.not(why)
            Ended(words: ComputerPageWords.notConnected, color: Ink.red)
            VStack(alignment: .leading, spacing: 6) { Text(line.title).voice(.strong); Text(line.rest).voice(.body) }.accessibilityElement(children: .combine)
        }
    }

    @ViewBuilder private var buttons: some View {
        switch pairing.step {
        case .hold: Button(ComputerPageWords.later, action: onLater).buttonStyle(OutlineButton())
        case .asking, .words: Button(ComputerPageWords.stop, action: onLater).buttonStyle(OutlineButton())
        case .connected(_, _, let old?):
            TwoButtons { Button(ComputerPageWords.keepBoth, action: onDone).buttonStyle(MayBeOff(beside: true)) } main: { Button(ComputerPageWords.removeOld) { onRemove(old) }.buttonStyle(MainButton()) }.disabled(shelf.leaving)
        case .connected: Button(ComputerPageWords.done, action: onDone).buttonStyle(MainButton())
        case .not(let why) where !why.newCodeHelps: Button(ComputerPageWords.finished, action: onLater).buttonStyle(MainButton())
        case .not: TwoButtons { Button(ComputerPageWords.later, action: onLater).buttonStyle(OutlineButton()) } main: { Button(ComputerPageWords.scanNew) { pairing.again() }.buttonStyle(MainButton()) }
        }
    }
}

// MARK: The computers

/// Whether this phone has a network at all.
private struct Online: ViewModifier {
    @Binding var on: Bool
    func body(content: Content) -> some View { content.task { for await p in NWPathMonitor() { on = p.status != .unsatisfied } } }
}

private struct AllPage: View {
    let shelf: ComputerShelf, all: [KnownComputer], open: (ComputerAt) -> Void
    @State private var network = true
    var body: some View {
        ComputerFrame(title: ComputerPageWords.all) {
            if !shelf.note.isEmpty { SaidPanel(.init(title: shelf.note)) }
            VStack(spacing: 0) {
                ForEach(all, id: \.id) { c in
                    if c.id != all[0].id { Rule() }
                    RowInto(title: shelf.name(c.id), detail: ComputerPageWords.setting(shelf.desk(c.id).view, network: network, now: seconds).value) { open(.one(c.id)) }
                        .task { await shelf.desk(c.id).watch() }
                }
            }
            .card()
            Button(ComputerPageWords.addComputer) { open(.connect()) }.buttonStyle(OutlineButton())
        }
        .modifier(Online(on: $network))
    }
}

/// How it stands, above everything else on a page of this computer. Nothing when all is well. `new` leads to a new code.
private struct TopLine: View {
    let desk: ComputerDesk, stands: Standing?, name: String
    var new: (() -> Void)?
    private func again() { Task { await desk.refresh(byHand: true) } }
    var body: some View { if desk.trying { GoingLine(ComputerPageWords.asking(name)) } else { said } }

    @ViewBuilder private var said: some View {
        let view = desk.view
        switch view.reach {
        case .asking: GoingLine(ComputerPageWords.asking(name))
        case .updatePhone: SaidPanel(ComputerPageWords.not(.updatePhone))
        case .updateComputer: SaidPanel(ComputerPageWords.not(.updateComputer))
        case .notChecked:
            SaidPanel(line: ComputerPageWords.notChecked(name)) {
                let buttons = Group {
                    Button(ComputerPageWords.tryAgain, action: again)
                    if view.anew, let new { Button(ComputerPageWords.connectAgain, action: new) }
                }
                .buttonStyle(OutlineButton(inline: true))
                ViewThatFits(in: .horizontal) { HStack(spacing: 10) { buttons }; VStack(alignment: .leading, spacing: 8) { buttons } }
            }
        case .later, .failed:
            if let line = ComputerPageWords.said(view.reach == .failed ? .failed : .later(seconds: nil), name, now: seconds) { SaidPanel(line: line) { Button(ComputerPageWords.tryAgain, action: again).buttonStyle(OutlineButton(inline: true)) } }
        case .here, .notHere:
            if let stands, let line = ComputerPageWords.top(stands, name, last: view.computer?.stateAt ?? 0, now: seconds) {
                SaidPanel(line: line) {
                    switch stands { case .paused, .waiting, .connectAgain: EmptyView(); default: Button(ComputerPageWords.tryAgain, action: again).buttonStyle(OutlineButton(inline: true)) }
                }
            }
        }
    }
}

/// Under `TopLine`: a question that waits for this phone, so that it is not silent about it.
private struct AskLine: View {
    let view: ComputerDesk.View, name: String
    var body: some View { if let about = view.question(seconds) { SaidPanel(ComputerPageWords.question(about, name)) } }
}

private struct OnePage: View {
    let shelf: ComputerShelf, id: ComputerId, open: (ComputerAt) -> Void, onDelete: () -> Void
    @State private var network = true
    var body: some View {
        let desk = shelf.desk(id), view = desk.view, name = shelf.name(id), stands = view.standing(network: network, now: seconds)?.worker
        Group {
            if let stands, let gone = ComputerPageWords.gone(stands, name) {
                ComputerFrame(title: ComputerPageWords.title) {
                    Display(ComputerPageWords.notConnected, 32)
                    Text(gone.title).voice(.body)
                    if !gone.rest.isEmpty { Text(gone.rest).voice(.body) }
                    Leaving(shelf: shelf)
                } buttons: {
                    TwoButtons { Button(ComputerPageWords.deleteNow) { onDelete() }.buttonStyle(RedOutline()) }
                        main: { Button(ComputerPageWords.connectAgain) { open(.connect(again: id)) }.buttonStyle(MainButton()) }.disabled(shelf.leaving)
                }
            } else {
                ComputerFrame(title: name) {
                    if !shelf.note.isEmpty { SaidPanel(.init(title: shelf.note)) }
                    TopLine(desk: desk, stands: stands, name: name) { open(.connect(again: id)) }
                    AskLine(view: view, name: name)
                    if view.reach == .here, stands == .ready { HStack(spacing: 10) { Lamp(color: Ink.green, size: 10); Text(ComputerPageWords.ready).voice(.strong) }.accessibilityElement(children: .combine) }
                    if stands == .connectAgain { Button(ComputerPageWords.connectAgain) { open(.connect(again: id)) }.buttonStyle(MainButton()) }
                    if let folders = view.folders, view.can.contains(.folders) {
                        RowInto(title: ComputerPageWords.folders, detail: ComputerPageWords.foldersRow(own: view.computer?.state?.ownFolder != nil, folders: folders.count)) { open(.folders(id)) }.card()
                    }
                    if let others = view.computer?.state?.others, !others.isEmpty { Text(ComputerPageWords.also(others.map { ComputerText.clean($0.name, ComputerText.name) })).voice(.small, Ink.soft) }
                    VStack(spacing: 10) {
                        Button(ComputerPageWords.addComputer) { open(.connect()) }.buttonStyle(OutlineButton())
                        Button(ComputerPageWords.disconnect) { open(.leave(id)) }.buttonStyle(RedOutline())
                    }
                }
            }
        }
        .task(id: id) { await desk.watch() }.modifier(Online(on: $network))
    }
}

/// Takes something away, so it is red, and it is not the main button of a page.
private struct RedOutline: ButtonStyle {
    @Environment(\.isEnabled) private var on
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.strong, on ? Ink.redText : Ink.faint).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 20).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 50).overlay { RoundedRectangle(cornerRadius: 20, style: .circular).strokeBorder(on ? Ink.redText : Ink.edge, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 20)).opacity(configuration.isPressed ? 0.6 : 1)
    }
}

private struct LeavePage: View {
    let shelf: ComputerShelf, id: ComputerId, onStay: () -> Void, onLeave: () -> Void
    var body: some View {
        let desk = shelf.desk(id), name = shelf.name(id)
        ComputerFrame(title: ComputerPageWords.disconnect) {
            Display(ComputerPageWords.disconnect(name), 28)
            Text(ComputerPageWords.disconnectHow(reached: desk.view.reached)).voice(.body)
            Leaving(shelf: shelf)
        } buttons: {
            TwoButtons { Button(ComputerPageWords.stay, action: onStay).buttonStyle(MayBeOff(beside: true)) } main: {
                Button(ComputerPageWords.disconnect, action: onLeave).buttonStyle(MainButton())
            }
            .disabled(shelf.leaving)
        }
        .task(id: id) { await desk.watch() }
    }
}

// MARK: Its folders

private struct FoldersOfComputer: View {
    let shelf: ComputerShelf, id: ComputerId, open: (ComputerAt) -> Void
    @State private var network = true
    @State private var going = false
    @State private var said: ComputerPageWords.Line?
    var body: some View {
        let desk = shelf.desk(id), view = desk.view, name = shelf.name(id), stands = view.standing(network: network, now: seconds)?.worker, here = view.reach == .here
        ComputerFrame(title: ComputerPageWords.folders) {
            TopLine(desk: desk, stands: stands, name: name)
            if let stands, let gone = ComputerPageWords.gone(stands, name) { SaidPanel(gone) }
            else {
                AskLine(view: view, name: name)
                if let folders = view.folders {
                    if let own = view.computer?.state?.ownFolder { RowInto(title: ComputerPageWords.own, detail: ComputerPageWords.own(own.things), dim: !here) { open(.folder(id, "own", [])) }.card() }
                    if folders.isEmpty {
                        VStack(alignment: .leading, spacing: 4) { Text(ComputerPageWords.noFolders).voice(.strong); Text(ComputerPageWords.noFoldersHow).voice(.small, Ink.soft) }
                            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
                    } else {
                        VStack(spacing: 0) {
                            ForEach(folders) { f in
                                if f.id != folders[0].id { Rule() }
                                RowInto(title: f.name, detail: ComputerPageWords.detail(f, now: seconds), dim: !here || f.away != nil) { open(.folder(id, f.id, [])) }
                            }
                        }
                        .card()
                    }
                    Button(ComputerPageWords.addFolder) {
                        going = true
                        Task { said = ComputerPageWords.said(await desk.addFolder(), name, now: seconds); going = false }
                    }
                    .buttonStyle(MayBeOff()).disabled(!here || going)
                    Text(ComputerPageWords.asks).voice(.small, Ink.soft)
                }
            }
        }
        // A new folder has come, so the words that ask for one are over.
        .onChange(of: view.folders?.count) { said = nil }
        .task(id: id) { await desk.watch() }.modifier(Online(on: $network))
    }
}

/// An outline that looks as if it does nothing while it does nothing.
private struct MayBeOff: ButtonStyle {
    /// Left of a main button: as high as that one, and with its corners.
    var beside = false
    @Environment(\.isEnabled) private var on
    @Environment(\.dynamicTypeSize) private var type
    func makeBody(configuration: Configuration) -> some View {
        let radius: CGFloat = beside && !type.isAccessibilitySize ? 25 : 20
        configuration.label.voice(.strong, on ? Ink.text : Ink.faint).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 20).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 50, maxHeight: beside ? .infinity : nil).overlay { RoundedRectangle(cornerRadius: radius, style: .circular).strokeBorder(on ? Ink.text : Ink.edge, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: radius)).opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// What lies in a folder, or below it after `steps`.
private struct ComputerFolderPage: View {
    let shelf: ComputerShelf, id: ComputerId, folder: ComputerId, steps: [ComputerStep], open: (ComputerAt) -> Void, onGone: () -> Void
    private struct Ask: Equatable { let find: String, round: Int, away: Bool }
    @State private var find = ""
    @State private var round = 0
    @State private var network = true
    @State private var asks = false
    @State private var going = false
    @State private var listing: ComputerListing
    /// The list that stands here while one of its files is open. Coming back shows it as it was.
    @State private var stays: Ask?
    init(shelf: ComputerShelf, id: ComputerId, folder: ComputerId, steps: [ComputerStep], open: @escaping (ComputerAt) -> Void, onGone: @escaping () -> Void) {
        self.shelf = shelf; self.id = id; self.folder = folder; self.steps = steps; self.open = open; self.onGone = onGone
        let desk = shelf.desk(id)
        _listing = State(initialValue: ComputerListing { await desk.list(folder, $0, find: $1, after: $2) })
    }

    var body: some View {
        let desk = shelf.desk(id), view = desk.view, name = shelf.name(id), shared = view.folders?.first { $0.id == folder }, own = folder == "own", path = steps.last?.path ?? ""
        let items = listing.shown.items, said = listing.shown.said, stands = view.standing(network: network, now: seconds)?.worker, paused = view.pause(seconds) != nil
        ComputerFrame(title: steps.last?.name ?? (own ? ComputerPageWords.own : shared?.name ?? ComputerPageWords.folders)) {
            if view.reached, let line = ComputerPageWords.top(stands ?? .ready, name, last: 0, now: seconds) { SaidPanel(line) }
            // The page says it above already.
            let told = paused && view.reached && said?.isPause == true
            let many = (own ? view.computer?.state?.ownFolder?.things ?? 0 : shared?.files ?? 0) >= ComputerPageWords.findFrom && items?.isEmpty != true && said?.again != false
            if shared?.away == nil, many || !find.isEmpty { SearchBox(label: ComputerPageWords.find, words: $find) }
            if desk.trying { GoingLine(ComputerPageWords.asking(name)) } else if let said, let line = ComputerPageWords.said(said, name, now: seconds) {
                if !told { SaidPanel(line: line) { if said.again { Button(ComputerPageWords.tryAgain) { round += 1; Task { await desk.refresh(byHand: true) } }.buttonStyle(OutlineButton(inline: true)) } }.id(line.title) }
            } else if items == nil { GoingLine(ComputerPageWords.asking(name)) }
            if let items {
                if items.isEmpty { Text(find.isEmpty ? ComputerPageWords.empty : ComputerPageWords.nothingFound).voice(.body) } else {
                    LazyVStack(spacing: 0) { ForEach(items, id: \.path) { i in if i.path != items[0].path { Rule() }; row(i) } }.card()
                }
            }
            if listing.shown.more != nil { Button(ComputerPageWords.more) { Task { await listing.more() } }.buttonStyle(MayBeOff()).disabled(listing.shown.going) }
            if steps.isEmpty, shared != nil, listing.shown.mayStop { Button(ComputerPageWords.stopShowing) { asks = true }.buttonStyle(RedOutline()).disabled(going || view.reach != .here) }
        }
        .choices($asks, "\(ComputerPageWords.stopShowing)?", note: ComputerPageWords.stopShowingHow) {
            [Choice(label: ComputerPageWords.stopIt, red: true) {
                going = true
                Task { let answer = await desk.remove(folder); if answer == .done { onGone() } else { listing.says(answer) }; going = false }
            }]
        }
        .task(id: ask) {
            let same = stays == ask
            stays = nil
            if !same { await listing.look(path, find) }
        }
        .onChange(of: paused) { _, now in if !now { Task { await listing.goesOn() } } }
        .task(id: id) { await desk.watch() }.modifier(Online(on: $network))
    }

    private var ask: Ask { Ask(find: find, round: round, away: shelf.desk(id).view.folders?.first { $0.id == folder }?.away != nil) }

    private func row(_ i: ComputerItem) -> some View {
        let name = ComputerText.clean(i.name, ComputerText.file)
        return RowInto(title: name, detail: i.files.map(ComputerPageWords.files) ?? ComputerPageWords.size(i.bytes)) {
            if i.files != nil { open(.folder(id, folder, steps + [ComputerStep(name: name, path: i.path)])) } else { stays = ask; open(.file(id, folder, i)) }
        }
    }
}
