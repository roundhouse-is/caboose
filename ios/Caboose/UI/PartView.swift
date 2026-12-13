import SwiftUI

/// What a held part of a text opens. It stays the same object, so that the texts under it are not drawn again.
@Observable final class PartPicker {
    struct Held: Identifiable { let id = UUID(); let parts: Parts, part: Int }
    var held: Held?
    @ObservationIgnored fileprivate var ask: (String) -> Void = { _ in }
    @ObservationIgnored fileprivate var asked = ""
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
    func picksParts(_ label: String?, _ picker: PartPicker, _ ask: @escaping (String) -> Void) -> some View {
        environment(\.partUse, label.map { PartUse(label: $0, picker: picker) })
            .onAppear { picker.ask = ask }
            .background {
                @Bindable var picker = picker
                Color.clear.sheet(item: $picker.held, onDismiss: { if !picker.asked.isEmpty { ask(picker.asked); picker.asked = "" } }) { PartSheet(held: $0, label: label ?? "") { picker.asked = $0 } }
            }
    }
    /// This is part `i` of a text. Words are picked with the fingers, which VoiceOver has no way for, so there it is an action for the whole part.
    func part(_ i: Int, of parts: @escaping () -> Parts) -> some View { modifier(Holds(i: i, parts: parts)) }
}

private struct Holds: ViewModifier {
    let i: Int, parts: () -> Parts
    @Environment(\.partUse) private var use
    @State private var held = 0
    func body(content: Content) -> some View {
        if let use {
            content.onLongPressGesture { held += 1; use.picker.held = .init(parts: parts(), part: i) }.sensoryFeedback(.impact, trigger: held)
                .accessibilityAction(named: use.label) { use.picker.ask(parts().part(i)) }
        } else { content.textSelection(.enabled) }
    }
}

/// The whole text with the held part picked. The handles of the system change it, also across paragraphs, and its menu copies.
private struct PartSheet: View {
    let held: PartPicker.Held, label: String, ask: (String) -> Void
    @State private var picked = ""
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            Selectable(words: held.parts.words, at: held.parts.at[held.part], picked: $picked).grounded()
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    Button(label) { ask(picked); dismiss() }.buttonStyle(MainButton()).disabled(picked.isBlank).padding(.horizontal, 16).padding(.vertical, 10).background(Ink.ground).overlay(alignment: .top) { Rule() }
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
