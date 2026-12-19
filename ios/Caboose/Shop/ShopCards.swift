import SwiftUI

/// The row above the composer when a shared text held exactly one web link. It leaves on a tap or when the person types.
struct SharedShopRow: View {
    let link: String
    let canCheck: Bool
    let onWatch: () -> Void
    let onCheck: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("Shared", Ink.soft)
            Text("A link from \(ShopName.of(Closed.host(of: link)))").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if type.isAccessibilitySize || canCheck {
                VStack(alignment: .leading, spacing: 8) {
                    Button("Watch its price", action: onWatch).buttonStyle(MainButton())
                    if canCheck { Button("Check this listing", action: onCheck).buttonStyle(OutlineButton()) }
                }
            } else {
                HStack(spacing: 8) {
                    Button("Watch its price", action: onWatch).buttonStyle(MainButton())
                    if canCheck { Button("Check this listing", action: onCheck).buttonStyle(OutlineButton()) }
                }
            }
        }
        .padding(12).frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
        .padding(.horizontal, 12)
    }
}

/// A watch draft card under a chat answer or from a share. Nothing is watched until Watch it.
struct ShopDraftCardRow: View {
    let entry: Entry
    let note: ShopDraftNote
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var ticked: Set<String> = []
    @State private var pieces = ""
    @State private var started = false

    init(entry: Entry, note: ShopDraftNote) {
        self.entry = entry; self.note = note
        _ticked = State(initialValue: Set(note.picks.filter { $0.ticked && !$0.doubt }.map(\.url)))
        _pieces = State(initialValue: note.piecesKnown ? "\(note.pieces)" : "")
        _started = State(initialValue: note.state == "watching")
    }

    private var watching: Bool { started || note.state == "watching" }
    private var cancelled: Bool { note.state == "cancelled" }

    private func save(_ n: ShopDraftNote) {
        entry.text = n.encode()
        try? entry.modelContext?.save()
    }
    private func watchIt() {
        var d = note.draft
        d.markCents = note.markCents
        if d.picks.count > 1 || d.picks.contains(where: \.doubt) {
            d.picks = d.picks.map { p in var p = p; p.ticked = p.doubt ? false : ticked.contains(p.url); return p }
        }
        if let n = Int(pieces.trimmingCharacters(in: .whitespaces)), n > 0, note.orderId != nil { d.pieces = n }
        _ = app.shop.addWatch(from: d)
        started = true
        save(note.with(state: "watching"))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Stencil(watching ? "Watching" : "A watch", Ink.soft)
                    if !watching, !cancelled { Stencil("Draft", Ink.redText) }
                }
            } else {
                HStack(spacing: 10) {
                    Stencil(watching ? "Watching" : "A watch", Ink.soft)
                    if !watching, !cancelled { Stencil("Draft", Ink.redText) }
                }
            }
            if watching {
                Text(note.title.isEmpty ? note.product : note.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                Text("Watching its price. Find it in Your shopping.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
            } else if cancelled {
                Text("Not watching \(note.title.isEmpty ? note.product : note.title).").voice(.body, Ink.soft)
            } else {
                let multi = note.picks.count > 1
                Text(multi ? note.product : (note.title.isEmpty ? note.product : note.title)).voice(.title).fixedSize(horizontal: false, vertical: true)
                if multi {
                    let visible = note.picks.filter { !$0.doubt }
                    Text("Caboose found \(visible.count) shops with a price for \(note.product). Untick any that is not the same product.")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    ForEach(visible, id: \.url) { p in
                        let on = ticked.contains(p.url)
                        Button { if on { ticked.remove(p.url) } else { ticked.insert(p.url) } } label: {
                            HStack(alignment: .top, spacing: 10) {
                                Image(systemName: on ? "checkmark.square.fill" : "square").foregroundStyle(Ink.text).accessibilityHidden(true)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(ShopMoney.euro(p.cents)) at \(p.host)" + (p.deliveryCents < 0 ? ", delivery not stated" : ""))
                                        .voice(.strong).multilineTextAlignment(.leading)
                                    if p.deliveryCents == 0 { Text("Free delivery").voice(.small, Ink.soft) }
                                    else if p.deliveryCents > 0 { Text("Delivery: \(ShopMoney.euro(p.deliveryCents))").voice(.small, Ink.soft) }
                                }
                            }
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                        }.buttonStyle(.plain).accessibilityValue(on ? "On" : "Off").accessibilityAddTraits(.isToggle)
                    }
                    let doubts = note.picks.filter(\.doubt)
                    if !doubts.isEmpty {
                        Stencil("Not sure about", Ink.soft)
                        ForEach(doubts, id: \.url) { p in
                            HStack(alignment: .top, spacing: 10) {
                                Image(systemName: "square").foregroundStyle(Ink.soft).accessibilityHidden(true)
                                Text("\(ShopMoney.euro(p.cents)) at \(p.host)" + (p.deliveryCents < 0 ? ", delivery not stated" : "")).voice(.small, Ink.soft)
                            }
                        }
                    }
                } else if let p = note.picks.first {
                    Text("Today: \(ShopMoney.euro(p.cents)) at \(p.host)").voice(.body)
                    Text(p.deliveryCents >= 0 ? "Delivery: \(ShopMoney.euro(p.deliveryCents))" : "Delivery not stated on the page").voice(.body)
                }
                if note.orderId != nil && !note.piecesKnown {
                    Text("Pieces in one pack").voice(.small, Ink.soft)
                    TextField("", text: $pieces).keyboardType(.numberPad).padding(10).card(Ink.edge).accessibilityLabel("Pieces in one pack")
                }
                Text(note.markCents >= 0 ? "Tell me when: it costs \(ShopMoney.euro(note.markCents)) or less with delivery" : "Tell me when: it is the lowest Caboose has seen")
                    .voice(.body).fixedSize(horizontal: false, vertical: true)
                Text("Where Caboose looks: \(multi ? "these pages" : "this page"), once a day").voice(.small, Ink.soft)
                Text("Until: you stop it").voice(.small, Ink.soft)
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        Button("Watch it", action: watchIt).buttonStyle(MainButton())
                        Button("Cancel") { save(note.with(state: "cancelled")) }.buttonStyle(OutlineButton())
                    }
                } else {
                    Pair {
                        Button("Watch it", action: watchIt).buttonStyle(MainButton())
                        Button("Cancel") { save(note.with(state: "cancelled")) }.buttonStyle(OutlineButton())
                    }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

extension ShopDraftNote {
    func with(state: String) -> ShopDraftNote { var n = self; n.state = state; return n }
}

/// The listing check card: each line with its level first, the safe ways box, and Open the listing.
struct ShopListingCardRow: View {
    let entry: Entry
    let note: ShopListingNote
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Stencil("Listing", Ink.soft)
                    Text(ShopName.of(note.host)).voice(.small, Ink.soft)
                }
            } else {
                HStack {
                    Stencil("Listing", Ink.soft)
                    Spacer()
                    Text(ShopName.of(note.host)).voice(.small, Ink.soft)
                }
            }
            let head = [note.title, note.price, note.place].filter { !$0.isEmpty }.joined(separator: ", ")
            if !head.isEmpty { Text(head).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(note.lines.enumerated()), id: \.offset) { _, line in
                    let ink: Color = line.level == "Stop" ? Ink.redText : line.level == "Ask" ? Ink.amberText : Ink.soft
                    HStack(alignment: .top, spacing: 10) {
                        Text(line.level).voice(.smallStrong, ink).frame(minWidth: 48, alignment: .leading)
                        Text(line.text).voice(.body).fixedSize(horizontal: false, vertical: true)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            VStack(alignment: .leading, spacing: 4) {
                Text("Safe ways").voice(.strong)
                Text(ListingCheck.safe).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            .padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            if let url = URL(string: note.url), !note.url.isEmpty {
                Button("Open the listing") { openURL(url) }.buttonStyle(MainButton())
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}
