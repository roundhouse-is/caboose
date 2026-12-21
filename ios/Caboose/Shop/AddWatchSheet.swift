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
    @State private var next = WatchFaults.Next.none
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
        // A sheet covers what the app itself presents, so the browser comes up over this one.
        .modifier(BrowserPanelHost())
        .onChange(of: Browser.shared.shown == nil) { _, back in
            guard back, next == .opened else { return }
            next = .none
            Task { if groupId != nil { await addGroup() } else { await readPage() } }
        }
    }

    private var groupForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            if next == .open {
                if let hint = WatchFaults.hint(next) { Text(hint).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                Button("Open the page", action: openPage).buttonStyle(OutlineButton())
            }
            LabelledField(label: "Link to the product page", placeholder: "https://shop.example/product", text: $link, keyboard: .URL, capitalization: .never, autocorrect: false)
            Button("Add the shop") { Task { await addGroup() } }.buttonStyle(MainButton()).disabled(link.trimmingCharacters(in: .whitespaces).isEmpty || loading)
        }
    }

    private var formView: some View {
        let canName = app.shop.canSearch
        return VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                LabelledField(label: canName ? "Link or product name" : "Link to the product page",
                          placeholder: canName ? "https://shop.example/product or a product name" : "https://shop.example/product",
                          text: $link, keyboard: canName ? .default : .URL, capitalization: .never, autocorrect: false)
                if !canName { Text("Turn on web search to start from a product's name.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            if let ord = orderStart {
                VStack(alignment: .leading, spacing: 6) {
                    LabelledField(label: "Pieces in one pack", placeholder: "", text: $piecesText, keyboard: .numberPad, capitalization: .never, autocorrect: false)
                    let u = ord.unit.isEmpty ? "piece" : ord.unit
                    if ord.qty > 0, ord.totalCents > 0 {
                        Text("Your order was \(ord.qty) \(ord.qty == 1 ? u : u + "s") for \(ShopMoney.euro(ord.totalCents)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                LabelledField(label: "Tell me when it costs", placeholder: "90 €", text: $target, keyboard: .decimalPad, capitalization: .never, autocorrect: false)
                Text(orderStart != nil ? "Leave empty to hear when it is cheaper per \(orderStart!.unit.isEmpty ? "piece" : orderStart!.unit) than last time." : "Leave empty to hear when it is the lowest Caboose has seen.")
                    .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Button(canName && !ShopLinks.isLink(link.trimmingCharacters(in: .whitespacesAndNewlines)) ? "Find it" : "Read the page") { Task { await readPage() } }.buttonStyle(MainButton()).disabled(link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private var loadingView: some View {
        HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true); Text(loadingLine).voice(.body, Ink.soft) }
            .padding(.vertical, 12).accessibilityElement(children: .combine)
    }

    private func row(_ p: Draft.Pick) -> some View {
        ShopPickRow(host: p.host, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, out: p.offer.availability == "OutOfStock",
            on: Binding(get: { ticked.contains(p.url) }, set: { if $0 { ticked.insert(p.url) } else { ticked.remove(p.url) } }))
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
                    let visible = d.allPicks.filter { !$0.doubt }, doubts = d.allPicks.filter(\.doubt)
                    Text(d.name.isEmpty ? d.title : d.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(WatchFaults.found(visible.map(\.offer.cents), d.name.isEmpty ? d.title : d.name))
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    ForEach(visible, id: \.url) { row($0) }
                    if !doubts.isEmpty {
                        Stencil("Not sure about", Ink.soft)
                        ForEach(doubts, id: \.url) { row($0) }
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
                    LabelledField(label: "Pieces in one pack", placeholder: "", text: $piecesText, keyboard: .numberPad, capitalization: .never, autocorrect: false)
                    if let ord = orderStart, ord.qty > 0, ord.totalCents > 0 {
                        let u = ord.unit.isEmpty ? "piece" : ord.unit
                        Text("The shop's page does not say. Your order was \(ord.qty) \(ord.qty == 1 ? u : u + "s") for \(ShopMoney.euro(ord.totalCents)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
                if multi || d.orderId != nil {
                    LabelledField(label: "Tell me when it costs", placeholder: "90 €", text: $target, keyboard: .decimalPad, capitalization: .never, autocorrect: false)
                    Text(d.orderId != nil ? "Leave empty to hear when it is cheaper per \(d.unit.isEmpty ? "piece" : d.unit) than last time." : "Leave empty to hear when it is the lowest Caboose has seen.")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                Text(!multi && d.allPicks.first?.source == "browser" ? WatchFaults.browserWhere : "Where Caboose looks: \(multi ? "these pages" : "this page"), once a day").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Text("Until: you stop it").voice(.small, Ink.soft)
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)

            ActionPair {
                Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
            } main: {
                Button("Watch it") { watchIt(d) }.buttonStyle(MainButton()).disabled(d.allPicks.contains(where: \.doubt) && ticked.isEmpty)
            }
        }
    }

    private func errorView(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            NoteCard(color: Ink.amber, title: message)
            if let hint = WatchFaults.hint(next) { Text(hint).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if next == .none {
                Button("Close") { dismiss() }.buttonStyle(OutlineButton())
            } else {
                ActionPair {
                    Button("Close") { dismiss() }.buttonStyle(OutlineButton())
                } main: {
                    switch next {
                    case .link: Button("Add a link") { link = ""; fault = ""; next = .none }.buttonStyle(MainButton())
                    case .open: Button("Open the page", action: openPage).buttonStyle(MainButton())
                    default: Button("Try again") { Task { await readPage() } }.buttonStyle(MainButton())
                    }
                }
            }
        }
    }

    private func openPage() {
        Browser.shared.openForUser(link.trimmingCharacters(in: .whitespacesAndNewlines), plainName: true, errand: WatchFaults.errand)
        next = .opened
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
                fault = WatchFaults.link(f); next = WatchFaults.next(isLink: true, f)
            }
        } else {
            if !app.shop.canSearch { fault = "Turn on web search to start from a product's name."; loading = false; return }
            loadingLine = "Searching the web..."
            switch await app.shop.searchName(clean, markCents: mark) { line in loadingLine = line } {
            case .success(let d): setDraft(ord.map { d.with(orderId: $0.orderId, pieces: existingPieces > 0 ? existingPieces : 1, unit: $0.unit) } ?? d)
            case .failure(let f):
                fault = WatchFaults.name(f, clean); next = WatchFaults.next(isLink: false, f)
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
            next.picks = next.allPicks.map { p in var q = p; q.ticked = ticked.contains(p.url); q.doubt = p.doubt && !q.ticked; return q }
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
            fault = WatchFaults.link(f); next = WatchFaults.next(isLink: true, f)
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
