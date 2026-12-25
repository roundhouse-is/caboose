import SwiftUI

/// What a held part of a text opens. It stays the same object, so that the texts under it are not drawn again.
@Observable final class PartPicker {
    /// `at` picks other words than the whole part, such as a held chip.
    struct Held: Identifiable { let id = UUID(); let parts: Parts, part: Int; var at: NSRange? = nil }
    var held: Held?
    /// The chip whose sheet is open.
    var chip: ChipHeld?
    let chips = ChipState()
    /// What the Not for me row of a chip just did, and the way back.
    var notForMe: (said: String, undo: () -> Void)?
    @ObservationIgnored fileprivate var ask: (String) -> Void = { _ in }
    @ObservationIgnored fileprivate var asked = ""
    /// Sends a web search about the words, when the chat has a working one.
    @ObservationIgnored fileprivate var search: ((String) -> Void)?
    @ObservationIgnored fileprivate var then: (() -> Void)?
}
/// What can be done with a part, and who does it.
struct PartUse: Equatable {
    let label: String, picker: PartPicker
    static func == (a: PartUse, b: PartUse) -> Bool { a.label == b.label && a.picker === b.picker }
}
private struct PartUseKey: EnvironmentKey { static let defaultValue: PartUse? = nil }
extension EnvironmentValues { var partUse: PartUse? { get { self[PartUseKey.self] } set { self[PartUseKey.self] = newValue } } }

extension View {
    /// Parts of the texts in here can be held, unless `label` is nil, and `ask` gets the words that were picked, once nothing covers them.
    /// A chip that is held opens its own sheet; `search` is there when the chat has a working web search. A copied chip is said over the
    /// bottom edge, which is just over the text box.
    func picksParts(_ label: String?, _ picker: PartPicker, search: ((String) -> Void)? = nil, _ ask: @escaping (String) -> Void) -> some View {
        environment(\.partUse, label.map { PartUse(label: $0, picker: picker) })
            .onAppear { picker.ask = ask }
            .onChange(of: search == nil, initial: true) { picker.search = search }
            .overlay(alignment: .bottom) { CopiedNote(state: picker.chips).dynamicTypeSize(...DynamicTypeSize.accessibility1) }
            .overlay(alignment: .bottom) { if let n = picker.notForMe { UndoBar(said: n.said, undo: { n.undo(); picker.notForMe = nil }, gone: { picker.notForMe = nil }) } }
            .task(id: picker.notForMe?.said) { if picker.notForMe != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { picker.notForMe = nil } }
            .background {
                @Bindable var picker = picker
                Color.clear.sheetUnderLock(item: $picker.held, onDismiss: { if !picker.asked.isEmpty { ask(picker.asked); picker.asked = "" } }) { PartSheet(held: $0, label: label ?? "") { picker.asked = $0 } }
            }
            .background {
                @Bindable var picker = picker
                Color.clear.sheetUnderLock(item: $picker.chip, onDismiss: { picker.chips.held = nil; let next = picker.then; picker.then = nil; next?() }) { held in
                    ChipSheet(held: held, ask: label, searches: picker.search != nil) { act in
                        switch act {
                        case .copy: picker.then = { picker.chips.copy(held.words) }
                        case .open(let u): picker.then = { UIApplication.shared.open(u) }
                        case .search: picker.then = { picker.search?(held.words) }
                        case .ask: picker.then = { ask(held.words) }
                        case .select: picker.then = { picker.held = .init(parts: held.parts, part: held.part, at: held.at) }
                        case .notForMe(let said, let undo): picker.then = { picker.notForMe = (said, undo) }
                        case .run(let f): picker.then = f
                        }
                    }
                }
            }
    }
    /// This is part `i` of a text, with `chips` in it. Words are picked with the fingers, which VoiceOver has no way for, so there it is an
    /// action for the whole part, and two for each chip.
    func part(_ i: Int, chips: [String] = [], of parts: @escaping () -> Parts) -> some View { modifier(Holds(i: i, chips: chips, parts: parts)) }
}

private struct Holds: ViewModifier {
    let i: Int, chips: [String], parts: () -> Parts
    @Environment(\.partUse) private var use
    @Environment(\.chipState) private var state
    @Environment(\.answerPlaces) private var places
    @State private var held = 0
    @State private var spots = ChipSpots()
    func body(content: Content) -> some View {
        if let use {
            content.environment(\.chipSpots, spots)
                .gesture(HoldRecognizer { at in
                    held += 1
                    if let w = spots.chip(at: at) {
                        use.picker.chips.held = w
                        use.picker.chip = ChipHeld(words: w, parts: parts(), part: i, found: Chips.detect(w), places: places)
                    } else { use.picker.held = .init(parts: parts(), part: i) }
                })
                .coordinateSpace(.named(spots.space))
                .sensoryFeedback(.impact, trigger: held)
                .accessibilityAction(named: use.label) { use.picker.ask(parts().part(i)) }
                .accessibilityActions {
                    ForEach(chips, id: \.self) { w in
                        Button(Chips.copy(w)) { use.picker.chips.copy(w) }
                        Button(Chips.more(w)) { use.picker.chips.held = w; use.picker.chip = ChipHeld(words: w, parts: parts(), part: i, found: Chips.detect(w), places: places) }
                    }
                }
        } else {
            content.textSelection(.enabled)
                .accessibilityActions { ForEach(chips, id: \.self) { w in Button(Chips.copy(w)) { state?.copy(w) } } }
        }
    }
}

/// The whole text with the held part picked. The handles of the system change it, also across paragraphs, and its menu copies.
struct PartSheet: View {
    let held: PartPicker.Held, label: String, ask: (String) -> Void
    @State private var picked = ""
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            Selectable(words: held.parts.words, at: held.at ?? held.parts.at[held.part], picked: $picked).grounded()
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    // Without a question to ask, the words are only to pick and copy.
                    if !label.isEmpty { Button(label) { ask(picked); dismiss() }.buttonStyle(MainButton()).disabled(picked.isBlank).padding(.horizontal, 16).padding(.vertical, 10).background(Ink.ground).overlay(alignment: .top) { Rule() } }
                }
                .navigationTitle("Pick the words").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
    }
}

/// SwiftUI selects a text as a whole or not at all.
private struct Selectable: UIViewRepresentable {
    let words: String, at: NSRange
    @Binding var picked: String
    @ScaledMetric(relativeTo: .body) private var size = 17

    func makeCoordinator() -> Coordinator { Coordinator(picked: $picked) }
    func makeUIView(context: Context) -> UITextView {
        let v = UITextView()
        v.isEditable = false; v.backgroundColor = .clear; v.tintColor = UIColor(Ink.red); v.alwaysBounceVertical = true
        v.textContainerInset = UIEdgeInsets(top: 16, left: 11, bottom: 16, right: 11)
        v.delegate = context.coordinator
        v.text = words
        // It takes a selection only once it is on the screen.
        Task {
            v.becomeFirstResponder()
            v.selectedRange = at
            v.scrollRangeToVisible(at)
        }
        return v
    }
    func updateUIView(_ v: UITextView, context: Context) { v.font = Face.words(size); v.textColor = UIColor(Ink.text) }

    final class Coordinator: NSObject, UITextViewDelegate {
        @Binding var picked: String
        init(picked: Binding<String>) { _picked = picked }
        func textViewDidChangeSelection(_ v: UITextView) { picked = (v.text as NSString).substring(with: v.selectedRange) }
    }
}

/// The part that a message is about, over the box and in the message.
struct PartQuote: View {
    let part: String, lines: Int
    var color = Ink.soft
    var body: some View {
        Text(part.split(whereSeparator: \.isWhitespace).joined(separator: " ")).voice(.small, color).lineLimit(lines).multilineTextAlignment(.leading)
            .padding(.leading, 12).overlay(alignment: .leading) { Rectangle().fill(Ink.red).frame(width: 3) }.accessibilityLabel("About this part: \(part)")
    }
}
struct PartRow: View {
    @Binding var part: String
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if !part.isEmpty {
            HStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 4) { if !type.isAccessibilitySize { Stencil("About this part") }; PartQuote(part: part, lines: 2) }.frame(maxWidth: .infinity, alignment: .leading)
                Button("Remove the part", systemImage: "xmark") { part = "" }.labelStyle(.iconOnly).foregroundStyle(Ink.text).target()
            }
            .padding(.leading, 12).padding(.top, 6)
        }
    }
}
