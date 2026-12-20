import SwiftUI

/// What is being moved, and the words for the sheet and the line afterwards.
struct FolderMoveTarget: Identifiable {
    let id = UUID()
    let mails: [Int]
    let entries: [Int]
    let title: String
    let note: String
    let suggested: String

    @MainActor static func of(mails: [FolderMail] = [], entries: [FolderEntry] = [], title: String = "") -> FolderMoveTarget {
        let first = mails.filter { !$0.isPaper }.max { $0.at < $1.at } ?? mails.max { $0.at < $1.at }
        let e = entries.max { $0.at < $1.at }
        let name: String
        if !title.isEmpty { name = title } else if let first {
            let short = Conversations.subject(first.subject)
            name = short.isEmpty ? (first.subject.isEmpty ? "Mail" : first.subject) : short
        } else if let e { name = e.words.isEmpty ? FolderWords.label(e) : e.words } else { name = "Mail" }
        let note: String
        if let first, mails.count == 1 { note = "\(FolderWords.from(first)), \(FolderWords.day(first.at))" }
        else if let first { note = "\(FolderWords.mails(mails.count)), \(FolderWords.day(first.at))" }
        else if let e { note = String(FolderWords.said(e).prefix(80)) }
        else { note = "" }
        return FolderMoveTarget(mails: mails.map(\.id), entries: entries.map(\.id), title: name, note: note, suggested: FolderName.of(mails, entries))
    }
}

/// The one sheet for a move: open folders in the order of the Folders page, then the closed ones folded. The folder that the item is in is left
/// out, and so are Your shopping and its order pages. Your health is there only while it is unlocked.
struct FolderMoveSheet: View {
    let from: Folder
    let target: FolderMoveTarget
    let onMove: (Folder) -> Void
    let onNew: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var closedOpen = false
    @State private var naming = false
    @State private var name = ""

    private struct Row: Identifiable { let folder: Folder, line: String, needs: Bool, latest: Date; var id: UUID { folder.id } }
    private var usable: [Row] {
        app.store.shelf.filter { f in
            f.id != from.id && app.store.shopPage(for: f.id) == nil && !app.lock.isLocked(f)
        }.map { f in
            let state = FolderState(f.mails, f.entries, zone: .current)
            return Row(folder: f, line: FolderWords.standsShort(f, state), needs: state.next != nil, latest: f.mails.map(\.at).max() ?? .distantPast)
        }
    }
    private var open: [Row] {
        usable.filter { $0.folder.state == .kept }.sorted { ($0.needs ? 1 : 0, $0.latest) > ($1.needs ? 1 : 0, $1.latest) }
    }
    private var closed: [Row] { usable.filter { $0.folder.state == .closed }.sorted { $0.latest > $1.latest } }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top, spacing: 8) {
                    Text("Move to").voice(.title).dynamicTypeSize(...DynamicTypeSize.accessibility2).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, alignment: .leading)
                    Button("Close", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly).font(.system(size: 20, weight: .bold)).foregroundStyle(Ink.text).target()
                }
                Text(target.title).voice(.small, Ink.soft).dynamicTypeSize(...DynamicTypeSize.accessibility2).fixedSize(horizontal: false, vertical: true)
                if naming {
                    Stencil("Name").accessibilityAddTraits(.isHeader)
                    TextField("Name", text: Binding { name } set: { name = FolderName.typed($0) }, axis: .vertical)
                        .voice(.body).lineLimit(1...3).padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 48)
                        .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
                        .accessibilityLabel("Name")
                    if let count = FolderName.counter(name) { Text(count).voice(.small, Ink.soft) }
                    Button("Create folder") { let n = FolderName.normalized(name); if !n.isEmpty { dismiss(); onNew(n) } }
                        .buttonStyle(MainButton()).disabled(FolderName.normalized(name).isEmpty)
                    Button("Back to folders") { naming = false }.buttonStyle(OutlineButton())
                } else {
                    VStack(spacing: 0) {
                        rowButton(title: "A new folder", detail: "Named from what you move") { name = target.suggested; naming = true }
                        ForEach(open) { r in
                            Rule()
                            rowButton(title: r.folder.shown, detail: r.folder.isHealth ? r.line + " It will be locked with Your health." : r.line) { dismiss(); onMove(r.folder) }
                        }
                        if !closed.isEmpty {
                            Rule()
                            rowButton(title: "Closed folders", detail: "\(closed.count) closed") { closedOpen.toggle() }
                            if closedOpen {
                                ForEach(closed) { r in
                                    Rule()
                                    rowButton(title: r.folder.shown, detail: r.line) { dismiss(); onMove(r.folder) }
                                }
                            }
                        }
                    }
                    .card(Ink.edge)
                }
            }
            .padding(.horizontal, 20).padding(.top, 24).padding(.bottom, 16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize).scrollIndicators(.visible).grounded()
        .presentationDetents([.large]).presentationBackground(Ink.ground).presentationDragIndicator(.visible)
    }

    private func rowButton(title: String, detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).voice(.strong).dynamicTypeSize(...DynamicTypeSize.accessibility2).fixedSize(horizontal: false, vertical: true)
                    if !detail.isEmpty { Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
            }
            .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

/// A tick at the left of a row in pick mode.
struct PickTick: View {
    let on: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            ZStack {
                RoundedRectangle(cornerRadius: 5).fill(on ? Ink.text : Ink.ground).overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(on ? Ink.text : Ink.edge, lineWidth: 2) }
                if on { Image(systemName: "checkmark").font(.caption.bold()).foregroundStyle(Ink.ground) }
            }
            .frame(width: 22, height: 22).frame(width: 48, height: 48).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(on ? "picked" : "not picked")
        .accessibilityAddTraits(.isSelected)
    }
}

/// The bar at the foot of a folder while some rows are picked.
struct FolderPickBar: View {
    let count: Int
    let onMove: () -> Void
    let onOut: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("\(count) picked").voice(.strong).accessibilityAddTraits(.isHeader)
            if count == 0 { Text("Tap rows to pick.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if type.isAccessibilitySize {
                Button("Move", action: onMove).buttonStyle(MainButton()).disabled(count == 0)
                Button("Not these", action: onOut).buttonStyle(OutlineButton())
            } else {
                Pair {
                    Button("Move", action: onMove).buttonStyle(MainButton()).disabled(count == 0)
                    Button("Not these", action: onOut).buttonStyle(OutlineButton())
                }
            }
        }
        .padding(.horizontal, 20).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.ground).overlay(alignment: .top) { Rule(heavy: true) }
    }
}
