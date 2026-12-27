import SwiftUI

/// Whether Tidy up is shown: nothing is hidden before the model list is known, and hidden when no decision model is listed.
@MainActor func tidyAvailable(_ app: AppModel) -> Bool {
    guard let list = app.list else { return true }
    return list.decider != nil
}

/// The two answers of a row: keep it as it is on the left, the proposed change on the right, chosen until the person says otherwise.
private struct TidyChoice: View {
    let p: TidyProposal
    let change: Bool
    let set: (Bool) -> Void
    var body: some View {
        Wrap(gap: 8) {
            Chip(text: FolderTidy.keepWord(p.verb), on: !change, tall: true) { set(false) }
                .accessibilityIdentifier("tidy-keep-\(p.key)")
            Chip(text: p.verb.word, on: change, tall: true) { set(true) }
                .accessibilityIdentifier("tidy-change-\(p.key)")
        }
    }
}

private func whereTo(_ p: TidyProposal) -> String {
    switch p.verb {
    case .move: "To \(p.toName)"
    case .takeOut: "Out of all folders"
    case .putTogether, .split, .close: p.toName
    }
}

/// The suggestions of a Tidy page and the answers given so far. iOS builds what a cover over a sheet shows anew when the app is sent away,
/// so the card that opens the cover holds this, and nothing is lost.
@Observable final class TidyList {
    var loading = true
    var proposals: [TidyProposal] = []
    var ticks = Set<String>()
    var done: TidyReceipt?
    var noModel = false
    var fault = ""
    var seen = 0
    var of = 0
    var reload = 0
    /// The `reload` that was read.
    var read: Int?
}

/// The Tidy up page: one list, each row set to its change or to keep, with reasons and one Undo after Make changes.
/// A page on the way back, so a look at a mail or a folder lies over it and leads back to the answers given so far.
struct FolderTidyView: View {
    /// The folder it reads, nil for all open ones.
    let focus: UUID?
    /// Closes it where it is no page of the way back: over the sheet of a question.
    var close: (() -> Void)? = nil
    /// Sends a looked-at mail or folder to the cover's own way back.
    var look: ((Router.Page) -> Void)? = nil
    private var all: Bool { focus == nil }
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    /// What the list knows. A cover keeps it outside, see `TidyList`.
    var held: TidyList? = nil
    @State private var own = TidyList()
    private var list: TidyList { held ?? own }
    private var loading: Bool { get { list.loading } nonmutating set { list.loading = newValue } }
    private var proposals: [TidyProposal] { get { list.proposals } nonmutating set { list.proposals = newValue } }
    private var ticks: Set<String> { get { list.ticks } nonmutating set { list.ticks = newValue } }
    private var done: TidyReceipt? { get { list.done } nonmutating set { list.done = newValue } }
    private var noModel: Bool { get { list.noModel } nonmutating set { list.noModel = newValue } }
    private var fault: String { get { list.fault } nonmutating set { list.fault = newValue } }
    private var seen: Int { get { list.seen } nonmutating set { list.seen = newValue } }
    private var of: Int { get { list.of } nonmutating set { list.of = newValue } }
    private var reload: Int { get { list.reload } nonmutating set { list.reload = newValue } }
    private var read: Int? { get { list.read } nonmutating set { list.read = newValue } }

    var body: some View {
        VStack(spacing: 0) {
            let backLabel = all ? "Done" : "Back to folder"
            if !fault.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    Text(fault).voice(.body).fixedSize(horizontal: false, vertical: true)
                    if type.isAccessibilitySize {
                        VStack(spacing: 12) {
                            Button("Try again") { reload += 1 }.buttonStyle(MainButton())
                            Button(backLabel, action: leave).buttonStyle(OutlineButton())
                        }
                    } else {
                        Pair {
                            Button(backLabel, action: leave).buttonStyle(OutlineButton())
                            Button("Try again") { reload += 1 }.buttonStyle(MainButton())
                        }
                    }
                    Spacer()
                }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
            } else if noModel {
                VStack(alignment: .leading, spacing: 12) {
                    Text("Your server lists no decision model. Moving by hand works.").voice(.body).fixedSize(horizontal: false, vertical: true)
                    Button(backLabel, action: leave).buttonStyle(OutlineButton())
                    Spacer()
                }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
            } else if let d = done {
                VStack(alignment: .leading, spacing: 12) {
                    Text(FolderTidy.doneLine(made: d.made, skipped: d.skipped)).voice(.body).fixedSize(horizontal: false, vertical: true)
                    if !d.summary.isEmpty { Text(d.summary).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    let undo = {
                        app.folders.work.undoMake(d)
                        done = nil
                        reload += 1
                    }
                    if type.isAccessibilitySize {
                        VStack(spacing: 12) {
                            Button("Done") { finish(d) }.buttonStyle(MainButton())
                            Button("Undo", action: undo).buttonStyle(OutlineButton()).accessibilityLabel("Undo the changes")
                        }
                    } else {
                        Pair {
                            Button("Undo", action: undo).buttonStyle(OutlineButton()).accessibilityLabel("Undo the changes")
                            Button("Done") { finish(d) }.buttonStyle(MainButton())
                        }
                    }
                    Spacer()
                }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
            } else if loading {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Reading \(seen) of \(of) folders").voice(.body)
                    GeometryReader { g in
                        let f = of > 0 ? max(0.04, min(1, Double(seen) / Double(of))) : 0.04
                        ZStack(alignment: .leading) { Ink.line; Ink.amber.frame(width: g.size.width * f) }.frame(height: 6).clipShape(.rect(cornerRadius: 3))
                    }.frame(height: 6)
                    Spacer()
                }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
            } else if proposals.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    Text(all ? "Your folders look right. Nothing to change." : "This folder looks right. Nothing to change.").voice(.body)
                    Button("Done", action: leave).buttonStyle(MainButton())
                    Spacer()
                }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
            } else {
                let lead = "\(proposals.count) \(proposals.count == 1 ? "suggestion" : "suggestions"). Nothing changes until you say so."
                ScrollView {
                    VStack(alignment: .leading, spacing: type.isAccessibilitySize ? 10 : 14) {
                        Text(lead).voice(type.isAccessibilitySize ? .small : .strong, type.isAccessibilitySize ? Ink.soft : Ink.text).fixedSize(horizontal: false, vertical: true)
                        let groups = proposals.grouped { $0.folderId }
                        ForEach(groups, id: \.key) { g in
                            VStack(alignment: .leading, spacing: 8) {
                                Stencil(g.all.first?.folderName ?? "").accessibilityAddTraits(.isHeader)
                                VStack(spacing: 0) {
                                    ForEach(Array(g.all.enumerated()), id: \.element.id) { i, p in
                                        if i > 0 { Rule() }
                                        row(p)
                                    }
                                }.card()
                            }
                        }
                    }.padding(.horizontal, 16).padding(.vertical, type.isAccessibilitySize ? 10 : 16).frame(maxWidth: .infinity, alignment: .leading)
                }
                VStack(spacing: 0) {
                    Rule(heavy: true)
                    let changes = proposals.count { ticks.contains($0.key) }, keeps = proposals.count - changes
                    let make = {
                        let chosen = ticks
                        Task {
                            let w = app.folders.work
                            let r = await w.tidyMake(proposals, ticked: chosen)
                            if all { app.folders.clearTidyAllIfReady() }
                            // Only keeps: nothing changed that Undo could take back, so the page closes.
                            if r.made == 0 && r.skipped == 0 { leave() } else { done = r }
                        }
                    }
                    let label = FolderTidy.makeLabel(changes: changes, keeps: keeps), spoken = FolderTidy.makeSpoken(changes: changes, keeps: keeps)
                    if type.isAccessibilitySize {
                        VStack(spacing: 6) {
                            Button(action: make) { Text(label).lineLimit(1).minimumScaleFactor(0.8) }.buttonStyle(MainButton()).accessibilityLabel(spoken)
                            Button("Not now", action: leave).buttonStyle(OutlineButton())
                        }.padding(.horizontal, 16).padding(.vertical, 6)
                    } else {
                        Pair {
                            Button("Not now", action: leave).buttonStyle(OutlineButton())
                            Button(action: make) { Text(label).lineLimit(1).minimumScaleFactor(0.8) }.buttonStyle(MainButton()).accessibilityLabel(spoken)
                        }.padding(.horizontal, 16).padding(.vertical, 10)
                    }
                }.background(Ink.ground)
            }
        }
        .grounded().navigationTitle("Tidy up").toolbarTitleDisplayMode(.inline)
        .toolbar { if close != nil { ToolbarItem(placement: .topBarLeading) { Button("Back", systemImage: "chevron.left", action: leave).labelStyle(.iconOnly).tint(Ink.text) } } }
        .task(id: reload) {
            // Back from a look at a mail or a folder, the list and its answers are still there.
            if read == reload { return }
            guard let focus else {
                read = reload
                if !tidyAvailable(app) { noModel = true; loading = false; proposals = []; return }
                noModel = false; fault = ""
                if reload == 0 {
                    switch app.folders.tidyAll {
                    case .ready(let list): proposals = list; ticks = Set(list.map(\.key)); loading = false
                    case .reading(let d, let t): loading = true; seen = d; of = t
                    case .idle, .failed:
                        loading = true; done = nil; app.folders.startTidyAll()
                    }
                } else {
                    loading = true; done = nil; proposals = []; app.folders.startTidyAll()
                }
                return
            }
            loading = true; done = nil; noModel = false; fault = ""; proposals = []; ticks = []; seen = 0; of = 1
            let unread = FolderDesk.Down(), w = app.folders.work(unread)
            let found = await w.tidy(focus, progress: { d, t in
                Task { @MainActor in seen = d; of = t }
            })
            if let why = FolderDesk.tidyFault(away: w.serverUnreachable(), unread: unread.value, found) {
                fault = why; proposals = []; ticks = []
            } else if !tidyAvailable(app) { noModel = true; proposals = [] } else { proposals = found; ticks = Set(found.map(\.key)); if of <= 0 { of = 1 }; seen = of }
            loading = false; if !Task.isCancelled { read = reload }
        }
        .onChange(of: app.folders.tidyAll, initial: true) { _, phase in
            guard all else { return }
            if !tidyAvailable(app) { noModel = true; loading = false; proposals = []; return }
            switch phase {
            case .idle: break
            case .reading(let d, let t): loading = true; done = nil; noModel = false; fault = ""; seen = d; of = t
            case .ready(let list): if proposals != list { proposals = list; ticks = Set(list.map(\.key)) }; loading = false; noModel = false
            case .failed(let msg): fault = msg; loading = false; noModel = false; proposals = []
            }
        }
    }

    private func leave() { if let close { close() } else { dismiss() } }
    /// The list of folders under it says what was made, with Undo.
    private func finish(_ d: TidyReceipt) {
        let under = router.path.dropLast().last
        if all, close == nil, under == nil || under == .folders { app.folders.tidied = d }
        leave()
    }

    private func row(_ p: TidyProposal) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Button {
                let page: Router.Page = p.mailId != 0 ? .mail(FolderPlace(folder: p.folderId, mail: p.mailId)) : .folder(p.folderId)
                if let look { look(page) } else {
                    close?()
                    router.path.append(page)
                }
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(p.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if !p.meta.isEmpty, p.verb != .close, p.verb != .split { Text(p.meta).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    let to = whereTo(p)
                    if !to.isEmpty { Text(to).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    Text(p.reason).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).padding(.vertical, 6).contentShape(.rect)
            }.buttonStyle(.plain)
            TidyChoice(p: p, change: ticks.contains(p.key)) { on in if on { ticks.insert(p.key) } else { ticks.remove(p.key) } }
        }
        .padding(.horizontal, 14).padding(.top, 4).padding(.bottom, 10)
        .accessibilityElement(children: .contain)
    }
}
