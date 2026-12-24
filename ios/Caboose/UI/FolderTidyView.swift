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

/// The Tidy up page: one list, each row set to its change or to keep, with reasons and one Undo after Make changes.
struct FolderTidyView: View {
    let focusId: UUID
    var all = false
    let onClose: () -> Void
    var onMade: ((TidyReceipt) -> Void)? = nil
    let onOpenFolder: (UUID) -> Void
    let onOpenMail: (UUID, Int) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var loading = true
    @State private var proposals: [TidyProposal] = []
    @State private var ticks = Set<String>()
    @State private var done: TidyReceipt?
    @State private var noModel = false
    @State private var fault = ""
    @State private var seen = 0
    @State private var of = 0
    @State private var reload = 0

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                let backLabel = all ? "Done" : "Back to folder"
                if !fault.isEmpty {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(fault).voice(.body).fixedSize(horizontal: false, vertical: true)
                        if type.isAccessibilitySize {
                            VStack(spacing: 12) {
                                Button("Try again") { reload += 1 }.buttonStyle(MainButton())
                                Button(backLabel, action: onClose).buttonStyle(OutlineButton())
                            }
                        } else {
                            Pair {
                                Button(backLabel, action: onClose).buttonStyle(OutlineButton())
                                Button("Try again") { reload += 1 }.buttonStyle(MainButton())
                            }
                        }
                        Spacer()
                    }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
                } else if noModel {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Your server lists no decision model. Moving by hand works.").voice(.body).fixedSize(horizontal: false, vertical: true)
                        Button(backLabel, action: onClose).buttonStyle(OutlineButton())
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
                        let finish = {
                            if let onMade { onMade(d) } else { onClose() }
                        }
                        if type.isAccessibilitySize {
                            VStack(spacing: 12) {
                                Button("Done", action: finish).buttonStyle(MainButton())
                                Button("Undo", action: undo).buttonStyle(OutlineButton()).accessibilityLabel("Undo the changes")
                            }
                        } else {
                            Pair {
                                Button("Undo", action: undo).buttonStyle(OutlineButton()).accessibilityLabel("Undo the changes")
                                Button("Done", action: finish).buttonStyle(MainButton())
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
                        Button("Done", action: onClose).buttonStyle(MainButton())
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
                                if r.made == 0 && r.skipped == 0 { onClose() } else { done = r }
                            }
                        }
                        let label = FolderTidy.makeLabel(changes: changes, keeps: keeps), spoken = FolderTidy.makeSpoken(changes: changes, keeps: keeps)
                        if type.isAccessibilitySize {
                            VStack(spacing: 6) {
                                Button(action: make) { Text(label).lineLimit(1).minimumScaleFactor(0.8) }.buttonStyle(MainButton()).accessibilityLabel(spoken)
                                Button("Not now", action: onClose).buttonStyle(OutlineButton())
                            }.padding(.horizontal, 16).padding(.vertical, 6)
                        } else {
                            Pair {
                                Button("Not now", action: onClose).buttonStyle(OutlineButton())
                                Button(action: make) { Text(label).lineLimit(1).minimumScaleFactor(0.8) }.buttonStyle(MainButton()).accessibilityLabel(spoken)
                            }.padding(.horizontal, 16).padding(.vertical, 10)
                        }
                    }.background(Ink.ground)
                }
            }
            .grounded().navigationTitle("Tidy up").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Back", systemImage: "chevron.left", action: onClose).labelStyle(.iconOnly).tint(Ink.text) } }
            .task(id: reload) {
                if all {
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
                let list = await w.tidy(focusId, progress: { d, t in
                    Task { @MainActor in seen = d; of = t }
                })
                if let why = FolderDesk.tidyFault(away: w.serverUnreachable(), unread: unread.value, list) {
                    fault = why; proposals = []; ticks = []
                } else if !tidyAvailable(app) { noModel = true; proposals = [] } else { proposals = list; ticks = Set(list.map(\.key)); if of <= 0 { of = 1 }; seen = of }
                loading = false
            }
            .onChange(of: app.folders.tidyAll, initial: true) { _, phase in
                guard all else { return }
                if !tidyAvailable(app) { noModel = true; loading = false; proposals = []; return }
                switch phase {
                case .idle: break
                case .reading(let d, let t): loading = true; done = nil; noModel = false; fault = ""; seen = d; of = t
                case .ready(let list): proposals = list; ticks = Set(list.map(\.key)); loading = false; noModel = false
                case .failed(let msg): fault = msg; loading = false; noModel = false; proposals = []
                }
            }
        }
    }

    private func row(_ p: TidyProposal) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Button {
                if p.mailId != 0 { onOpenMail(p.folderId, p.mailId) } else { onOpenFolder(p.folderId) }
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
