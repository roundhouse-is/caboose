import SwiftUI

/// Pill segmented switch matching Android's `Segmented` contract: `2pt` `Ink.text` border, inverse active segment,
/// uppercase stencil labels at normal text sizes, and normal-case wrapping pill chips when narrow or at accessibility sizes.
struct Segmented: View {
    let options: [String]
    let selected: String
    var idPrefix: String? = nil
    let onSelect: (String) -> Void
    @Environment(\.dynamicTypeSize) private var type

    private var tooManyForLarge: Bool {
        type.isAccessibilitySize && (options.count > 3 || options.reduce(0) { $0 + $1.count } > 20)
    }

    var body: some View {
        Group {
            if tooManyForLarge {
                wrappedRow
            } else {
                ViewThatFits(in: .horizontal) {
                    pillRow
                    wrappedRow
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .contain)
    }

    private var pillRow: some View {
        SegmentedPillLayout {
            ForEach(options, id: \.self) { option in
                let on = option == selected
                Button { onSelect(option) } label: {
                    label(option, on: on, wrapped: false)
                        .padding(.horizontal, 8)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(on ? Ink.text : .clear)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(option)
                .accessibilityAddTraits(on ? .isSelected : [])
                .modifier(OptionalID(value: idPrefix.map { "\($0)-\(option.lowercased())" }))
            }
        }
        .clipShape(Capsule())
        .overlay { Capsule().strokeBorder(Ink.text, lineWidth: 2) }
    }

    private var wrappedRow: some View {
        Wrap(gap: 8) {
            ForEach(options, id: \.self) { option in
                let on = option == selected
                let shape = RoundedRectangle(cornerRadius: 24, style: .circular)
                Button { onSelect(option) } label: {
                    label(option, on: on, wrapped: true)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .frame(minHeight: 48)
                        .background(on ? Ink.text : .clear, in: shape)
                        .overlay { shape.strokeBorder(Ink.text, lineWidth: 2) }
                        .contentShape(shape)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(option)
                .accessibilityAddTraits(on ? .isSelected : [])
                .modifier(OptionalID(value: idPrefix.map { "\($0)-\(option.lowercased())" }))
            }
        }
    }

    @ViewBuilder private func label(_ option: String, on: Bool, wrapped: Bool) -> some View {
        if type.isAccessibilitySize || wrapped {
            Text(option)
                .voice(.smallStrong, on ? Ink.ground : Ink.text)
                .lineLimit(wrapped ? 3 : 1)
                .fixedSize(horizontal: !wrapped, vertical: true)
        } else {
            Text(option.uppercased())
                .voice(.label, on ? Ink.ground : Ink.text)
                .kerning(1.0)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
        }
    }
}

private struct OptionalID: ViewModifier {
    let value: String?
    func body(content: Content) -> some View {
        if let value {
            content.accessibilityIdentifier(value)
        } else {
            content
        }
    }
}

/// Allocates each segment at least its natural width and shares any remaining width proportionally.
/// Returning the sum of natural widths when `proposal.width` is `nil` lets `ViewThatFits` fall back to wrapped pills cleanly.
private nonisolated struct SegmentedPillLayout: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard !subviews.isEmpty else { return .zero }
        let natural = subviews.map { $0.sizeThatFits(.unspecified) }
        let totalNatural = natural.reduce(0) { $0 + $1.width }
        let baseHeight = max(48, natural.map(\.height).max() ?? 48)
        guard let width = proposal.width, width.isFinite else {
            return CGSize(width: totalNatural, height: baseHeight)
        }
        let widths = allocatedWidths(total: width, natural: natural.map(\.width))
        let maxHeight = zip(subviews, widths).map { sub, w in
            sub.sizeThatFits(ProposedViewSize(width: w, height: nil)).height
        }.max() ?? baseHeight
        return CGSize(width: max(width, totalNatural), height: max(48, maxHeight))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        let natural = subviews.map { $0.sizeThatFits(.unspecified).width }
        let widths = allocatedWidths(total: bounds.width, natural: natural)
        var x = bounds.minX
        for (sub, w) in zip(subviews, widths) {
            sub.place(at: CGPoint(x: x, y: bounds.minY), proposal: ProposedViewSize(width: w, height: bounds.height))
            x += w
        }
    }

    private func allocatedWidths(total: CGFloat, natural: [CGFloat]) -> [CGFloat] {
        let sum = natural.reduce(0, +)
        guard sum > 0, total > sum else {
            return natural
        }
        let extra = total - sum
        return natural.map { $0 + extra * ($0 / sum) }
    }
}
