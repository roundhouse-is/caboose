import SwiftUI

/// Add tracking: the parcel number of an order and its carrier, typed by the person. Until they pick a carrier, the number's format picks it
/// where only one carrier fits; else they pick it, or say they are not sure.
struct TrackingSheet: View {
    let folder: Folder
    /// The number the person added before, for Change tracking.
    let current: FolderEntry?

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var number: String
    /// Nil until the person picks; empty for Not sure.
    @State private var picked: String?
    @ScaledMetric(relativeTo: .body) private var dot: CGFloat = 22

    init(folder: Folder, current: FolderEntry?) {
        self.folder = folder
        self.current = current
        _number = State(initialValue: current?.value ?? "")
        _picked = State(initialValue: current.map { $0.who ?? "" })
    }

    private var guess: String { Tracking.guess(number) }
    private var carrier: String { picked ?? guess }

    var body: some View {
        SheetPage(title: current == nil ? "Add tracking" : "Change tracking") {
            VStack(alignment: .leading, spacing: 6) {
                Text("Parcel number").voice(.small, Ink.soft)
                TextField("", text: $number, prompt: Text("00340434161234567890").foregroundStyle(Ink.faint))
                    .voice(.body)
                    .fontDesign(.monospaced)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .padding(12)
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                    .card(Ink.edge)
                    .accessibilityLabel("Parcel number")
            }
            VStack(alignment: .leading, spacing: 6) {
                Text("Carrier").voice(.small, Ink.soft)
                if picked == nil, !guess.isEmpty {
                    Text("\(guess), from the number's format").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array((Tracking.carriers.map(\.name) + [""]).enumerated()), id: \.offset) { i, name in
                        if i > 0 { Rule() }
                        row(name)
                    }
                }
                .card(Ink.edge)
            }
            Text("Track the parcel opens the carrier's own tracking page.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if current != nil {
                Button("Remove tracking") {
                    app.shop.removeTracking(folder)
                    dismiss()
                }
                .buttonStyle(WordButton(color: Ink.redText))
                .frame(minHeight: 44)
            }
            ButtonRowLayout(stacked: type.isAccessibilitySize, mainLast: true) {
                Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                Button("Save") {
                    app.shop.setTracking(folder, number: number, carrier: carrier, link: current?.words ?? "")
                    dismiss()
                }
                .buttonStyle(MainButton())
                .disabled(number.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.top, 4)
        }
    }

    private func row(_ name: String) -> some View {
        let on = carrier == name
        return Button { picked = name } label: {
            HStack(spacing: 12) {
                Circle()
                    .strokeBorder(on ? Ink.redText : Ink.soft, lineWidth: 2)
                    .background(Circle().inset(by: 5).fill(on ? Ink.redText : .clear))
                    .frame(width: min(dot, 40), height: min(dot, 40))
                    .accessibilityHidden(true)
                Text(name.isEmpty ? ShopTracking.notSure : name).voice(.body).fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
