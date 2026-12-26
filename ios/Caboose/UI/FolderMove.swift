import SwiftUI

/// What is being moved, and the words for the sheet and the line afterwards.
struct FolderMoveTarget: Identifiable {
    let id = UUID()
    let mails: [Int]
    let entries: [Int]
    let title: String
    let note: String
    let suggested: String

    var subtitle: String { mails.count > 1 ? "Moving \(FolderWords.mails(mails.count))" : "Moving: \(title)" }
    func movedLine(_ toName: String, isHealth: Bool) -> String {
        (mails.count > 1 ? "Moved \(FolderWords.mails(mails.count)) to \(toName)" : "Moved to \(toName)")
            + (isHealth ? ". It will be locked with Your health." : "")
    }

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
    @State private var headerHigh: CGFloat = 76
    @State private var bodyHigh: CGFloat = 320
    @FocusState private var nameFocused: Bool

    private struct Row: Identifiable { let folder: Folder, line: String, needs: Bool, latest: Date; var id: UUID { folder.id } }
    private var usable: [Row] {
        app.store.shelf.filter { f in
            f.id != from.id && app.store.shopPage(for: f.id) == nil && !f.isPeople && !app.lock.isLocked(f)
        }.map { f in
            let state = FolderState(f.mails, f.entries, zone: .current)
            return Row(folder: f, line: FolderWords.standsShort(f, state), needs: state.next != nil, latest: f.mails.map(\.at).max() ?? .distantPast)
        }
    }
    private var open: [Row] {
        usable.filter { $0.folder.state == .kept }.sorted { ($0.needs ? 1 : 0, $0.latest) > ($1.needs ? 1 : 0, $1.latest) }
    }
    private var closed: [Row] { usable.filter { $0.folder.state == .closed }.sorted { $0.latest > $1.latest } }

    private var nameProblem: String? {
        guard naming, !FolderName.normalized(name).isEmpty else { return nil }
        let others = app.store.shelf.filter { $0.state == .kept || $0.state == .closed }.map(\.shown)
        return FolderName.problem(name, others: others)
    }
    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 10) {
                Capsule().fill(Ink.edge).frame(width: 36, height: 5).padding(.top, 10).accessibilityHidden(true)
                HStack(alignment: .center, spacing: 8) {
                    Text(naming ? "New folder" : "Move to").voice(.title).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    Button("Close", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly).font(.system(size: 20, weight: .bold)).foregroundStyle(Ink.text).target()
                }
                .padding(.horizontal, 20).padding(.bottom, 8)
            }
            .background(Ink.ground)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { headerHigh = $0 }
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text(target.subtitle).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if naming {
                        let p = nameProblem
                        let canCreate = !FolderName.normalized(name).isEmpty && p == nil
                        Stencil("Folder name").accessibilityAddTraits(.isHeader)
                        TextField("Folder name", text: Binding { name } set: { name = FolderName.typed($0) })
                            .voice(.body).padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 48)
                            .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(nameFocused ? Ink.text : Ink.edge, lineWidth: 2) }
                            .focused($nameFocused).submitLabel(.done).onSubmit { nameFocused = false }
                            .accessibilityLabel("Folder name")
                        if let count = FolderName.counter(name) { Text(count).voice(.small, Ink.soft) }
                        if let p {
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Ink.redText).accessibilityHidden(true)
                                Text(p).voice(.small, Ink.redText).fixedSize(horizontal: false, vertical: true)
                            }
                            .accessibilityElement(children: .combine)
                        }
                        Button("Create folder") { let n = FolderName.normalized(name); if canCreate { dismiss(); onNew(n) } }
                            .buttonStyle(MainButton()).disabled(!canCreate)
                        Button("Pick another folder") { nameFocused = false; naming = false }.buttonStyle(OutlineButton())
                    } else {
                        VStack(spacing: 0) {
                            rowButton(title: "A new folder", detail: "Named from what you move", chevron: true) {
                                name = target.suggested; naming = true
                                DispatchQueue.main.async {
                                    nameFocused = true
                                    UIApplication.shared.sendAction(#selector(UIResponder.selectAll(_:)), to: nil, from: nil, for: nil)
                                }
                            }
                            ForEach(open) { r in
                                Rule()
                                rowButton(title: r.folder.shown, detail: r.folder.isHealth ? r.line + " It will be locked with Your health." : r.line) { dismiss(); onMove(r.folder) }
                            }
                            if !closed.isEmpty {
                                Rule()
                                rowButton(title: "Closed folders", detail: "\(closed.count) closed", chevron: true) { closedOpen.toggle() }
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
                .padding(.horizontal, 20).padding(.bottom, 16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { bodyHigh = $0 }
            }
            .clipped()
            .scrollDismissesKeyboard(.interactively)
            .scrollBounceBehavior(.basedOnSize).scrollIndicators(.visible)
        }
        .grounded()
        .presentationDetents(type.isAccessibilitySize ? [.large] : naming ? [.medium, .large] : [.height(min(max(headerHigh + bodyHigh + 16, 260), 680)), .large]).presentationBackground(Ink.ground).presentationDragIndicator(.hidden)
    }

    private func rowButton(title: String, detail: String, chevron: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if !detail.isEmpty { Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                if chevron { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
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
                if on { Image(systemName: "checkmark").font(.system(size: 14, weight: .bold)).foregroundStyle(Ink.ground) }
            }
            .frame(width: 24, height: 24).frame(width: 48, height: 48).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(on ? "picked" : "not picked")
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// The bar at the foot of a folder while some rows are picked.
struct FolderPickBar: View {
    let count: Int
    let onMove: () -> Void
    let onOut: () -> Void
    let onCancel: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: type.isAccessibilitySize ? 6 : 8) {
            HStack(alignment: .center) {
                Text("\(count) picked").voice(.strong).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, alignment: .leading)
                if count > 0 { Button("Cancel", action: onCancel).buttonStyle(WordButton(color: Ink.text)) }
            }
            if count == 0 { Text("Tap rows to pick.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            let secondaryLabel = count == 0 ? "Cancel" : "Not these"
            let secondaryAction = count == 0 ? onCancel : onOut
            if type.isAccessibilitySize {
                Button("Move", action: onMove).buttonStyle(MainButton()).disabled(count == 0)
                Button(secondaryLabel, action: secondaryAction).buttonStyle(OutlineButton())
            } else {
                Pair {
                    Button(secondaryLabel, action: secondaryAction).buttonStyle(OutlineButton())
                    Button("Move", action: onMove).buttonStyle(MainButton()).disabled(count == 0)
                }
            }
        }
        .padding(.horizontal, 16).padding(.vertical, type.isAccessibilitySize ? 6 : 10).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.ground).overlay(alignment: .top) { Rule(heavy: true) }
    }
}

/// The sheet that puts two folders together. First the folder to join with, then the name that wins and can be changed.
struct FolderJoinSheet: View {
    let from: Folder
    let onJoin: (Folder, String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var other: Folder?
    @State private var name = ""
    @State private var headerHigh: CGFloat = 76
    @State private var bodyHigh: CGFloat = 320
    @FocusState private var nameFocused: Bool

    private struct Row: Identifiable { let folder: Folder, line: String, needs: Bool, latest: Date; var id: UUID { folder.id } }
    private var usable: [Row] {
        let rows = app.store.shelf.filter { f in
            f.id != from.id && app.store.shopPage(for: f.id) == nil && !f.apart && !app.lock.isLocked(f)
        }.map { f in
            let state = FolderState(f.mails, f.entries, zone: .current)
            return Row(folder: f, line: FolderWords.standsShort(f, state), needs: state.next != nil, latest: f.mails.map(\.at).max() ?? .distantPast)
        }
        let open = rows.filter { $0.folder.state == .kept }.sorted { ($0.needs ? 1 : 0, $0.latest) > ($1.needs ? 1 : 0, $1.latest) }
        let closed = rows.filter { $0.folder.state == .closed }.sorted { $0.latest > $1.latest }
        return open + closed
    }
    private func problem(_ o: Folder) -> String? {
        let others = app.store.shelf.filter { $0.id != from.id && $0.id != o.id }.map(\.shown)
        return FolderName.normalized(name).isEmpty ? nil : FolderName.problem(name, others: others)
    }

    var body: some View {
        ScrollViewReader { proxy in
            VStack(spacing: 0) {
                VStack(spacing: 10) {
                    Capsule().fill(Ink.edge).frame(width: 36, height: 5).padding(.top, 10).accessibilityHidden(true)
                    HStack(alignment: .center, spacing: 8) {
                        Text(other == nil ? "Put together with" : "Put together").voice(.title).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        Button("Close", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly).font(.system(size: 20, weight: .bold)).foregroundStyle(Ink.text).target()
                    }
                    .padding(.horizontal, 20).padding(.bottom, 8)
                }
                .background(Ink.ground)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { headerHigh = $0 }
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if let o = other {
                            confirm(o, proxy: proxy)
                        } else {
                            Text("Joining \(from.shown)").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            VStack(spacing: 0) {
                                ForEach(Array(usable.enumerated()), id: \.element.id) { i, r in
                                    if i > 0 { Rule() }
                                    pickRow(r)
                                }
                            }
                            .card(Ink.edge)
                        }
                    }
                    .padding(.horizontal, 20).padding(.bottom, 24).frame(maxWidth: .infinity, alignment: .leading)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { bodyHigh = $0 }
                }
                .clipped()
                .scrollDismissesKeyboard(.interactively).scrollBounceBehavior(.basedOnSize).scrollIndicators(.visible)
            }
        }
        .grounded()
        .presentationDetents(type.isAccessibilitySize ? [.large] : other != nil ? [.medium, .large] : [.height(min(max(headerHigh + bodyHigh + 16, 260), 680)), .large]).presentationBackground(Ink.ground).presentationDragIndicator(.hidden)
    }

    private func pickRow(_ r: Row) -> some View {
        Button {
            other = r.folder; name = FolderJoin.name(from, r.folder)
        } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(r.folder.shown).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(r.line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                if !type.isAccessibilitySize { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
            }
            .padding(.horizontal, type.isAccessibilitySize ? 12 : 16).padding(.vertical, 12).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private func confirm(_ o: Folder, proxy: ScrollViewProxy) -> some View {
        let p = problem(o)
        let canGo = !FolderName.normalized(name).isEmpty && p == nil
        Text("\(from.shown) and \(o.shown) become one folder.").voice(.body).fixedSize(horizontal: false, vertical: true)
        Stencil("Name").accessibilityAddTraits(.isHeader)
        TextField("Name", text: Binding { name } set: { name = FolderName.typed($0) })
            .voice(.body).padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 48)
            .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(nameFocused ? Ink.text : Ink.edge, lineWidth: 2) }
            .focused($nameFocused).submitLabel(.done).onSubmit { nameFocused = false }
            .accessibilityLabel("Name")
        if let count = FolderName.counter(name) { Text(count).voice(.small, Ink.soft) }
        if let p {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Ink.redText).accessibilityHidden(true)
                Text(p).voice(.small, Ink.redText).fixedSize(horizontal: false, vertical: true)
            }
            .id("join-error")
            .accessibilityElement(children: .combine)
            .onAppear {
                AccessibilityNotification.Announcement(p).post()
                proxy.scrollTo("join-error", anchor: .bottom)
            }
        }
        Button("Put together") { let n = FolderName.normalized(name); if canGo { dismiss(); onJoin(o, n) } }
            .buttonStyle(MainButton()).disabled(!canGo)
        Button("Pick another folder") { nameFocused = false; self.other = nil }.buttonStyle(OutlineButton())
        Text("Steps, dates, expenses and reminders of both stay. A mail in both is kept once.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            .onChange(of: p) { _, now in if now != nil { withAnimation { proxy.scrollTo("join-error", anchor: .bottom) } } }
    }
}
