import SwiftUI

/// Sheet to add a price watch from a product page link, following the exact phase 1 draft flow.
struct AddWatchSheet: View {
    struct Draft: Equatable, Sendable {
        var title: String
        var host: String
        var url: String
        var offer: PriceRead.Offer
        var markCents: Int
    }

    let initialDraft: Draft?
    let onWatch: (Draft) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var link = ""
    @State private var target = ""
    @State private var loading = false
    @State private var draft: Draft?
    @State private var fault = ""

    init(initialDraft: Draft? = nil, onWatch: @escaping (Draft) -> Void) {
        self.initialDraft = initialDraft
        self.onWatch = onWatch
        _draft = State(initialValue: initialDraft)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if !fault.isEmpty {
                        errorView(fault)
                    } else if let draft {
                        draftView(draft)
                    } else if loading {
                        loadingView
                    } else {
                        formView
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded()
            .navigationTitle("Add a watch")
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
            }
        }
    }

    private var formView: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Link to the product page").voice(.smallStrong, Ink.soft)
                TextField("https://bytehaus.example/p/item", text: $link)
                    .keyboardType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(12)
                    .card(Ink.edge)
            }
            VStack(alignment: .leading, spacing: 6) {
                Text("Tell me when it costs").voice(.smallStrong, Ink.soft)
                TextField("90", text: $target)
                    .keyboardType(.decimalPad)
                    .padding(12)
                    .card(Ink.edge)
                Text("Leave empty to hear when it is the lowest Caboose has seen")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button("Read the page") {
                Task { await readPage() }
            }
            .buttonStyle(MainButton())
            .disabled(link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private var loadingView: some View {
        HStack(spacing: 10) {
            Lamp(color: Ink.amber, pulse: true)
            Text("Reading the page...").voice(.body, Ink.soft)
        }
        .padding(.vertical, 12)
        .accessibilityElement(children: .combine)
    }

    private func draftView(_ d: Draft) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                Text("A watch").voice(.title).accessibilityAddTraits(.isHeader)
                Spacer()
                Stencil("Draft", Ink.amberText)
            }
            VStack(alignment: .leading, spacing: 10) {
                Text(d.title)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                Rule()
                let todayLine = "Today: \(ShopMoney.euro(d.offer.cents)) at \(WrapWords.host(d.host))"
                Text(todayLine).voice(.body).fixedSize(horizontal: false, vertical: true)
                let deliveryLine = d.offer.deliveryCents >= 0
                    ? "Delivery: \(ShopMoney.euro(d.offer.deliveryCents))"
                    : "Delivery not stated on the page"
                Text(deliveryLine).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                let tellLine = d.markCents >= 0
                    ? "Tell me when: it costs \(ShopMoney.euro(d.markCents)) or less with delivery"
                    : "Tell me when: it is the lowest Caboose has seen"
                Text(tellLine).voice(.body).fixedSize(horizontal: false, vertical: true)
                Text("Where Caboose looks: this page, once a day").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Text("Until: you stop it").voice(.small, Ink.soft)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(Ink.edge)

            VStack(alignment: .leading, spacing: 10) {
                Button("Watch it") {
                    onWatch(d)
                    dismiss()
                }
                .buttonStyle(MainButton())
                Button("Cancel") { dismiss() }
                    .buttonStyle(OutlineButton())
            }
        }
    }

    private func errorView(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            NoteCard(color: Ink.amber, title: message)
            Button("Close") { dismiss() }
                .buttonStyle(OutlineButton())
        }
    }

    private func readPage() async {
        loading = true
        fault = ""
        defer { loading = false }
        let mark = ShopMoney.parseCents(target) ?? -1
        let result = await app.shop.checker.probe(urlString: link)
        switch result {
        case .draft(let title, let host, let url, let offer):
            draft = Draft(title: title, host: host, url: url, offer: offer, markCents: mark)
        case .robots:
            fault = "Its site asks apps not to read it. Caboose cannot watch this page."
        case .noPrice:
            fault = "Caboose cannot read a price on this page yet."
        case .failed:
            fault = "Could not open this page."
        }
    }
}
