import SwiftUI

/// The way Live talks now. A tap opens the choice. The model's name goes only to screen readers here.
struct LiveWayChip: View {
    let way: LiveWay, model: String
    let open: () -> Void
    var body: some View {
        Button(action: open) {
            HStack(spacing: 6) {
                Text(way.word).voice(.small, Ink.text).multilineTextAlignment(.leading)
                Image(systemName: "chevron.down").font(.system(size: 12, weight: .bold)).foregroundStyle(Ink.soft)
            }
            .padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 44)
            .overlay { Capsule().strokeBorder(Ink.edge, lineWidth: 2) }.contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Voice: \(way.word)" + (model.isEmpty ? "" : ", model \(model)"))
        .accessibilityHint("Choose how Live talks")
        .accessibilityAddTraits(.isButton)
    }
}

/// The two ways, each with one plain line, and the model in small print.
struct LiveWaySheet: View {
    struct Names { var anytime: String, turns: String, from: String = "", gone: String = ""
        func of(_ w: LiveWay) -> String { w == .anytime ? anytime : turns }
    }
    let way: LiveWay, names: Names
    var onPickModel: (() -> Void)? = nil
    let pick: (LiveWay) -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 4) {
                Display("How Live talks", 26).accessibilityAddTraits(.isHeader).padding(.bottom, 8)
                ForEach(LiveWay.allCases, id: \.self) { w in row(w) }
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Ink.coal).environment(\.colorScheme, .dark).preferredColorScheme(.dark)
        // In the largest text half the screen holds only the first way, so it opens in full; the scroll view keeps the last line above the
        // home indicator.
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large]).presentationDragIndicator(.visible)
    }
    @ViewBuilder private func row(_ w: LiveWay) -> some View {
        let on = w == way, model = names.of(w)
        let modelLine = model.isEmpty ? "" : model == LiveWay.chosen ? model : "Model: \(Realtime.shownName(model))"
        let separateModel = w == .anytime && onPickModel != nil && !modelLine.isEmpty
        Button { pick(w) } label: {
            HStack(alignment: .top, spacing: 12) {
                Circle().strokeBorder(on ? Ink.red : Ink.faint, lineWidth: 2).frame(width: 20, height: 20)
                    .overlay { if on { Circle().fill(Ink.red).frame(width: 9, height: 9) } }.padding(.top, 2)
                VStack(alignment: .leading, spacing: 2) {
                    Text(w.word).voice(.strong)
                    Text(w.line).voice(.small, Ink.soft)
                    if !separateModel {
                        if !modelLine.isEmpty { Text(modelLine).voice(.small, Ink.faint).padding(.top, 2) }
                        if w == .anytime, !names.from.isEmpty { Text(names.from).voice(.small, Ink.faint) }
                        if w == .anytime, !names.gone.isEmpty { Text(names.gone).voice(.small, Ink.soft) }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 10).frame(minHeight: 44).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
        if separateModel, let onPickModel {
            Button(action: onPickModel) {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(modelLine).voice(.small, Ink.soft)
                        if !names.from.isEmpty { Text(names.from).voice(.small, Ink.faint) }
                        if !names.gone.isEmpty { Text(names.gone).voice(.small, Ink.soft) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold)).foregroundStyle(Ink.soft).accessibilityHidden(true)
                }
                .padding(.leading, 32).padding(.vertical, 8).padding(.trailing, 4).frame(minHeight: 44).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityHint("Choose live voice model")
        }
    }
}
