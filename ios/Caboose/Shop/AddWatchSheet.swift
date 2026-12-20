import SwiftUI

/// Sheet to add a price watch from a link, a product name, an order item or a shared link.
struct AddWatchSheet: View {
    struct Draft: Equatable, Sendable {
        struct Pick: Equatable, Sendable {
            var host: String
            var url: String
            var title: String
            var offer: PriceRead.Offer
            var etag: String = ""
            var modified: String = ""
            var ticked: Bool = true
            var doubt: Bool = false
            var source: String = "page"
            var stated30Cents: Int = -1
        }
        var title: String
        var host: String
        var url: String
        var offer: PriceRead.Offer
        var markCents: Int
        var picks: [Pick] = []
        var orderId: UUID? = nil
        var pieces: Int = 1
        var piecesKnown: Bool = false
        var unit: String = ""
        var name: String = ""

        var allPicks: [Pick] { picks.isEmpty ? [Pick(host: host, url: url, title: title, offer: offer)] : picks }
    }

    struct OrderStart: Equatable, Sendable {
        var orderId: UUID, name: String, qty: Int, totalCents: Int, unit: String
    }

    let initialDraft: Draft?
    let onWatch: (Draft) -> Void
    var initialLink: String = ""
    var groupId: UUID? = nil
    var orderStart: OrderStart? = nil

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var link = ""
    @State private var target = ""
    @State private var piecesText = ""
    @State private var loading = false
    @State private var loadingLine = "Reading the page..."
    @State private var draft: Draft?
    @State private var fault = ""
    @State private var ticked: Set<String> = []

    init(initialDraft: Draft? = nil, onWatch: @escaping (Draft) -> Void) {
        self.initialDraft = initialDraft
        self.onWatch = onWatch
        _draft = State(initialValue: initialDraft)
        _link = State(initialValue: initialDraft?.url ?? "")
        _target = State(initialValue: initialDraft.flatMap { $0.markCents >= 0 ? ShopMoney.euro($0.markCents).replacingOccurrences(of: ShopMoney.nbsp, with: "") : "" } ?? "")
        _ticked = State(initialValue: Set((initialDraft?.allPicks ?? []).filter { $0.ticked && !$0.doubt }.map(\.url)))
        _piecesText = State(initialValue: initialDraft.map { $0.piecesKnown ? "\($0.pieces)" : "" } ?? "")
    }

    init(initialLink: String, orderStart: OrderStart? = nil, groupId: UUID? = nil, onWatch: @escaping (Draft) -> Void) {
        self.initialDraft = nil
        self.onWatch = onWatch
        self.initialLink = initialLink
        self.orderStart = orderStart
        self.groupId = groupId
        _link = State(initialValue: initialLink)
        _target = State(initialValue: "")
        _piecesText = State(initialValue: "")
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if groupId != nil, draft == nil {
                        groupForm
                    } else if !fault.isEmpty, draft == nil {
                        errorView(fault)
                    } else if let draft {
                        draftView(draft)
                    } else if loading {
                        loadingView
                    } else {
                        formView
                    }
                }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded()
            .navigationTitle(groupId != nil ? "Add a shop" : "Add a watch")
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
            }
        }
    }

    private var groupForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            VStack(alignment: .leading, spacing: 6) {
                Text("Link to the product page").voice(.smallStrong, Ink.soft)
                TextField("https://shop.example/product", text: $link).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().padding(12).card(Ink.edge)
            }
            Button("Add the shop") { Task { await addGroup() } }.buttonStyle(MainButton()).disabled(link.trimmingCharacters(in: .whitespaces).isEmpty || loading)
        }
    }

    private var formView: some View {
        let canName = app.shop.canSearch
        return VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                Text(canName ? "Link or product name" : "Link to the product page").voice(.smallStrong, Ink.soft)
                TextField(canName ? "https://shop.example/product or a product name" : "https://shop.example/product", text: $link)
                    .keyboardType(canName ? .default : .URL).textInputAutocapitalization(.never).autocorrectionDisabled().padding(12).card(Ink.edge)
                if !canName { Text("Turn on web search to start from a product's name.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            if let ord = orderStart {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Pieces in one pack").voice(.smallStrong, Ink.soft)
                    TextField("", text: $piecesText).keyboardType(.numberPad).padding(12).card(Ink.edge).accessibilityLabel("Pieces in one pack")
                    let u = ord.unit.isEmpty ? "piece" : ord.unit
                    if ord.qty > 0, ord.totalCents > 0 {
                        Text("Your order was \(ord.qty) \(ord.qty == 1 ? u : u + "s") for \(ShopMoney.euro(ord.totalCents)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                Text("Tell me when it costs").voice(.smallStrong, Ink.soft)
                TextField("90", text: $target).keyboardType(.decimalPad).padding(12).card(Ink.edge)
                Text(orderStart != nil ? "Leave empty to hear when it is cheaper per \(orderStart!.unit.isEmpty ? "piece" : orderStart!.unit) than last time." : "Leave empty to hear when it is the lowest Caboose has seen")
                    .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Button(canName && !ShopLinks.isLink(link.trimmingCharacters(in: .whitespacesAndNewlines)) ? "Find it" : "Read the page") { Task { await readPage() } }.buttonStyle(MainButton()).disabled(link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private var loadingView: some View {
        HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true); Text(loadingLine).voice(.body, Ink.soft) }
            .padding(.vertical, 12).accessibilityElement(children: .combine)
    }

    private func draftView(_ d: Draft) -> some View {
        let multi = d.allPicks.count > 1 || d.allPicks.contains(where: \.doubt)
        return VStack(alignment: .leading, spacing: 14) {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Text("A watch").voice(.title).accessibilityAddTraits(.isHeader)
                    Stencil("Draft", Ink.amberText)
                }
            } else {
                HStack(spacing: 8) {
                    Text("A watch").voice(.title).accessibilityAddTraits(.isHeader)
                    Spacer()
                    Stencil("Draft", Ink.amberText)
                }
            }
            VStack(alignment: .leading, spacing: 10) {
                if multi {
                    let visible = d.allPicks.filter { !$0.doubt }
                    Text(d.name.isEmpty ? d.title : d.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text("Caboose found \(visible.count) shops with a price for \(d.name.isEmpty ? d.title : d.name). Untick any that is not the same product.")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    ForEach(visible, id: \.url) { p in
                        let on = ticked.contains(p.url)
                        Button { if on { ticked.remove(p.url) } else { ticked.insert(p.url) } } label: {
                            HStack(alignment: .top, spacing: 10) {
                                Image(systemName: on ? "checkmark.square.fill" : "square").foregroundStyle(Ink.text).accessibilityHidden(true)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(ShopMoney.euro(p.offer.cents)) at \(p.host)" + (p.offer.deliveryCents < 0 ? ", delivery not stated" : "")).voice(.strong).multilineTextAlignment(.leading)
                                    if p.offer.deliveryCents == 0 { Text("Free delivery").voice(.small, Ink.soft) }
                                    else if p.offer.deliveryCents > 0 { Text("Delivery: \(ShopMoney.euro(p.offer.deliveryCents))").voice(.small, Ink.soft) }
                                }
                            }.frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                        }.buttonStyle(.plain).accessibilityValue(on ? "On" : "Off").accessibilityAddTraits(.isToggle)
                    }
                    let doubts = d.allPicks.filter(\.doubt)
                    if !doubts.isEmpty {
                        Stencil("Not sure about", Ink.soft)
                        ForEach(doubts, id: \.url) { p in
                            HStack(alignment: .top, spacing: 10) {
                                Image(systemName: "square").foregroundStyle(Ink.soft).accessibilityHidden(true)
                                Text("\(ShopMoney.euro(p.offer.cents)) at \(p.host)" + (p.offer.deliveryCents < 0 ? ", delivery not stated" : "")).voice(.small, Ink.soft)
                            }
                        }
                    }
                } else {
                    let p = d.allPicks.first
                    Text(d.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if let p {
                        Text("Today: \(ShopMoney.euro(p.offer.cents)) at \(p.host)").voice(.body).fixedSize(horizontal: false, vertical: true)
                        Text(p.offer.deliveryCents >= 0 ? "Delivery: \(ShopMoney.euro(p.offer.deliveryCents))" : "Delivery not stated on the page").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    let tell = d.markCents >= 0 ? "Tell me when: it costs \(ShopMoney.euro(d.markCents)) or less with delivery" : "Tell me when: it is the lowest Caboose has seen"
                    Text(tell).voice(.body).fixedSize(horizontal: false, vertical: true)
                }
                if d.orderId != nil && !d.piecesKnown {
                    Text("Pieces in one pack").voice(.smallStrong, Ink.soft)
                    TextField("", text: $piecesText).keyboardType(.numberPad).padding(12).card(Ink.edge).accessibilityLabel("Pieces in one pack")
                    if let ord = orderStart, ord.qty > 0, ord.totalCents > 0 {
                        let u = ord.unit.isEmpty ? "piece" : ord.unit
                        Text("The shop's page does not say. Your order was \(ord.qty) \(ord.qty == 1 ? u : u + "s") for \(ShopMoney.euro(ord.totalCents)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
                if multi || d.orderId != nil {
                    Text("Tell me when it costs").voice(.smallStrong, Ink.soft)
                    TextField("90", text: $target).keyboardType(.decimalPad).padding(12).card(Ink.edge)
                    Text(d.orderId != nil ? "Leave empty to hear when it is cheaper per \(d.unit.isEmpty ? "piece" : d.unit) than last time." : "Leave empty to hear when it is the lowest Caboose has seen")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                Text("Where Caboose looks: \(multi ? "these pages" : "this page"), once a day").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Text("Until: you stop it").voice(.small, Ink.soft)
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)

            VStack(alignment: .leading, spacing: 10) {
                Button("Watch it") { watchIt(d) }.buttonStyle(MainButton())
                Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
            }
        }
    }

    private func errorView(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            NoteCard(color: Ink.amber, title: message)
            Button("Close") { dismiss() }.buttonStyle(OutlineButton())
        }
    }

    private func readPage() async {
        loading = true; fault = ""
        loadingLine = ShopLinks.isLink(link) ? "Reading the page..." : "Searching the web..."
        defer { loading = false }
        let mark = ShopMoney.parseCents(target) ?? -1
        let clean = link.trimmingCharacters(in: .whitespacesAndNewlines)
        let ord = orderStart
        let existingPieces = Int(piecesText.trimmingCharacters(in: .whitespaces)) ?? 0
        if ShopLinks.isLink(clean) {
            switch await app.shop.fetchDraft(urlString: clean, markCents: mark, orderId: ord?.orderId, pieces: existingPieces > 0 ? existingPieces : 1, piecesKnown: false, unit: ord?.unit ?? "") {
            case .success(let d): setDraft(d)
            case .failure(let f):
                switch f {
                case .robots: fault = "Its site asks apps not to read it. Caboose cannot watch this page."
                case .noPrice: fault = "Caboose cannot read a price on this page yet."
                case .server: fault = "Could not open this page."
                case .failed: fault = "Could not open this page."
                }
            }
        } else {
            if !app.shop.canSearch { fault = "Turn on web search to start from a product's name."; loading = false; return }
            loadingLine = "Searching the web..."
            switch await app.shop.searchName(clean, markCents: mark) { line in loadingLine = line } {
            case .success(let d): setDraft(ord.map { d.with(orderId: $0.orderId, pieces: existingPieces > 0 ? existingPieces : 1, unit: $0.unit) } ?? d)
            case .failure(let f):
                fault = f == .noPrice ? "Caboose found no shop with a price for \(clean)." : f == .robots ? "Its site asks apps not to read it. Caboose cannot watch this page." : "Could not open this page."
            }
        }
    }

    private func setDraft(_ d: Draft) {
        draft = d
        if !d.piecesKnown, !piecesText.isEmpty { } else if d.piecesKnown { piecesText = "\(d.pieces)" }
        ticked = Set(d.allPicks.filter { $0.ticked && !$0.doubt }.map(\.url))
    }

    private func watchIt(_ d: Draft) {
        var next = d
        let mark = ShopMoney.parseCents(target) ?? -1
        next.markCents = mark
        if next.allPicks.count > 1 || next.allPicks.contains(where: \.doubt) {
            next.picks = next.allPicks.map { p in var q = p; q.ticked = p.doubt ? false : ticked.contains(p.url); return q }
        }
        if let n = Int(piecesText.trimmingCharacters(in: .whitespaces)), n > 0, d.orderId != nil { next.pieces = n }
        let picked = next.allPicks.filter { $0.ticked && !$0.doubt }
        onWatch(picked.count == 1 ? next.with(picks: picked) : next)
        dismiss()
    }

    private func addGroup() async {
        guard let gid = groupId else { return }
        loading = true; fault = ""
        let mark = ShopMoney.parseCents(target) ?? -1
        let res = await app.shop.addShop(groupId: gid, url: link.trimmingCharacters(in: .whitespacesAndNewlines), markCents: mark)
        loading = false
        switch res {
        case .success: dismiss()
        case .failure(let f):
            fault = f == .robots ? "Its site asks apps not to read it. Caboose cannot watch this page." : f == .noPrice ? "Caboose cannot read a price on this page yet." : f == .server ? "That shop is already watched here." : "Could not open this page."
        }
    }
}

extension AddWatchSheet.Draft {
    func with(orderId: UUID, pieces: Int, unit: String) -> AddWatchSheet.Draft {
        var d = self; d.orderId = orderId; d.pieces = pieces; d.unit = unit; return d
    }
    func with(picks: [Pick]) -> AddWatchSheet.Draft {
        var d = self; d.picks = picks; return d
    }
}
