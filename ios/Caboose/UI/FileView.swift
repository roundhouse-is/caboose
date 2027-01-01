import SwiftUI

/// An attached file: its name and how much of it was read.
struct FileChip: View {
    let name: String, line: String
    var busy = false
    /// In a row that scrolls, where the words would otherwise be measured on one line and then cut.
    var width: CGFloat?
    /// Private, while the lock is shut: its name and a lock, also in large text, where that stands above the name.
    var locked = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let row = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 10))
        row {
            if locked { Image(systemName: "lock.fill").foregroundStyle(Ink.text).accessibilityHidden(true) }
            else if busy { ProgressView().accessibilityHidden(true) } else if !type.isAccessibilitySize { Image(systemName: "doc").foregroundStyle(Ink.soft).accessibilityHidden(true) }
            VStack(alignment: .leading, spacing: 1) {
                Text(name).voice(.smallStrong).lineLimit(locked ? nil : 2)
                if locked { Text(PrivacyWords.private).voice(.small, Ink.soft).accessibilityHidden(true) } else if !line.isEmpty { Text(line).voice(.small, Ink.soft) }
            }
            .multilineTextAlignment(.leading)
        }
        .padding(.horizontal, 12).padding(.vertical, 8).frame(width: width, alignment: .leading).frame(minHeight: 44).card().contentShape(.rect).accessibilityElement(children: .combine)
    }
}

/// The files of the next message, in one row however many they are, so that in large text the words still have room.
struct FileDraftsRow: View {
    let files: FileDrafts
    var showRedact = false
    @Environment(AppModel.self) private var app
    @State private var open: FileDrafts.Draft?
    @State private var reading: FileDrafts.Draft?
    @Environment(\.dynamicTypeSize) private var type
    /// Wide enough in large text that the whole line has room above the keyboard.
    private var width: CGFloat { type.isAccessibilitySize ? 290 : 250 }
    var body: some View {
        let mails = files.cards(app)
        if !mails.isEmpty {
            MailCards(cards: mails, open: { c in reading = files.all[c.at] }) { c in files.remove(mail: files.all[c.at]) }.padding(.horizontal, 8).padding(.vertical, 6)
                .sheetUnderLock(item: $reading) { d in MailTextSheet(name: d.name, text: d.text) }
        }
        if !files.own.isEmpty || files.reading != nil {
            VStack(alignment: .leading, spacing: 4) {
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 4) {
                        ForEach(files.own) { f in
                            VStack(alignment: .leading, spacing: 4) {
                                one("Remove \(f.name)") { files.remove(f) } chip: {
                                    let chip = FileChip(name: f.name, line: f.seen(app.caps.vision).text.status, width: width)
                                    if f.text.pasted { Button { open = f } label: { chip }.buttonStyle(.plain) } else { chip }
                                }
                                if showRedact {
                                    Button {
                                        files.setRedact(f.id, !f.redact)
                                    } label: {
                                        HStack(spacing: 6) {
                                            Image(systemName: f.redact ? "checkmark.shield.fill" : "shield")
                                                .imageScale(.small)
                                                .accessibilityHidden(true)
                                            Text(f.redact ? "Redact on" : "Redact off")
                                                .voice(.smallStrong, f.redact ? Ink.text : Ink.soft)
                                        }
                                        .padding(.horizontal, 12)
                                        .frame(minWidth: 44, minHeight: 44)
                                        .background(f.redact ? Ink.greenFill : Ink.surface, in: .rect(cornerRadius: 12))
                                        .overlay {
                                            RoundedRectangle(cornerRadius: 12)
                                                .strokeBorder(f.redact ? Ink.green : Ink.edge, lineWidth: 1.5)
                                        }
                                        .contentShape(.rect)
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel("Redact \(f.name)")
                                    .accessibilityValue(f.redact ? "On" : "Off")
                                    .accessibilityHint("Scans extracted words before sending")
                                    .accessibilityAddTraits(f.redact ? [.isToggle, .isSelected] : .isToggle)
                                }
                            }
                        }
                        if let r = files.reading { one("Stop reading") { files.stop() } chip: { FileChip(name: r, line: "", busy: true, width: width) } }
                    }
                    .padding(.horizontal, 8).padding(.vertical, 6)
                }
                .scrollIndicators(.hidden).scrollBounceBehavior(.basedOnSize, axes: .horizontal)
                .defaultScrollAnchor(.trailing, for: .sizeChanges)
                if showRedact && !files.own.isEmpty {
                    Text(TempPrivacyCopy.attachmentRedactOffNote)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 12)
                        .padding(.bottom, 4)
                }
            }
            .sheetUnderLock(item: $open) { d in PasteSheet(text: Paste.text(d.text)) { files.change(d, to: $0) } }
        }
    }
    private func one(_ label: String, _ away: @escaping () -> Void, @ViewBuilder chip: () -> some View) -> some View {
        HStack(spacing: 0) { chip(); Button(label, systemImage: "xmark", action: away).labelStyle(.iconOnly).foregroundStyle(Ink.text).target() }
    }
}

/// A pasted text, to read and to change before it is sent.
struct PasteSheet: View {
    @State var text: String
    let done: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            TextEditor(text: $text).voice(.body).scrollContentBackground(.hidden).padding(.horizontal, 12).grounded().accessibilityLabel("Pasted text")
                .navigationTitle("Pasted text").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", systemImage: "checkmark") { dismiss() }.tint(Ink.red) } }
        }
        // Also when it is pulled down.
        .onDisappear { done(text) }
    }
}

/// The files of a message in the thread. Each opens its words.
struct FileChips: View {
    let files: [Attached], chat: ChatModel
    @State private var open: Attached?
    var body: some View {
        // A mail stands with its files in one card, see `MailCards`. One whose words were deleted is a line like any file.
        let there = files.filter { f in !f.gone && !chat.removal.things.contains(.file(f)) }, mails = Self.cards(there), ids = Set(there.filter { ChatMail.isMail($0.status) || ChatMail.isWith($0.status) }.map(\.id))
        if !mails.isEmpty {
            let asks = mails.contains { chat.app.store.privates.asks(there[$0.at]) }
            Covered(covered: asks) { MailCards(cards: mails) { open = there[$0.at] } } shut: { MailCards(cards: mails, locked: true) { c in chat.app.unlocked(true) { open = there[c.at] } } }
        }
        ForEach(files.filter { !ids.contains($0.id) }) { f in
            let removed = chat.removal.things.contains(.file(f))
            if f.gone || removed { DeletedLine(what: "File", undo: removed ? { chat.removal.undo() } : nil) }
            else { Covered(covered: chat.app.store.privates.asks(f)) { chip(f) } shut: { chip(f, locked: true) } }
        }
        .sheetUnderLock(item: $open, covered: { chat.app.store.privates.asks($0) }, paper: true, when: health ? .hides : .closes) { FileSheet(file: $0, removal: chat.removal, marks: !health && !chat.temporary, temporary: chat.temporary, residue: chat.residue) }
    }
    private static func cards(_ l: [Attached]) -> [ChatMail.Card] {
        ChatMail.cards(l.map { ($0.name, $0.status, $0.whole) }).map { c in var c = c; c.files += ChatMail.named(l[c.at].text).filter { !c.files.contains($0) }; return c }
    }
    /// In a chat about Your health, which is locked as a whole.
    @Environment(\.underLock) private var health
    private func chip(_ f: Attached, locked: Bool = false) -> some View {
        Button { chat.app.unlocked(chat.app.store.privates.asks(f)) { open = f } } label: { FileChip(name: f.name, line: f.status, locked: locked) }
            .buttonStyle(.plain).accessibilityValue(locked ? PrivacyWords.lockedValue : "").accessibilityHint(locked ? PrivacyWords.lockedHint : "Shows what was read")
    }
}

/// What was read of a file, page by page. The file itself is not kept.
struct FileSheet: View {
    let file: Attached, removal: Removal<Filed>
    /// Offers to make it private.
    var marks = true
    var temporary = false
    var residue: TemporaryResidueState? = nil
    /// The way to its chat, when it is not open under it. It is called before this closes.
    var toChat: (() -> Void)?
    @State private var privacy = Privacy()
    @State private var ownResidue = TemporaryResidueState()
    @State private var pendingShare: IdentifiableShareText?
    private enum Line { case head(String), words(String), none }
    @State private var lines: [Line] = []
    @State private var text: FileText?
    @State private var adding: Filed?
    @State private var reading = false
    @State private var told = ""
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    private func load() {
        guard let t = file.text else { return }
        text = t
        lines = t.parts.enumerated().flatMap { i, p in (t.parts.count > 1 ? [.head("\(t.unit) \(i + 1)")] : []) + (p.isBlank ? [.none] : LongText.lines(ChatMail.shown(t, i), 2_000).map(Line.words)) }
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    Text(file.name).voice(.title).accessibilityAddTraits(.isHeader)
                    Text(app.store.privates.asks(file) ? PrivacyWords.line(file.status) : file.status).voice(.small, Ink.soft)
                    if let line = text?.by?.line { Text(line).voice(.small, Ink.soft) }
                    if !file.original.isEmpty {
                        if reading { HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Reading again").voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
                        else { Button("Read it again") { reading = true; told = ""; Task { told = await app.readAgain(file) ?? ""; load(); reading = false } }.buttonStyle(OutlineButton()) }
                        if !told.isEmpty { Text(told).voice(.small).accessibilityAddTraits(.updatesFrequently) }
                    }
                    ForEach(lines.indices, id: \.self) { i in
                        switch lines[i] {
                        case .head(let t): Stencil(t).padding(.top, 8).accessibilityAddTraits(.isHeader)
                        case .words(let t): Text(t).voice(.body).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
                        case .none: Text("No words on this page").voice(.small, Ink.soft)
                        }
                    }
                }
                .padding(16)
            }
            .grounded()
            .safeAreaInset(edge: .bottom, spacing: 0) {
                let mark = marks && app.store.privates.key(file) != nil
                if toChat != nil || mark {
                    VStack(alignment: .leading, spacing: 4) {
                        if mark {
                            let c = privacy.choice(app, on: app.store.privates.asks(file), close: { dismiss() }) { [app.store.privates.key(file)].compactMap(\.self) }
                            Button(c.label, action: c.act).buttonStyle(WordButton()).accessibilityHint(c.detail ?? "")
                        }
                        if let toChat { Button("Open chat") { toChat(); dismiss() }.buttonStyle(WordButton()) }
                    }
                    .padding(.horizontal, 16).frame(maxWidth: .infinity, alignment: .leading).background(Ink.ground).overlay(alignment: .top) { Rule() }
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                if text != nil { ToolbarItem { Button("Add to a folder", systemImage: "folder.badge.plus") { adding = .file(file) }.tint(Ink.text) } }
                ToolbarItem { Button("Delete", systemImage: "trash") { removal.start(.file(file)); dismiss() }.tint(Ink.text) }
                if let text {
                    ToolbarItem(placement: .primaryAction) {
                        if temporary {
                            Button("Share", systemImage: "square.and.arrow.up") {
                                residue?.record(.share, isTemporary: true)
                                ownResidue.request(.share, isTemporary: true) {
                                    pendingShare = IdentifiableShareText(text: text.parts.joined(separator: "\n\n"))
                                }
                            }
                            .tint(Ink.text)
                        } else {
                            ShareLink(item: text.parts.joined(separator: "\n\n"), subject: Text(file.name)).tint(Ink.text)
                        }
                    }
                }
            }
        }
        .sheetUnderLock(item: $pendingShare, when: .closes) { item in SystemShare(items: [item.text]).ignoresSafeArea() }
        .background { Color.clear.temporaryResidueAlert(ownResidue) }
        .addsToFolder($adding) { dismiss() }
        .asksForLock(privacy)
        .onAppear(perform: load)
    }
}
