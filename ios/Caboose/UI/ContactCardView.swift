import SwiftUI

/// One person with what can be done, or several to pick from. A picked one opens in its place.
struct ContactRows: View {
    let card: FactCard
    @State private var open: Int?
    private static let kinds = ["phone": "Number", "mail": "Mail", "address": "Address"]
    var body: some View {
        if card.rows.count == 1, let r = card.rows.first { values(r) } else {
            Few(card: card) { i, r in
                CardRule()
                Button { withAnimation(.snappy(duration: 0.22)) { open = open == i ? nil : i } } label: {
                    HStack(spacing: 8) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(r.text).voice(.strong)
                            Text(labels(r)).voice(.small, Ink.soft)
                        }.multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.system(size: 13, weight: .bold)).foregroundStyle(Ink.soft).rotationEffect(.degrees(open == i ? 90 : 0))
                    }
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 4).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityValue(open == i ? "Expanded" : "Collapsed")
                if open == i { values(r) }
            }
        }
    }
    private func labels(_ r: FactRow) -> String {
        var had = Set<String>()
        let l = r.values.map { $0.label.isBlank ? Self.kinds[$0.kind] ?? "" : $0.label }.filter { !$0.isBlank && had.insert($0).inserted }.joined(separator: ", ")
        return l.prefix(1).uppercased() + l.dropFirst()
    }
    private func values(_ r: FactRow) -> some View { ForEach(r.values, id: \.self) { ContactValue(who: r.text, value: $0) } }
}

/// A number, a mail address or an address with its one button. iOS asks before it calls, and the mail app opens an empty mail.
private struct ContactValue: View {
    let who: String, value: FactValue
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let big = type.isAccessibilitySize, l = big ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 10))
        CardRule()
        l {
            VStack(alignment: .leading, spacing: 2) {
                Text(value.text).voice(.body)
                if !value.label.isBlank { Text(value.label.prefix(1).uppercased() + value.label.dropFirst()).voice(.small, Ink.soft) }
            }
            .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).accessibilityElement(children: .combine)
            if !big { Spacer(minLength: 0) }
            if let (word, said, url) = action { Button(word) { open(MapLink.app(url)) }.buttonStyle(OutlineButton(inline: !big)).accessibilityLabel(said) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 8)
    }
    private var action: (String, String, URL)? {
        switch value.kind {
        case "phone": URL(string: "tel:" + value.text.filter { $0.isASCII && ($0.isNumber || $0 == "+") }).map { ("Call", "Call \(who), \(value.text)", $0) }
        case "mail":
            value.text.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(.init(charactersIn: "@.-_"))).flatMap { URL(string: "mailto:" + $0) }.map { ("Write", "Write to \(who), \(value.text)", $0) }
        default: MapLink.directions(value.text, "drive").map { ("Directions", "Directions to \(who), \(value.text)", $0) }
        }
    }
}

struct PlaceRows: View {
    let card: FactCard
    @Environment(\.openURL) private var open
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !card.sub.isBlank { Text(card.sub).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if let u = MapLink.directions([card.title, card.sub].filter { !$0.isBlank }.joined(separator: ", "), "drive") {
                Button("Directions") { open(MapLink.app(u)) }.buttonStyle(MainButton()).accessibilityLabel("Directions to \(card.title)")
            }
        }
        .padding(.horizontal, 14).padding(.bottom, 12)
    }
}
