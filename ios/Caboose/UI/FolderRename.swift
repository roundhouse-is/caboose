import SwiftData
import SwiftUI

/// The sheet that gives a folder a name of the person's own, see docs/design/folder-rename.md.
struct FolderRenameSheet: View {
    let folder: Folder
    /// What the undo bar says, and what `given` was before.
    let onDone: (String, String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @Query(sort: \Folder.created, order: .reverse) private var all: [Folder]
    @State private var name: String
    @FocusState private var focused: Bool
    /// 8 s, longer for who listens to the screen, as the other undo bars.
    static var undoSeconds: Double { max(8, Removal<Folder>.seconds) }

    init(folder: Folder, onDone: @escaping (String, String) -> Void) {
        self.folder = folder; self.onDone = onDone
        _name = State(initialValue: folder.shown)
    }
    private var others: [String] { all.filter { $0.id != folder.id && ($0.state == .kept || $0.state == .closed) }.map(\.shown) }
    private var same: Bool { FolderName.sameAsNow(name, folder) }
    private var problem: String? { same ? nil : FolderName.problem(name, others: others) }
    private var canSave: Bool { FolderName.canSave(name, folder, others: others) }
    private var counter: String? { FolderName.counter(name) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("Rename folder").voice(.title).accessibilityAddTraits(.isHeader)
                Text("Folder name").voice(.small, Ink.soft)
                TextField("Folder name", text: $name, prompt: Text("Folder name").foregroundStyle(Ink.faint), axis: .vertical).voice(.body)
                    .lineLimit(1...8).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48, alignment: .leading)
                    .background(Ink.surface, in: .rect(cornerRadius: 10, style: .circular))
                    .overlay { RoundedRectangle(cornerRadius: 10, style: .circular).strokeBorder(focused ? Ink.text : Ink.edge, lineWidth: 2) }
                    .focused($focused).submitLabel(.done).onSubmit { if canSave { save(name) } else { focused = false } }
                    .textInputAutocapitalization(.sentences).accessibilityLabel("Folder name")
                    .onChange(of: name) { _, new in let clean = FolderName.typed(new); if clean != new { name = clean } }
                if let problem {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Ink.redText).accessibilityHidden(true)
                        Text(problem).voice(.small, Ink.redText)
                    }
                    .accessibilityElement(children: .combine)
                    .onAppear { AccessibilityNotification.Announcement(problem).post() }
                    .onChange(of: problem) { _, now in AccessibilityNotification.Announcement(now).post() }
                }
                if let counter { Text(counter).voice(.small, Ink.soft) }
                Group {
                    if type.isAccessibilitySize {
                        VStack(spacing: 8) {
                            Button("Save") { save(name) }.buttonStyle(MainButton()).disabled(!canSave)
                            Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                        }
                    } else {
                        Pair {
                            Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                            Button("Save") { save(name) }.buttonStyle(MainButton()).disabled(!canSave)
                        }
                    }
                }
                .padding(.top, 4)
                if !folder.given.isBlank {
                    Button("Use Caboose's name: \(folder.name)") { save(nil) }
                        .buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48)
                        .accessibilityLabel("Use Caboose's name: \(folder.name)")
                }
            }
            .padding(.horizontal, 20).padding(.top, 20).padding(.bottom, 16).frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(.rect).onTapGesture { focused = false }
        }
        .scrollDismissesKeyboard(.interactively).grounded()
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Ink.ground)
        .onAppear {
            focused = true
            DispatchQueue.main.async { UIApplication.shared.sendAction(#selector(UIResponder.selectAll(_:)), to: nil, from: nil, for: nil) }
        }
        .onChange(of: focused) { _, on in
            if on { DispatchQueue.main.async { UIApplication.shared.sendAction(#selector(UIResponder.selectAll(_:)), to: nil, from: nil, for: nil) } }
        }
    }
    private func save(_ value: String?) {
        let old = app.folders.rename(folder, value)
        let back = value == nil || FolderName.givenFor(value ?? "", folder).isEmpty
        let said = back ? "Back to Caboose's name: \(folder.name)." : "Renamed to \(FolderName.normalized(value ?? ""))."
        onDone(said, old)
        dismiss()
    }
}
